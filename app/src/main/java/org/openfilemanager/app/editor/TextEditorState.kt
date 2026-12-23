package org.openfilemanager.app.editor

import org.openfilemanager.core.AppDispatchers
import java.io.File
import java.io.InputStream
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.openfilemanager.core.DraftStore
import org.openfilemanager.core.TextFile

internal enum class ReadFailure { TooLarge, ReadError }

internal enum class SaveOutcome { Saved, Encoding, TooLarge, Changed, Error, InFlight }

internal enum class FontNote { Imported, Error }

/** Single immutable editor UI state, updated only through TextEditorState transitions. */
internal data class TextEditorUiState(
    val loading: Boolean = true,
    val saving: Boolean = false,
    val failed: ReadFailure? = null,
    val text: String = "",
    val dirty: Boolean = false,
    val searching: Boolean = false,
    val query: String = "",
    val matches: List<Int> = emptyList(),
    val cur: Int = 0,
    val navTick: Int = 0,
    val importedFonts: List<String> = emptyList(),
    val fontNote: FontNote? = null
)

/** Pure search-match math (extracted from TextEditorState). */
internal object EditorSearchMath {

    fun computeMatches(text: String, query: String, maxMatches: Int): List<Int> {
        if (query.isEmpty()) return emptyList()
        val out = ArrayList<Int>()
        var i = text.indexOf(query, 0, ignoreCase = true)
        while (i >= 0 && out.size < maxMatches) {
            out.add(i)
            i = text.indexOf(query, i + query.length, ignoreCase = true)
        }
        return out
    }

    fun coerce(current: Int, matches: List<Int>): Int =
        if (matches.isEmpty()) 0 else current.coerceIn(0, matches.size - 1)

    fun matchScrollTarget(top: Float, viewportH: Int, leadMinPx: Int, leadMaxPx: Int): Int =
        (top - (viewportH / 3).coerceIn(leadMinPx, leadMaxPx)).toInt().coerceAtLeast(0)

    fun isFarJump(target: Int, currentScroll: Int, farJumpPx: Int): Boolean =
        kotlin.math.abs(target - currentScroll) > farJumpPx
}

internal class LoadResult(val textToOpen: String, val restoredDraft: Boolean, val error: ReadFailure?)

internal class TextEditorState(
    readOnly: Boolean,
    private val drafts: DraftStore,
    fontsDir: File,
    private val io: CoroutineDispatcher = AppDispatchers.io,
    nowNs: () -> Long = System::nanoTime,
    private val storage: EditorStorage = PathEditorStorage(),
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
) {

    private val fontManager = EditorFontManager(fontsDir, io, nowNs)

    var readOnly: Boolean = readOnly
        set(value) {
            field = value
            computeDirty()
        }

    private val _uiState = MutableStateFlow(TextEditorUiState())
    val uiState: StateFlow<TextEditorUiState> = _uiState.asStateFlow()

    private fun updateUi(transform: (TextEditorUiState) -> TextEditorUiState) {
        _uiState.update(transform)
    }

    // Written by the IO lane during save/load and read on Main by computeDirty().
    @Volatile
    private var original = ""
    @Volatile
    private var hash = ByteArray(0)
    /** Bumped by save/clearDraft so an in-flight autosave cannot resurrect a stale draft. */
    private val draftGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private var fileCharset: Charset = Charsets.UTF_8
    private var fileBom = ByteArray(0)
    @Volatile
    private var current = 0
    /** True only after a successful [load]; suppresses draft cleanup for unreadable files. */
    private var loadedOk = false

    private fun computeDirty() {
        updateUi { it.copy(dirty = !readOnly && it.text != original) }
    }

    private class Loaded(
        val text: String = "", val hash: ByteArray = ByteArray(0), val error: ReadFailure? = null,
        val charset: Charset = Charsets.UTF_8, val bom: ByteArray = ByteArray(0)
    )

    suspend fun load(path: String): LoadResult {
        loadedOk = false
        val r: Loaded = withContext(io) {
            try {
                if (!storage.exists(path)) {
                    Loaded(error = ReadFailure.ReadError)
                } else {
                    val declared = storage.sizeBytes(path)
                    if (declared != null && declared > MAX_BYTES) {
                        Loaded(error = ReadFailure.TooLarge)
                    } else {
                        val bytes = storage.readBytes(path)
                        if (bytes.size > MAX_BYTES) {
                            Loaded(error = ReadFailure.TooLarge)
                        } else {
                            val decoded = TextFile.decode(bytes)
                            Loaded(
                                text = decoded.text,
                                hash = MessageDigest.getInstance("SHA-256").digest(bytes),
                                charset = decoded.charset,
                                bom = decoded.bom
                            )
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: EditorTooLargeException) {
                Loaded(error = ReadFailure.TooLarge)
            } catch (e: Exception) {
                Loaded(error = ReadFailure.ReadError)
            }
        }
        if (r.error == null) {
            original = r.text; hash = r.hash; fileCharset = r.charset; fileBom = r.bom
            loadedOk = true
            val draft = if (readOnly) null else withContext(io) { runCatching { drafts.load(path) }.getOrNull() }
            val restored = draft?.takeIf { it != r.text }
            setText(restored ?: r.text)
            updateUi { it.copy(loading = false) }
            return LoadResult(textToOpen = restored ?: r.text, restoredDraft = restored != null, error = null)
        } else {
            updateUi { it.copy(failed = r.error, loading = false) }
            return LoadResult(textToOpen = "", restoredDraft = false, error = r.error)
        }
    }

    fun onEditText(newText: String) {
        if (newText == _uiState.value.text) return
        setText(newText)
    }

    private fun setText(newText: String) {
        updateUi { it.copy(text = newText) }
        recomputeMatches()
        computeDirty()
    }

    fun toggleSearch() {
        val next = !_uiState.value.searching
        updateUi { it.copy(searching = next) }
        if (!next) onQueryChanged("")
    }

    fun onQueryChanged(q: String) {
        if (q == _uiState.value.query) return
        updateUi { it.copy(query = q) }
        recomputeMatches()
        if (q.isNotEmpty()) updateUi { it.copy(navTick = it.navTick + 1) }
    }

    /** Cross-thread match staleness token; bumped on the UI thread, read on the match worker. */
    private val matchGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile
    private var matchWorkerOrNull: java.util.concurrent.ExecutorService? = null
    private val matchWorker: java.util.concurrent.ExecutorService
        get() = matchWorkerOrNull ?: synchronized(this) {
            matchWorkerOrNull ?: java.util.concurrent.Executors
                .newSingleThreadExecutor { r ->
                    Thread(r, "editor-match").apply { isDaemon = true }
                }.also { matchWorkerOrNull = it }
        }

    fun dispose() {
        matchWorkerOrNull?.let {
            matchWorkerOrNull = null
            it.shutdownNow()
        }
    }

    private fun recomputeMatches() {
        val gen = matchGeneration.incrementAndGet()
        val snapshot = _uiState.value
        val textNow = snapshot.text
        val queryNow = snapshot.query
        if (queryNow.isEmpty()) {
            updateUi { it.copy(matches = emptyList(), cur = 0) }
            return
        }
        try {
            matchWorker.execute {
                val found = EditorSearchMath.computeMatches(textNow, queryNow, MAX_MATCHES)
                if (gen != matchGeneration.get()) return@execute
                updateUi { it.copy(matches = found, cur = EditorSearchMath.coerce(current, found)) }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            val found = EditorSearchMath.computeMatches(textNow, queryNow, MAX_MATCHES)
            if (gen == matchGeneration.get()) {
                updateUi { it.copy(matches = found, cur = EditorSearchMath.coerce(current, found)) }
            }
        }
    }

    fun step(delta: Int) {
        val ms = _uiState.value.matches
        if (ms.isEmpty()) return
        current = (EditorSearchMath.coerce(current, ms) + delta + ms.size) % ms.size
        val next = current
        updateUi { it.copy(cur = next, navTick = it.navTick + 1) }
    }

    fun matchScrollTarget(top: Float, viewportH: Int): Int =
        EditorSearchMath.matchScrollTarget(top, viewportH, MATCH_LEAD_MIN_PX, MATCH_LEAD_MAX_PX)

    fun isFarJump(target: Int, currentScroll: Int): Boolean =
        EditorSearchMath.isFarJump(target, currentScroll, FAR_JUMP_PX)

    fun shouldAutosaveDraft(): Boolean = !_uiState.value.loading && !readOnly && _uiState.value.dirty

    /**
     * True when the document loaded fine, nothing is in flight, and the text is
     * back at its saved original — the moment a previously autosaved draft is
     * stale and must be deleted from disk.
     */
    fun shouldClearDraft(): Boolean =
        loadedOk && !_uiState.value.loading && !readOnly && !_uiState.value.dirty

    suspend fun autosaveDraft(path: String) {
        val generation = draftGeneration.get()
        delayFn(DRAFT_AUTOSAVE_DELAY_MS)
        // A save or clearDraft() ran during the debounce: this snapshot is stale.
        if (draftGeneration.get() != generation) return
        withContext(io) {
            if (draftGeneration.get() != generation) return@withContext
            runCatching { drafts.save(path, _uiState.value.text) }
        }
    }

    suspend fun clearDraft(path: String) {
        draftGeneration.incrementAndGet()
        withContext(io) { runCatching { drafts.remove(path) } }
    }

    fun pruneDrafts() {
        runCatching { drafts.prune(DRAFT_MAX_AGE_MILLIS) }
    }

    private val saveInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    suspend fun save(path: String): SaveOutcome {
        // Synchronous guard: rejects a second overlapping save() (e.g. double tap
        // on the save button) before any suspension point.
        if (!saveInFlight.compareAndSet(false, true)) return SaveOutcome.InFlight
        try {
            val snapshot = _uiState.value.text
            val bytes: ByteArray? = withContext(io) {
                try {
                    TextFile.encode(snapshot, fileCharset, fileBom)
                } catch (_: CharacterCodingException) {
                    null
                }
            }
            if (bytes == null) return SaveOutcome.Encoding
            if (bytes.size > MAX_BYTES) return SaveOutcome.TooLarge
            updateUi { it.copy(saving = true) }
            return withContext(io) {
                try {
                    // The file may have grown externally since load(); re-check the
                    // size before reading its bytes for the SHA-256 comparison.
                    if (!storage.exists(path)) return@withContext SaveOutcome.Error
                    val declared = storage.sizeBytes(path)
                    if (declared != null && declared > MAX_BYTES) return@withContext SaveOutcome.TooLarge
                    val currentBytes = storage.readBytes(path)
                    if (currentBytes.size > MAX_BYTES) return@withContext SaveOutcome.TooLarge
                    val currentHash = MessageDigest.getInstance("SHA-256").digest(currentBytes)
                    if (!currentHash.contentEquals(hash)) return@withContext SaveOutcome.Changed
                    if (!storage.canWrite(path)) return@withContext SaveOutcome.Error
                    storage.writeBytes(path, bytes, currentBytes)
                    // Invalidate any autosave that captured pre-save text.
                    draftGeneration.incrementAndGet()
                    runCatching { drafts.remove(path) }
                    hash = MessageDigest.getInstance("SHA-256").digest(bytes)
                    original = snapshot
                    computeDirty()
                    SaveOutcome.Saved
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: EditorTooLargeException) {
                    SaveOutcome.TooLarge
                } catch (e: Exception) {
                    SaveOutcome.Error
                }
            }
        } finally {
            updateUi { it.copy(saving = false) }
            saveInFlight.set(false)
        }
    }

    fun refreshImportedFonts() {
        updateUi { it.copy(importedFonts = fontManager.listImportedFonts()) }
    }

    fun onFontPickRequested() {
        updateUi { it.copy(fontNote = null) }
    }

    fun onFontImported() {
        val fonts = fontManager.listImportedFonts()
        updateUi { it.copy(importedFonts = fonts, fontNote = FontNote.Imported) }
    }

    fun onFontImportFailed() {
        updateUi { it.copy(fontNote = FontNote.Error) }
    }

    fun deleteImportedFont(name: String) {
        fontManager.deleteImportedFont(name)
        refreshImportedFonts()
    }

    /** Resolves (and caches) an imported font file; cache is owned by [EditorFontManager]. */
    fun resolveBaseFont(name: String): android.graphics.Typeface? = fontManager.resolveBaseFont(name)

    suspend fun importFont(
        display: String?,
        openStream: (() -> InputStream?)?,
        canLoad: (File) -> Boolean
    ): String? = fontManager.importFont(display, openStream, canLoad)

    internal fun sanitize(display: String): String? = fontManager.sanitize(display)

    companion object {
        const val MAX_BYTES = 2 * 1024 * 1024

        const val MAX_MATCHES = 5000

        const val DRAFT_MAX_AGE_MILLIS = 30L * 24 * 60 * 60 * 1000

        const val DRAFT_AUTOSAVE_DELAY_MS = 1500L

        const val MAX_FONT_BYTES = 20L * 1024 * 1024

        const val MATCH_LEAD_MIN_PX = 48
        const val MATCH_LEAD_MAX_PX = 240

        const val FAR_JUMP_PX = 2000
    }
}
