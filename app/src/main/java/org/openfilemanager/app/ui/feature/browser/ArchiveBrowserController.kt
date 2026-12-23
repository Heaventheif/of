package org.openfilemanager.app.ui.feature.browser

import org.openfilemanager.app.ui.common.Clipboard
import org.openfilemanager.app.ui.common.FileItem
import org.openfilemanager.app.ui.common.Location
import org.openfilemanager.app.ui.common.UiEvent
import android.content.Context
import java.io.File
import java.nio.charset.Charset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.app.platform.AppLog
import org.openfilemanager.app.archive.ArchiveService
import org.openfilemanager.app.archive.ExtractOutcome
import org.openfilemanager.app.ops.FileOperationService
import org.openfilemanager.core.OpJournal
import org.openfilemanager.core.OpState
import org.openfilemanager.ops.OpOutcome
import org.openfilemanager.ops.OpRequest
import org.openfilemanager.ops.OpsCenter
import org.openfilemanager.app.R
import org.openfilemanager.app.usecase.ZipItemTransfer
import org.openfilemanager.app.usecase.ArchiveConflicts
import org.openfilemanager.core.ConflictRequest
import java.nio.file.Paths
import kotlin.coroutines.cancellation.CancellationException
import org.openfilemanager.core.EntryFilter
import org.openfilemanager.core.FileOpEngine
import org.openfilemanager.core.ZipEditException
import org.openfilemanager.core.ZipLoad
import org.openfilemanager.core.ZipModel
import org.openfilemanager.core.ZipRewriter
import org.openfilemanager.app.CoreMessageResolver

/**
 * Subscribes to [outcomes] before an operation can finish. A fast op may
 * publish its terminal outcome before the caller starts waiting; the
 * journal lookup in [await] keeps that case observable.
 */
internal class OpOutcomeWaiter(
    outcomes: SharedFlow<OpOutcome>,
    scope: CoroutineScope,
    private val opId: String,
    private val journal: OpJournal
) {
    private val result = CompletableDeferred<OpOutcome?>()
    private val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        val outcome = outcomes.filter { it.opId == opId }.first()
        result.complete(outcome)
    }

    init {
        job.invokeOnCompletion { cause ->
            if (cause != null && !result.isCompleted) result.complete(null)
        }
    }

    suspend fun await(timeoutMs: Long): OpOutcome? {
        val observed = withTimeoutOrNull(timeoutMs) { result.await() }
        job.cancel()
        if (observed != null) return observed
        val record = runCatching { journal.op(opId) }.getOrNull() ?: return null
        val terminal = record.state == OpState.FINISHED || record.state == OpState.FAILED ||
            record.state == OpState.CANCELLED || record.state == OpState.INTERRUPTED
        if (!terminal && record.finishedAt == 0L) return null
        // Only a FINISHED record may count as a clean success.
        val failed = if (record.state == OpState.FINISHED) record.failed else maxOf(record.failed, 1)
        return OpOutcome(opId, record.kind, record.ok, failed, record.skipped)
    }

    fun cancel() = job.cancel()
}

class ArchiveBrowserController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val processScope: CoroutineScope,
    private val opsCenter: OpsCenter,
    private val archiveService: ArchiveService,
    private val zipTransfer: ZipItemTransfer,
    private val host: Host
) {
    interface Host : BrowserHost {
        fun archiveState(): ArchiveState
        fun setZipLoad(value: ZipLoad?)
        fun setZipFile(value: File?)
        fun setPendingNav(value: Location?)
        fun setPendingSourceDeletes(value: List<String>)

        /** Session identity snapshot (generation/archive/dirty); Main-thread read. */
        fun zipSessionIdentity(): ZipSessionIdentity
    }

    data class ArchiveState(
        val zipFile: File?,
        val zipLoad: ZipLoad?,
        val pendingNav: Location?,
        val pendingSourceDeletes: List<String>
    )

    /**
     * Public session-identity snapshot for stale-result checks (the internal
     * [ZipSessionState] itself must not leak through a public interface).
     */
    data class ZipSessionIdentity(
        val generation: Long,
        val openArchivePath: String?,
        val dirty: Boolean,
        val charsetUsed: Charset
    )

    /** Entries of a move-out to delete, and the wanted entries that stay in the archive. */
    data class MoveOutPlan(
        val deleteEntries: List<String>,
        val unproven: List<String>
    )

    /** Serializes archive writes (edit, save, move-out deletion) so a stale flow cannot interleave. */
    private val archiveWriteLock = Mutex()

    fun openArchiveEntry(item: FileItem, location: Location.Archive) {
        val entry = item.entry ?: return
        host.sayInfo(host.str(R.string.ui_extracting))
        val model = host.archiveState().zipLoad?.model
        scope.launch {
            val file = withContext(AppDispatchers.io) {
                val dest = File(appContext.cacheDir, "zip_view/${System.nanoTime()}").also { it.mkdirs() }
                if (model != null) {
                    runCatching { zipTransfer.extractEntryForView(model, entry, item.name, dest) }.getOrNull()
                } else {
                    val r = archiveService.extract(location.file, dest, filter = EntryFilter.only(setOf(entry)))
                    if (r is ExtractOutcome.Done) {
                        File(r.folder, entry).takeIf { it.isFile }
                            ?: r.folder.walkTopDown().firstOrNull { it.isFile && it.name == item.name }
                    } else null
                }
            }
            if (file != null) host.emit(UiEvent.OpenExtracted(file.absolutePath, if (model != null) entry else null))
            else host.sayErr(host.str(R.string.ui_err_open_entry))
        }
    }

    fun editErrorText(t: Throwable): String = host.str(
        when ((t as? ZipEditException)?.reason) {
            ZipEditException.Reason.EXISTS -> R.string.ui_err_exists
            ZipEditException.Reason.INVALID_NAME -> R.string.ui_err_bad_name
            ZipEditException.Reason.INTO_ITSELF -> R.string.ui_err_into_itself
            else -> R.string.ui_err_edit
        }
    )

    fun editArchive(block: (ZipModel) -> Unit, onSuccess: () -> Unit = {}) {
        val model = host.archiveState().zipLoad?.model
        if (model == null) {
            // Never report success ("Saved") when there is no live editable archive session.
            host.sayErr(host.str(R.string.ui_err_readonly_archive))
            return
        }
        scope.launch {
            val err = withContext(AppDispatchers.io) {
                archiveWriteLock.withLock { runCatching { block(model) }.exceptionOrNull() }
            }
            if (err != null) host.sayErr(editErrorText(err)) else onSuccess()
            host.updateState { it.copy(selection = emptySet()) }
            host.reloadListing()
        }
    }

    fun archiveDelete(selectedEntries: List<String>) {
        if (selectedEntries.isNotEmpty()) editArchive(
            { it.delete(selectedEntries) }
        )
    }

    fun archiveRename(entry: String, newName: String) {
        editArchive({ it.rename(entry, newName) })
    }

    fun archiveMkdir(inner: String, name: String) {
        editArchive({ it.mkdir(inner, name) })
    }

    fun replaceArchiveEntry(entry: String, edited: String) {
        editArchive(
            { it.replaceFile(entry, File(edited).toPath()) },
            onSuccess = { host.say(host.str(R.string.ui_entry_updated)) }
        )
    }

    fun pasteIntoArchive(clip: Clipboard, loc: Location.Archive) {
        val st = host.archiveState()
        val decision = zipTransfer.planPaste(
            model = st.zipLoad?.model, currentArchive = loc.file,
            sourceArchive = clip.archive, paths = clip.paths, into = loc.inner, move = clip.move
        )
        when (decision) {
            ZipItemTransfer.PasteDecision.NoEditableModel -> { host.sayErr(host.str(R.string.ui_err_readonly_archive)); return }
            ZipItemTransfer.PasteDecision.FromOtherArchive -> { host.sayErr(host.str(R.string.ui_err_other_archive)); return }
            is ZipItemTransfer.PasteDecision.Paste -> {
                val model = st.zipLoad?.model ?: return
                pasteResolvingConflicts(model, decision, clip)
            }
        }
    }

    private fun pasteResolvingConflicts(
        model: ZipModel,
        decision: ZipItemTransfer.PasteDecision.Paste,
        clip: Clipboard
    ) {
        scope.launch {
            val planned = withContext(AppDispatchers.io) {
                runCatching {
                    zipTransfer.planConflicts(decision.op, model) { clash ->
                        ArchiveConflicts.ask(
                            ConflictRequest(
                                Paths.get(clash.source), Paths.get(clash.target),
                                isDirectory = clash.canMerge, canMerge = clash.canMerge
                            )
                        )
                    }
                }
            }
            val decisions = planned.getOrElse {
                if (it is CancellationException) throw it
                host.sayErr(editErrorText(it))
                return@launch
            }
            // The archive may have been closed or reloaded while a dialog was open.
            if (host.archiveState().zipLoad?.model !== model) return@launch
            var added = emptyList<String>()
            // The source-delete bookkeeping and the clipboard clear must only happen
            // once the edit succeeded, and only for items that really got in —
            // otherwise saveArchive() would delete originals that are not in the archive.
            editArchive(
                { m -> added = zipTransfer.execute(decision.op, m, decisions) },
                onSuccess = {
                    if (decision.pendingSourceDeletes) {
                        host.setPendingSourceDeletes(host.archiveState().pendingSourceDeletes + added)
                    }
                    host.updateState { it.copy(clipboard = null) }
                }
            )
        }
    }

    fun saveArchive() {
        val model = host.archiveState().zipLoad?.model ?: return
        val sessionAtStart = host.zipSessionIdentity()
        host.updateState { it.copy(saving = true, askSave = false) }
        host.sayInfo(host.str(R.string.ui_saving))
        scope.launch {
            val err = withContext(AppDispatchers.io) {
                archiveWriteLock.withLock { runCatching { ZipRewriter.write(model) }.exceptionOrNull() }
            }
            if (err == null) {
                // Reloading the archive reads the whole central directory: keep it off Main.
                val reloaded = withContext(AppDispatchers.io) {
                    runCatching { ZipModel.load(model.archive, charset = model.charsetUsed()) }.getOrNull()
                }
                // Re-check on Main: a save result must never overwrite a newer session.
                val applied = withContext(AppDispatchers.main) {
                    val current = host.zipSessionIdentity()
                    val same = current.generation == sessionAtStart.generation &&
                        current.openArchivePath == sessionAtStart.openArchivePath
                    if (same) host.setZipLoad(reloaded)
                    same
                }
                if (!applied) {
                    AppLog.i("archive", "archive save finished for a stale session; reload skipped")
                } else {
                    val gone = host.archiveState().pendingSourceDeletes.map { File(it).toPath() }
                    val deletesQueued = gone.isEmpty() ||
                        FileOperationService.enqueueOnIo(appContext, OpRequest.Delete(gone))
                    if (deletesQueued) host.setPendingSourceDeletes(emptyList())
                    host.say(host.str(R.string.ui_archive_saved))
                    if (!deletesQueued) {
                        // Keep the list so a later save/retry can still remove the originals.
                        host.sayErr(host.str(R.string.ui_op_queue_failed))
                    }
                }
            } else {
                AppLog.e("archive", "failed to save the archive", err)
                val rawReason = err.message?.takeIf { it.isNotBlank() } ?: err.javaClass.simpleName
                val reason = org.openfilemanager.app.CoreMessageResolver.resolve(host.appContext(), rawReason)
                host.sayErr(host.str(R.string.ui_err_archive_save_reason, reason))
            }
            host.updateState { it.copy(saving = false) }
            val next = host.archiveState().pendingNav
            host.setPendingNav(null)
            if (err == null && next != null) host.navigateTo(next, true) else host.reloadListing()
        }
    }

    fun discardArchiveChanges() {
        val next = host.archiveState().pendingNav
        host.setPendingNav(null)
        host.setZipFile(null); host.setZipLoad(null)
        host.setPendingSourceDeletes(emptyList())
        host.updateState { it.copy(askSave = false, clipboard = it.clipboard?.takeIf { c -> c.archive == null }) }
        if (next != null) host.navigateTo(next, true) else host.reloadListing()
    }

    fun cancelAskSave() {
        host.setPendingNav(null)
        host.updateState { it.copy(askSave = false) }
    }

    fun extractHere(archive: File, entries: Set<String>?) {
        val dest = archive.parentFile ?: return
        val selected = entries?.toList()
        scope.launch {
            val queued = withContext(AppDispatchers.io) {
                FileOperationService.enqueue(appContext, OpRequest.Extract(archive.toPath(), dest.toPath(), Charsets.UTF_8.name(), selected))
            }
            if (queued) host.clearSelection()
            host.sayResult(queued, if (queued) R.string.ui_op_queued else R.string.ui_op_queue_failed)
        }
    }

    fun pasteArchiveToDisk(clip: Clipboard, dest: File) {
        val archive = File(clip.archive ?: return)
        val opId = FileOpEngine.newOpId()
        scope.launch {
            // Subscribe to outcomes BEFORE enqueue: a fast op can finish before
            // any later collector starts, which would lose the only event.
            val waiter = if (clip.move) {
                OpOutcomeWaiter(opsCenter.outcomes, processScope, opId, opsCenter.journal)
            } else null
            // Capture the archive session identity NOW (Main, via scope):
            // a late completion must not land on a different session.
            val sessionAtStart = if (clip.move) host.zipSessionIdentity() else null
            val queued = FileOperationService.enqueueOnIo(
                appContext,
                OpRequest.Extract(archive.toPath(), dest.toPath(), Charsets.UTF_8.name(), clip.paths.toList(), opId, placeDirectly = true)
            )
            if (!queued) {
                waiter?.cancel()
                host.sayResult(false, R.string.ui_op_queue_failed)
                return@launch
            }
            host.updateState { it.copy(clipboard = null) }
            host.sayResult(true, R.string.ui_op_queued)
            if (clip.move && waiter != null && sessionAtStart != null) {
                // Directory proof needs the archive's file entries; the open
                // model has them, otherwise read the central directory once.
                val entriesAtStart: Set<String> = host.archiveState().zipLoad?.model
                    ?.entries()?.mapTo(HashSet()) { it.name }
                    ?: withContext(AppDispatchers.io) {
                        runCatching {
                            ZipModel.load(archive.toPath(), charset = sessionAtStart.charsetUsed)
                                ?.model?.entries()?.mapTo(HashSet()) { it.name }
                        }.getOrNull()
                    } ?: emptySet()
                processScope.launch {
                    // Wait for THIS op's terminal outcome; stop early on failure
                    // instead of waiting the full timeout.
                    val outcome = waiter.await(OUTCOME_WAIT_MS)
                    // Conservative safety guard: any failure, skip or absence of
                    // a positively successful outcome keeps every entry in the
                    // source archive (deleted entries are unrecoverable).
                    if (outcome == null || outcome.failed > 0 || outcome.skipped > 0 || outcome.ok == 0) {
                        AppLog.i(
                            "archive",
                            "extraction $opId did not fully succeed (${outcome ?: "timeout"}); " +
                                "removing entries from the archive is left to the user"
                        )
                        return@launch
                    }
                    // Per-entry proof: only entries the journal positively
                    // recorded as DONE may leave the archive. Anything not
                    // proven written stays.
                    val doneNames = runCatching {
                        opsCenter.journal.items(opId)
                            .filter { it.state == org.openfilemanager.core.ItemState.DONE }
                            .map { it.extra }
                            .toHashSet()
                    }.getOrDefault(HashSet())
                    val plan = planMoveOut(clip.paths, doneNames, entriesAtStart)
                    if (plan.deleteEntries.isEmpty()) {
                        AppLog.i("archive", "extraction $opId wrote no proven entry; archive left untouched")
                        return@launch
                    }
                    if (plan.unproven.isNotEmpty()) {
                        AppLog.i(
                            "archive",
                            "extraction $opId left ${plan.unproven.size} unproven entr(ies) in the archive: " +
                                plan.unproven.sorted().joinToString()
                        )
                    }
                    // Re-validate the session identity on Main BEFORE the disk
                    // mutation as well: the user may have edited the archive (or
                    // closed/reopened it) while the op ran, and deleting entries
                    // from a different/dirty session would clobber those edits.
                    val mayDelete = withContext(AppDispatchers.main) {
                        mayDeleteMovedEntries(sessionAtStart, host.zipSessionIdentity())
                    }
                    if (!mayDelete) {
                        AppLog.i("archive", "extraction $opId completed for a stale/dirty archive session; entries left in the archive")
                        return@launch
                    }
                    // Disk-only step stays on IO and holds the archive write lock;
                    // everything that touches the session/state below runs on Main.
                    val err = withContext(AppDispatchers.io) {
                        archiveWriteLock.withLock {
                            when (val r = zipTransfer.deleteMovedEntries(archive.toPath(), plan.deleteEntries)) {
                                ZipItemTransfer.MoveOutResult.Deleted -> null
                                is ZipItemTransfer.MoveOutResult.Failed -> r.error
                            }
                        }
                    }
                    if (err != null) AppLog.e("archive", "failed to delete the moved entries from the archive", err)
                    // Re-validate the session identity on Main before reading or
                    // mutating zipSession: the user may have closed this archive
                    // and opened another (or none) while the op ran.
                    withContext(AppDispatchers.main) {
                        val current = host.zipSessionIdentity()
                        if (current.generation != sessionAtStart.generation || current.openArchivePath != archive.absolutePath) {
                            AppLog.i("archive", "extraction $opId completed for a stale archive session; reload skipped")
                            return@withContext
                        }
                        if (current.dirty) {
                            AppLog.i("archive", "archive has unsaved edits; moved entries were left in it")
                            return@withContext
                        }
                        val reloaded = withContext(AppDispatchers.io) {
                            runCatching { ZipModel.load(archive.toPath(), charset = current.charsetUsed) }.getOrNull()
                        }
                        host.setZipLoad(reloaded)
                        host.reloadListing()
                    }
                }
            }
        }
    }

    companion object {
        const val OUTCOME_WAIT_MS = 20L * 60 * 1000

        /**
         * Pure pre-deletion guard for the archive extract-move flow: true only
         * when the session captured at enqueue time still owns the live
         * session (same generation + archive) and carries no unsaved edits.
         * Deleting entries from a stale or dirty session would clobber the
         * user's newer edits, so callers must skip the disk mutation when
         * this returns false. Exposed for JVM regression tests.
         */
        fun mayDeleteMovedEntries(captured: ZipSessionIdentity, live: ZipSessionIdentity): Boolean =
            captured.generation == live.generation &&
                captured.openArchivePath == live.openArchivePath &&
                !live.dirty

        /**
         * Pure move-out proof matching. File entries leave the archive only when
         * positively proven DONE. A selected directory entry "dir/" leaves whole
         * only when EVERY archive file entry under "dir/" is proven DONE;
         * otherwise only the proven individual entries are deleted, so unproven
         * files are never lost. [archiveEntries] holds every entry name of the
         * archive (directories end with "/").
         */
        fun planMoveOut(
            wanted: Collection<String>,
            doneNames: Set<String>,
            archiveEntries: Set<String>
        ): MoveOutPlan {
            val files = archiveEntries.filterTo(HashSet()) { !it.endsWith("/") }
            val dirs = archiveEntries.filterTo(HashSet()) { it.endsWith("/") }
            val delete = LinkedHashSet<String>()
            val unproven = LinkedHashSet<String>()
            fun planDir(dir: String) {
                val underFiles = files.filter { it.startsWith(dir) }
                if (underFiles.isNotEmpty() && underFiles.all { it in doneNames }) {
                    // ZipModel.delete needs the trailing slash to remove the subtree.
                    delete += dir
                    return
                }
                unproven += dir
                if (underFiles.isEmpty()) return
                val directDirs = dirs.filter { d ->
                    d != dir && d.startsWith(dir) &&
                        !d.removePrefix(dir).trimEnd('/').contains('/')
                }
                directDirs.forEach { planDir(it) }
                val directFiles = underFiles.filter { !it.removePrefix(dir).contains('/') }
                for (f in directFiles) if (f in doneNames) delete += f else unproven += f
            }
            for (raw in wanted) {
                val slashed = raw.replace('\\', '/')
                val clean = slashed.trim('/')
                if (clean.isEmpty()) continue
                if (slashed.endsWith("/")) planDir("$clean/") else {
                    if (clean in files || clean in doneNames) {
                        if (clean in doneNames) delete += clean else unproven += clean
                    } else unproven += clean
                }
            }
            return MoveOutPlan(delete.toList(), unproven.toList())
        }
    }
}
