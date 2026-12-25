package org.openfilemanager.app.ui.feature.browser

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.app.R
import org.openfilemanager.core.ZipEditException
import org.openfilemanager.ops.OpRequest
import org.openfilemanager.app.ui.common.BrowserUiState
import org.openfilemanager.app.ui.common.BulkRenameContext
import org.openfilemanager.app.ui.common.Clipboard
import org.openfilemanager.app.ui.common.FileItem
import org.openfilemanager.app.ui.common.Location
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.core.BatchRenameSpec
import org.openfilemanager.core.NameRules
import org.openfilemanager.core.RenameOutcome
import org.openfilemanager.core.ZipModel
import java.io.File

/**
 * Clipboard + selection operations (copy/paste/delete/rename/bulk/assistant)
 * for the browser (extracted from BrowserViewModel; behavior unchanged).
 * Archive mutations still go through [ArchiveBrowserController].
 */
internal class BrowserClipboardOps(
    private val state: MutableStateFlow<BrowserUiState>,
    private val selection: BrowserSelectionState,
    private val scope: CoroutineScope,
    private val enqueueAsync: (OpRequest, () -> Unit) -> Unit,
    private val sayErr: (String) -> Unit,
    private val sayResult: (Boolean, Int) -> Unit,
    private val str: (Int) -> String,
    private val reload: () -> Unit,
    private val archiveCtl: ArchiveBrowserController,
    private val bulkRenameCtl: () -> BulkRenameController,
    private val cacheDir: File,
    private val zipModel: () -> ZipModel?
) {

    fun copySelection(move: Boolean) {
        val loc = state.value.location
        if (loc is Location.Archive) {
            val names = selection.selectedItems().mapNotNull { it.entry }
            if (names.isEmpty()) return
            state.update { it.copy(clipboard = Clipboard(names, move, loc.file.absolutePath), selection = emptySet()) }
            return
        }
        val paths = selection.selectedItems().mapNotNull { it.path }
        if (paths.isEmpty()) return
        state.update { it.copy(clipboard = Clipboard(paths, move), selection = emptySet()) }
    }

    fun cancelClipboard() = state.update { it.copy(clipboard = null) }

    fun paste() {
        val s = state.value
        val clip = s.clipboard ?: return
        when (val loc = s.location) {
            is Location.Dir -> if (clip.archive != null) pasteArchiveToDisk(clip, loc.dir) else pasteToDisk()
            is Location.Archive -> pasteIntoArchive(clip, loc)
        }
    }

    private fun pasteToDisk() {
        val s = state.value
        val clip = s.clipboard ?: return
        val dest = (s.location as? Location.Dir)?.dir ?: return
        val sources = clip.paths.map { File(it).toPath() }
        val request = if (clip.move) OpRequest.Move(sources, dest.toPath()) else OpRequest.Copy(sources, dest.toPath())
        enqueueAsync(request) { state.update { it.copy(clipboard = null) } }
    }

    fun deleteSelection() {
        if (state.value.location is Location.Archive) { archiveDelete(); return }
        val paths = selection.selectedItems().mapNotNull { it.path }.map { File(it).toPath() }
        if (paths.isEmpty()) return
        enqueueAsync(OpRequest.Delete(paths)) { selection.clear() }
    }

    fun rename(item: FileItem, newName: String) {
        if (item.isArchiveEntry) { archiveRename(item, newName); return }
        val path = item.path ?: return
        if (NameRules.problem(newName.trim()) != null) { sayErr(str(R.string.ui_err_bad_name)); return }
        val dir = File(path).parentFile ?: return
        val old = File(path).name
        scope.launch {
            val outcome = withContext(AppDispatchers.io) {
                runCatching {
                    // Route the rename through the journaled coordinator under
                    // the single-operation lock (M13): an interrupted rename
                    // stays recoverable, and cannot interleave with a queued
                    // operation on the same file.
                    bulkRenameCtl().renameJournaled(dir.toPath(), listOf(old to newName.trim()))
                }
            }
            val ok = outcome.getOrNull() is RenameOutcome.Success
            sayResult(ok, if (ok) R.string.ui_renamed else R.string.ui_err_rename)
            reload()
        }
    }

    fun defaultArchiveName(): String {
        val s = state.value
        val one = selection.selectedItems().singleOrNull()
        return (one?.name?.substringBeforeLast('.', one.name)
            ?: (s.location as? Location.Dir)?.dir?.name ?: "archive")
    }

    fun compressSelection(name: String) {
        val s = state.value
        val dir = (s.location as? Location.Dir)?.dir ?: return
        val sources = selection.selectedItems().mapNotNull { it.path }.map { File(it).toPath() }
        if (sources.isEmpty()) return
        val target = name.trim().let { if (it.endsWith(".zip", ignoreCase = true)) it else "$it.zip" }
        if (NameRules.problem(target) != null) { sayErr(str(R.string.ui_err_bad_name)); return }
        enqueueAsync(OpRequest.Compress(sources, dir.toPath(), target)) { selection.clear() }
    }

    suspend fun bulkRenameContext(): BulkRenameContext? {
        return bulkRenameCtl().bulkRenameContext(selection.selectedItems(), state.value.location, zipModel())
    }

    fun bulkRename(spec: BatchRenameSpec) {
        bulkRenameCtl().bulkRename(selection.selectedItems(), spec, state.value.location, zipModel())
    }

    fun undoBulkRename() {
        bulkRenameCtl().undoBulkRename()
    }

    fun openArchiveEntry(item: FileItem) {
        val loc = state.value.location as? Location.Archive ?: return
        archiveCtl.openArchiveEntry(item, loc)
    }

    fun archiveDelete() {
        val names = selection.selectedItems().mapNotNull { it.entry }
        archiveCtl.archiveDelete(names)
    }

    fun archiveRename(item: FileItem, newName: String) {
        val entry = item.entry ?: return
        archiveCtl.archiveRename(entry, newName)
    }

    fun createItem(rawName: String, folder: Boolean) {
        val name = rawName.trim()
        when (val loc = state.value.location) {
            is Location.Dir -> {
                if (NameRules.problem(name, strictFat = true) != null) { sayErr(str(R.string.ui_err_bad_name)); return }
                scope.launch {
                    val failure = withContext(AppDispatchers.io) {
                        runCatching {
                            val target = File(loc.dir, name)
                            if (target.exists()) return@runCatching R.string.ui_err_exists
                            val ok = if (folder) target.mkdir() else target.createNewFile()
                            if (ok) null else R.string.ui_err_create
                        }.getOrDefault(R.string.ui_err_create)
                    }
                    sayResult(failure == null, failure ?: R.string.ui_created)
                    reload()
                }
            }
            is Location.Archive -> {
                if (folder) { archiveMkdir(name); return }
                if (NameRules.problem(name, strictFat = false) != null) { sayErr(str(R.string.ui_err_bad_name)); return }
                val inner = loc.inner
                archiveCtl.editArchive(
                    { m ->
                        // Same answer as in a real folder, instead of a silent "name (1)".
                        if (m.clashAt(inner, name) != null) {
                            throw ZipEditException(ZipEditException.Reason.EXISTS, name)
                        }
                        val dir = File(cacheDir, "zip_view/new/${System.nanoTime()}")
                        dir.mkdirs()
                        val f = File(dir, name)
                        f.createNewFile()
                        m.add(inner, f.toPath())
                    }
                )
            }
        }
    }

    fun archiveMkdir(name: String) {
        val inner = (state.value.location as? Location.Archive)?.inner ?: return
        archiveCtl.archiveMkdir(inner, name)
    }

    fun replaceArchiveEntry(entry: String, edited: String) {
        archiveCtl.replaceArchiveEntry(entry, edited)
    }

    private fun pasteIntoArchive(clip: Clipboard, loc: Location.Archive) {
        archiveCtl.pasteIntoArchive(clip, loc)
    }

    private fun pasteArchiveToDisk(clip: Clipboard, dest: File) {
        archiveCtl.pasteArchiveToDisk(clip, dest)
    }

    fun saveArchive() {
        archiveCtl.saveArchive()
    }

    fun discardArchiveChanges() {
        archiveCtl.discardArchiveChanges()
    }

    fun cancelAskSave() {
        archiveCtl.cancelAskSave()
    }

    fun extractHere(archive: File, entries: Set<String>?) {
        archiveCtl.extractHere(archive, entries)
    }

    fun selectedArchiveEntries(): Set<String> =
        selection.selectedItems().mapNotNull { it.entry }.toSet()
}
