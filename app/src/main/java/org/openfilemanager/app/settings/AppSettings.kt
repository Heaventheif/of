package org.openfilemanager.app.settings
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.openfilemanager.core.ConflictPolicy
import org.openfilemanager.core.FolderSort
import org.openfilemanager.core.SortDirectionCore
import org.openfilemanager.core.SortFieldCore
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.app.media.RepeatMode
import org.openfilemanager.app.platform.AppLog

internal val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "open_file_manager",
    corruptionHandler = ReplaceFileCorruptionHandler(
        produceNewData = { emptyPreferences() }
    )
)

class AppSettings private constructor(context: Context) {

    private val appContext = context.applicationContext

    private val data: DataStore<Preferences> get() = appContext.settingsDataStore

    /**
     * Reactive view of the in-memory settings snapshot. Starts with defaults
     * and is refreshed when the asynchronous [ensureLoaded] completes and on
     * every mutation, so UI (SettingsScreen) observes late loads instead of
     * snapshotting a stale value once.
     */
    val state: StateFlow<SettingsSnapshot> get() = _state.asStateFlow()
    private val _state = MutableStateFlow(SettingsSnapshot())

    private fun publishState() {
        _state.value = SettingsSnapshot(
            showHidden = showHidden,
            gridView = gridView,
            foldersFirst = foldersFirst,
            archiveRelaxedLimits = archiveRelaxedLimits,
            defaultSort = defaultSort,
            defaultRepeat = defaultRepeat,
            conflictPolicy = conflictPolicy()
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + AppDispatchers.io)
    private val loadLock = Mutex()

    private val diskEdits = Channel<DiskEdit>(Channel.UNLIMITED)

    private val queue = SettingsDiskEditQueue(
        apply = ::applyDiskEdit,
        retryMs = DISK_WRITE_RETRY_MS,
        maxAttempts = DISK_WRITE_MAX_ATTEMPTS,
        onGiveUp = { edit, attempts, t ->
            AppLog.e(
                "settings",
                "failed to persist a settings edit to disk after $attempts attempt(s) (${edit.javaClass.simpleName})",
                t
            )
        }
    )

    init {
        startDiskConsumer()
    }

    @Suppress("UNCHECKED_CAST")
    private fun writeToPrefs(prefs: androidx.datastore.preferences.core.MutablePreferences, edit: DiskEdit) {
        if (edit !is DiskEdit.SetValue) return
        val key = edit.key
        when (val value = edit.value) {
            is DiskEdit.SupportedValue.Bool -> prefs[key as Preferences.Key<Boolean>] = value.v
            is DiskEdit.SupportedValue.Str -> prefs[key as Preferences.Key<String>] = value.v
            is DiskEdit.SupportedValue.Num -> prefs[key as Preferences.Key<Int>] = value.v
            is DiskEdit.SupportedValue.LongNum -> prefs[key as Preferences.Key<Long>] = value.v
            is DiskEdit.SupportedValue.FloatNum -> prefs[key as Preferences.Key<Float>] = value.v
        }
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun applyDiskEdit(edit: DiskEdit) {
        when (edit) {
            is DiskEdit.SetValue -> data.edit { prefs -> writeToPrefs(prefs, edit) }
            is DiskEdit.Remove -> data.edit { prefs ->
                prefs.remove(edit.key as Preferences.Key<Any>)
            }
            DiskEdit.ClearAll -> data.edit { prefs -> prefs.clear() }
            is DiskEdit.Barrier -> edit.done.complete(Unit)
        }
    }

    private fun startDiskConsumer() {
        scope.launch {
            for (edit in diskEdits) {
                queue.submit(edit)
            }
        }
    }

    @Volatile
    private var snapshot: Preferences? = null

    @Volatile
    private var loadedFromDisk = false

    private var loadGeneration = 0

    suspend fun ensureLoaded() {
        if (loadedFromDisk) return
        loadLock.withLock {
            if (loadedFromDisk) return
            val generation = synchronized(this) { loadGeneration }
            migrateLegacyIfNeeded()
            val disk = data.data.first()
            synchronized(this) {
                if (generation != loadGeneration) return
                val preLoadWrites = snapshot
                snapshot = if (preLoadWrites == null) disk else mergePreferences(disk, preLoadWrites)
                loadedFromDisk = true
                publishState()
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun mergePreferences(disk: Preferences, pending: Preferences): Preferences {
        val merged = disk.toMutablePreferences()
        pending.asMap().forEach { (key, value) ->
            merged[key as Preferences.Key<Any>] = value
        }
        return merged
    }

    /**
     * Best-effort flush of pending settings writes, bounded by [timeoutMs].
     * The disk-edit queue drains on its own anyway; this only hastens it and
     * reports a warning when the disk still lags behind.
     */
    suspend fun flush(timeoutMs: Long = 400L): Boolean {
        val completed = withTimeoutOrNull(timeoutMs) {
            val done = CompletableDeferred<Unit>()
            diskEdits.send(DiskEdit.Barrier(done))
            done.await()
        }
        return completed != null
    }

    /**
     * Schedules [flush] on this singleton's application-scoped background
     * scope. Callers that are about to stop (e.g. an activity's onStop) must
     * not block their thread or spawn one-shot threads for this.
     */
    fun flushAsync(timeoutMs: Long = 400L) {
        scope.launch {
            val flushed = runCatching { flush(timeoutMs) }.getOrDefault(false)
            if (!flushed) {
                AppLog.i(
                    "settings",
                    "settings writes did not flush within the stop timeout; they will be written later"
                )
            }
        }
    }

    fun preload() {
        scope.launch {
            runCatching { ensureLoaded() }
                .onFailure { t ->
                    AppLog.e("settings", "failed to load settings from disk; session runs on defaults", t)
                    queue.markBroken()
                }
        }
    }

    private suspend fun migrateLegacyIfNeeded() {
        val legacy = appContext.getSharedPreferences(LEGACY_NAME, Context.MODE_PRIVATE)
        val old = legacy.all
        if (old.isEmpty()) return
        val existing = data.data.first().asMap().keys.map { it.name }.toSet()
        val pending = synchronized(this) {
            snapshot?.asMap()?.keys?.map { it.name }?.toSet() ?: emptySet()
        }
        val dropped = mutableListOf<String>()
        data.edit { prefs ->
            old.forEach { (key, value) ->
                if (key !in existing && key !in pending) {
                    when (value) {
                        is Boolean -> prefs[booleanPreferencesKey(key)] = value
                        is String -> prefs[stringPreferencesKey(key)] = value
                        is Int -> prefs[intPreferencesKey(key)] = value
                        is Long -> prefs[longPreferencesKey(key)] = value
                        is Float -> prefs[floatPreferencesKey(key)] = value
                        is Set<*> -> @Suppress("UNCHECKED_CAST") (value as? Set<String>)?.let {
                            prefs[stringSetPreferencesKey(key)] = it
                        } ?: dropped.add(key)
                        else -> dropped.add(key)
                    }
                }
            }
        }
        if (dropped.isEmpty()) {
            legacy.edit().clear().apply()
        } else {
            AppLog.e("settings", "legacy keys not migrated: ${dropped.joinToString(", ")}")
        }
    }

    private fun loaded(): Preferences = snapshot ?: mutablePreferencesOf()

    private fun putBooleanValue(key: Preferences.Key<Boolean>, value: Boolean) =
        mutateSnapshotAndPersist { prefs ->
            prefs[key] = value
            DiskEdit.SetValue(key, DiskEdit.SupportedValue.Bool(value))
        }

    private fun putStringValue(key: Preferences.Key<String>, value: String) =
        mutateSnapshotAndPersist { prefs ->
            prefs[key] = value
            DiskEdit.SetValue(key, DiskEdit.SupportedValue.Str(value))
        }

    private fun mutateSnapshotAndPersist(
        block: (androidx.datastore.preferences.core.MutablePreferences) -> DiskEdit
    ) {
        synchronized(this) {
            val updated = loaded().toMutablePreferences()
            val edit = block(updated)
            snapshot = updated
            publishState()
            if (diskEdits.trySend(edit).isFailure) AppLog.e("settings", "failed to schedule a settings disk write")
        }
    }

    var showHidden: Boolean
        get() = loaded()[SHOW_HIDDEN] ?: false
        set(value) = putBooleanValue(SHOW_HIDDEN, value)
    var gridView: Boolean
        get() = loaded()[GRID_VIEW] ?: false
        set(value) = putBooleanValue(GRID_VIEW, value)

    var foldersFirst: Boolean
        get() = loaded()[FOLDERS_FIRST] ?: true
        set(value) = putBooleanValue(FOLDERS_FIRST, value)

    var archiveRelaxedLimits: Boolean
        get() = loaded()[ARCHIVE_RELAXED] ?: false
        set(value) = putBooleanValue(ARCHIVE_RELAXED, value)

    fun conflictPolicy(): ConflictPolicy {
        val raw = loaded()[CONFLICT_POLICY]
        return runCatching { ConflictPolicy.valueOf(raw ?: "") }.getOrDefault(ConflictPolicy.ASK)
    }

    var defaultRepeat: RepeatMode
        get() = runCatching { RepeatMode.valueOf(loaded()[DEFAULT_REPEAT] ?: "") }
            .getOrDefault(RepeatMode.OFF)
        set(value) = putStringValue(DEFAULT_REPEAT, value.name)

    var defaultSort: FolderSort
        get() = FolderSort.decode(loaded()[DEFAULT_SORT])
            ?: FolderSort(SortFieldCore.NAME, SortDirectionCore.ASCENDING)
        set(value) = putStringValue(DEFAULT_SORT, value.encode())

    fun reset() {
        synchronized(this) {
            loadGeneration++
            snapshot = mutablePreferencesOf()
            loadedFromDisk = true
            publishState()
            diskEdits.trySend(DiskEdit.ClearAll)
        }
    }

    val saveFailed: StateFlow<Boolean> get() = queue.saveFailed

    suspend fun retryPendingWrites() {
        if (queue.loadFailed.value) {
            runCatching { ensureLoaded() }
                .onSuccess { queue.clearLoadFailed() }
                .onFailure { t ->
                    AppLog.e("settings", "failed to reload settings from disk", t)
                }
        }
        queue.retryPending()
    }

    companion object {
        private val SHOW_HIDDEN = booleanPreferencesKey("show_hidden")
        private val FOLDERS_FIRST = booleanPreferencesKey("folders_first")
        private val GRID_VIEW = booleanPreferencesKey("grid_view")
        private val CONFLICT_POLICY = stringPreferencesKey("conflict_policy")
        private val DEFAULT_REPEAT = stringPreferencesKey("default_repeat")
        private val DEFAULT_SORT = stringPreferencesKey("default_sort")
        private val ARCHIVE_RELAXED = booleanPreferencesKey("archive_relaxed_limits")

        private const val LEGACY_NAME = "open_file_manager"

        private const val DISK_WRITE_RETRY_MS = 250L

        private const val DISK_WRITE_MAX_ATTEMPTS = 3

        @Volatile
        private var instance: AppSettings? = null

        fun get(context: Context): AppSettings =
            instance ?: synchronized(this) {
                instance ?: AppSettings(context.applicationContext)
                    .also { instance = it }
            }
    }
}

/** Immutable, reactive view of the settings values the UI displays. */
data class SettingsSnapshot(
    val showHidden: Boolean = false,
    val gridView: Boolean = false,
    val foldersFirst: Boolean = true,
    val archiveRelaxedLimits: Boolean = false,
    val defaultSort: FolderSort = FolderSort(SortFieldCore.NAME, SortDirectionCore.ASCENDING),
    val defaultRepeat: RepeatMode = RepeatMode.OFF,
    val conflictPolicy: ConflictPolicy = ConflictPolicy.ASK
)

internal sealed interface DiskEdit {
    sealed interface SupportedValue {
        data class Bool(val v: Boolean) : SupportedValue
        data class Str(val v: String) : SupportedValue
        data class Num(val v: Int) : SupportedValue
        data class LongNum(val v: Long) : SupportedValue
        data class FloatNum(val v: Float) : SupportedValue
    }

    data class SetValue(val key: Preferences.Key<*>, val value: SupportedValue) : DiskEdit
    data class Remove(val key: Preferences.Key<*>) : DiskEdit
    data object ClearAll : DiskEdit
    data class Barrier(val done: CompletableDeferred<Unit>) : DiskEdit
}

internal class SettingsDiskEditQueue(
    private val apply: suspend (DiskEdit) -> Unit,
    private val retryMs: Long,
    private val maxAttempts: Int,
    private val onGiveUp: (DiskEdit, Int, Throwable) -> Unit
) {
    /** A queued edit together with its global arrival order (monotonic). */
    private class Stamped(val edit: DiskEdit, val seq: Long)

    private val pending = ArrayList<Stamped>()

    private val parked = ArrayList<Stamped>()

    private var arrivalSeq = 0L

    private val writeFailed = MutableStateFlow(false)

    private val _loadFailed = MutableStateFlow(false)

    private val _saveFailed = MutableStateFlow(false)

    private val drainLock = Mutex()

    val saveFailed: StateFlow<Boolean> get() = _saveFailed.asStateFlow()

    val loadFailed: StateFlow<Boolean> get() = _loadFailed.asStateFlow()

    private fun refreshIndicator() {
        _saveFailed.value = writeFailed.value || _loadFailed.value
    }

    fun markBroken() {
        _loadFailed.value = true
        refreshIndicator()
    }

    fun clearLoadFailed() {
        _loadFailed.value = false
        refreshIndicator()
    }

    suspend fun submit(edit: DiskEdit) {
        synchronized(this) { coalesce(edit) }
        drainLock.withLock { drain() }
        synchronized(this) {
            if (pending.isEmpty() && parked.isEmpty()) writeFailed.value = false
            refreshIndicator()
        }
    }

    suspend fun retryPending() {
        var hadPending = false
        drainLock.withLock {
            synchronized(this) { hadPending = pending.isNotEmpty() || parked.isNotEmpty() }
            if (hadPending) drain()
        }
        if (hadPending) {
            synchronized(this) {
                if (pending.isEmpty() && parked.isEmpty()) writeFailed.value = false
                refreshIndicator()
            }
        }
    }

    private fun coalesce(edit: DiskEdit) {
        val stamped = Stamped(edit, arrivalSeq++)
        when (edit) {
            DiskEdit.ClearAll -> {
                pending.clear()
                parked.clear()
                pending.add(stamped)
            }
            is DiskEdit.Barrier -> pending.add(stamped)
            is DiskEdit.SetValue, is DiskEdit.Remove -> {
                var i = pending.size - 1
                while (i >= 0) {
                    val p = pending[i].edit
                    if (p is DiskEdit.Barrier || p == DiskEdit.ClearAll) break
                    if (sameKey(p, edit)) {
                        pending[i] = stamped
                        return
                    }
                    i--
                }
                // A newly enqueued edit for key K carries the newest value for
                // K: any parked (failed) edit for K is older and must be
                // dropped, or a later retry would replay the stale value over
                // the newer one.
                parked.removeAll { sameKey(it.edit, edit) }
                pending.add(stamped)
            }
        }
    }

    private fun sameKey(a: DiskEdit, b: DiskEdit): Boolean {
        val ka = when (a) {
            is DiskEdit.SetValue -> a.key
            is DiskEdit.Remove -> a.key
            else -> return false
        }
        val kb = when (b) {
            is DiskEdit.SetValue -> b.key
            is DiskEdit.Remove -> b.key
            else -> return false
        }
        return ka == kb
    }

    private suspend fun drain() {
        synchronized(this) {
            if (parked.isNotEmpty()) {
                // Replay parked edits in their original arrival order relative
                // to the pending ones: simply prepending them to the front (or
                // appending to the back) could apply an older value for a key
                // after a newer one and overwrite it.
                pending.addAll(parked)
                parked.clear()
                pending.sortBy { it.seq }
            }
        }
        while (true) {
            val head = synchronized(this) { pending.firstOrNull() } ?: return
            if (head.edit is DiskEdit.Barrier && synchronized(this) { parked.isNotEmpty() }) {
                // Earlier edits did not reach disk: the barrier must not report
                // a successful flush. Park it so a retry can complete it later.
                synchronized(this) {
                    if (pending.isNotEmpty() && pending.first() === head) {
                        pending.removeAt(0)
                        parked.add(head)
                    }
                }
                continue
            }
            var attempt = 0
            var succeeded = false
            var lastError: Throwable? = null
            while (true) {
                val result = runCatching { apply(head.edit) }
                if (result.isSuccess) { succeeded = true; break }
                lastError = result.exceptionOrNull()
                attempt++
                if (attempt >= maxAttempts) break
                delay(retryMs)
            }
            if (succeeded) {
                synchronized(this) {
                    if (pending.isNotEmpty() && pending.first() === head) pending.removeAt(0)
                }
            } else {
                synchronized(this) {
                    if (pending.isNotEmpty() && pending.first() === head) {
                        pending.removeAt(0)
                        parked.add(head)
                    }
                }
                writeFailed.value = true
                refreshIndicator()
                onGiveUp(head.edit, attempt, lastError ?: IllegalStateException("disk write failed"))
                continue
            }
        }
    }
}
