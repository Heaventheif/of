package org.openfilemanager.app.ui.feature.browser

import org.openfilemanager.app.ui.common.BrowserDialog
import org.openfilemanager.app.ui.common.BrowserUiState
import org.openfilemanager.app.ui.common.BulkRenameContext
import org.openfilemanager.app.ui.common.FileItem
import org.openfilemanager.app.ui.common.Location
import org.openfilemanager.app.ui.common.UiEvent
import android.app.Application
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.app.ops.FileOperationService
import org.openfilemanager.ops.OpRequest
import org.openfilemanager.app.R
import org.openfilemanager.app.usecase.RenameCoordinator
import org.openfilemanager.app.usecase.ZipItemTransfer
import org.openfilemanager.core.BatchRenameSpec
import org.openfilemanager.core.FolderSort
import org.openfilemanager.core.ZipLoad
import org.openfilemanager.app.platform.StorageRepository
import org.openfilemanager.ui.components.SnackKind

private const val KEY_BROWSER_DIR = "browser_dir"

class BrowserViewModel(
    app: Application,
    private val savedState: androidx.lifecycle.SavedStateHandle,
    private val settings: org.openfilemanager.app.settings.AppSettings,
    private val opsCenter: org.openfilemanager.ops.OpsCenter,
    private val storage: org.openfilemanager.app.platform.StorageRepository,
    private val archiveService: org.openfilemanager.app.archive.ArchiveService,
    private val processScope: kotlinx.coroutines.CoroutineScope
) : AndroidViewModel(app), ArchiveBrowserController.Host {
    val root: File = Environment.getExternalStorageDirectory()

    @Volatile
    private var storageRoots: List<File> = emptyList()

    fun rootOf(dir: File): File {
        var best: File? = null
        for (r in storageRoots) {
            if (dir == r) return r
            if (dir.absolutePath.startsWith(r.absolutePath + File.separator) &&
                (best == null || r.absolutePath.length > best.absolutePath.length)
            ) best = r
        }
        return best ?: root
    }

    private val _state = MutableStateFlow(
        BrowserUiState(Location.Dir(root), showHidden = settings.showHidden, sort = settings.defaultSort, grid = settings.gridView)
    )
    val state: StateFlow<BrowserUiState> = _state.asStateFlow()

    private fun restoredStartLocation(): Location {
        val dir = savedState.get<String>(KEY_BROWSER_DIR)?.let { File(it) }
        return Location.Dir(dir?.takeIf { it.isDirectory } ?: root)
    }

    private fun recomputeVisible(s: BrowserUiState): BrowserUiState {
        val q = s.query?.trim().orEmpty()
        val visible = when {
            q.isEmpty() -> s.items
            s.searchHits != null -> s.searchHits
            else -> s.items.filter { it.name.contains(q, ignoreCase = true) }
        }
        return s.copy(visible = visible)
    }

    private val _events = MutableSharedFlow<UiEvent>(
        extraBufferCapacity = 64,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    private val importantQueue = ImportantEventQueue(
        onFailure = { sayErr(str(R.string.ui_event_queue_failed)) }
    )

    init {
        viewModelScope.launch(AppDispatchers.io) {
            runCatching { File(app.filesDir, "important-events.queue").delete() }
        }
    }

    val importantEvents: StateFlow<List<QueuedEvent>> get() = importantQueue.events

    override fun emit(event: UiEvent) {
        when (event) {
            is UiEvent.Message -> _events.tryEmit(event)
            else -> emitImportant(event)
        }
    }

    override fun emitImportant(event: UiEvent) {
        importantQueue.add(event) { _ -> sayErr(str(R.string.ui_event_queue_failed)) }
    }

    fun ackImportant(id: String) {
        if (!importantQueue.acknowledge(id)) {
            sayInfo(str(R.string.ui_event_ack_failed))
        }
    }

    // --- Delegations to extracted collaborators ---

    fun openDialog(dialog: BrowserDialog) = dialogState.openDialog(dialog)

    fun closeDialog() = dialogState.closeDialog()

    fun toggleSelect(id: String) = selection.toggleSelect(id)

    fun longSelect(id: String) = selection.longSelect(id)

    fun selectAll() = selection.selectAll()

    fun setQuery(q: String?) = search.search(q)

    fun copySelection(move: Boolean) = clipboardOps.copySelection(move)

    fun cancelClipboard() = clipboardOps.cancelClipboard()

    fun paste() = clipboardOps.paste()

    fun deleteSelection() = clipboardOps.deleteSelection()

    fun rename(item: FileItem, newName: String) = clipboardOps.rename(item, newName)

    fun defaultArchiveName(): String = clipboardOps.defaultArchiveName()

    fun compressSelection(name: String) = clipboardOps.compressSelection(name)

    suspend fun bulkRenameContext(): BulkRenameContext? = clipboardOps.bulkRenameContext()

    fun bulkRename(spec: BatchRenameSpec) = clipboardOps.bulkRename(spec)

    fun undoBulkRename() = clipboardOps.undoBulkRename()

    fun openArchiveEntry(item: FileItem) = clipboardOps.openArchiveEntry(item)

    fun archiveDelete() = clipboardOps.archiveDelete()

    fun archiveRename(item: FileItem, newName: String) = clipboardOps.archiveRename(item, newName)

    fun createItem(rawName: String, folder: Boolean) = clipboardOps.createItem(rawName, folder)

    fun archiveMkdir(name: String) = clipboardOps.archiveMkdir(name)

    fun replaceArchiveEntry(entry: String, edited: String) = clipboardOps.replaceArchiveEntry(entry, edited)

    fun saveArchive() = clipboardOps.saveArchive()

    fun discardArchiveChanges() = clipboardOps.discardArchiveChanges()

    fun cancelAskSave() = clipboardOps.cancelAskSave()

    fun extractHere(archive: File, entries: Set<String>?) = clipboardOps.extractHere(archive, entries)

    fun selectedArchiveEntries(): Set<String> = clipboardOps.selectedArchiveEntries()

    private var loadJob: Job? = null

    private val zipSession = ZipSessionState()
    private val listing = BrowserListing(storage, settings, zipSession)
    private val dialogState = BrowserDialogState(savedState, _state)
    private val selection = BrowserSelectionState(_state)
    private val search = BrowserSearch(_state, viewModelScope, { settings.foldersFirst }, ::recomputeVisible)
    private val clipboardOps: BrowserClipboardOps by lazy {
        BrowserClipboardOps(
            state = _state,
            selection = selection,
            scope = viewModelScope,
            enqueueAsync = ::enqueueAsync,
            sayErr = ::sayErr,
            sayResult = ::sayResult,
            str = { res -> str(res) },
            reload = { load() },
            archiveCtl = archiveCtl,
            bulkRenameCtl = { bulkRenameCtl },
            cacheDir = getApplication<Application>().cacheDir,
            zipModel = { zipSession.load?.model }
        )
    }

    private val zipTransfer = org.openfilemanager.app.usecase.ZipItemTransfer()
    private val archiveCtl: ArchiveBrowserController = ArchiveBrowserController(
        appContext = app,
        scope = viewModelScope,
        processScope = processScope,
        opsCenter = opsCenter,
        archiveService = archiveService,
        zipTransfer = zipTransfer,
        host = this
    )
    private val bulkRenameCtl: BulkRenameController by lazy {
        BulkRenameController(viewModelScope, RenameCoordinator(opsCenter.journal), this)
    }

    override fun archiveState() = ArchiveBrowserController.ArchiveState(zipSession.file, zipSession.load, zipSession.pendingNav, zipSession.pendingSourceDeletes.toList())
    override fun setZipLoad(value: ZipLoad?) { zipSession.load = value }
    override fun setZipFile(value: File?) { zipSession.file = value }
    override fun setPendingNav(value: Location?) { zipSession.pendingNav = value }
    override fun setPendingSourceDeletes(value: List<String>) {
        zipSession.pendingSourceDeletes.clear()
        zipSession.pendingSourceDeletes.addAll(value)
    }
    override fun updateState(transform: (BrowserUiState) -> BrowserUiState) { _state.update(transform) }
    override fun say(text: String) { _events.tryEmit(UiEvent.Message(text)) }
    override fun sayErr(text: String) { _events.tryEmit(UiEvent.Message(text, SnackKind.ERROR)) }
    override fun sayInfo(text: String) { _events.tryEmit(UiEvent.Message(text, SnackKind.INFO)) }
    override fun sayResult(ok: Boolean, resId: Int) { _events.tryEmit(UiEvent.Message(str(resId), if (ok) SnackKind.SUCCESS else SnackKind.ERROR)) }
    override fun str(resId: Int, vararg args: Any): String = getApplication<Application>().getString(resId, *args)
    override fun reloadListing() = load()
    override fun navigateTo(location: Location, force: Boolean) = navigate(location, force)
    override fun clearSelection() = selection.clear()
    override fun appContext(): android.content.Context = getApplication()

    init {
        viewModelScope.launch(AppDispatchers.io) {
            storageRoots = runCatching { storage.roots().map { it.path.toFile() } }.getOrDefault(emptyList())
        }
        viewModelScope.launch {
            withContext(AppDispatchers.io) {
                // Load settings BEFORE the first listing: the cold start used
                // to list the directory once with defaults and reload after
                // ensureLoaded(), doubling the I/O and flashing hidden items.
                runCatching { settings.ensureLoaded() }
                _state.update { cur ->
                    val withSettings = if (!userAdjustedOptions) {
                        cur.copy(
                            showHidden = settings.showHidden,
                            sort = settings.defaultSort,
                            grid = settings.gridView
                        )
                    } else {
                        cur
                    }
                    val currentDir = (withSettings.location as? Location.Dir)?.dir
                    if (BrowserRestorePolicy.shouldApplyRestoredLocation(currentDir ?: root, root, userNavigated)) {
                        withSettings.copy(location = restoredStartLocation())
                    } else {
                        withSettings
                    }
                }
                dialogState.restoreDialog()?.let { d -> _state.update { it.copy(dialog = d) } }
            }
            load()
        }
        viewModelScope.launch { opsCenter.outcomes.collect { load() } }
        viewModelScope.launch(AppDispatchers.io) {
            runCatching { File(app.cacheDir, "zip_view").deleteRecursively() }
        }
    }

    private fun enqueueAsync(request: OpRequest, onQueued: () -> Unit = {}) {
        viewModelScope.launch {
            val queued = withContext(AppDispatchers.io) { FileOperationService.enqueue(getApplication(), request) }
            if (queued) onQueued()
            sayResult(queued, if (queued) R.string.ui_op_queued else R.string.ui_op_queue_failed)
        }
    }

    fun notify(text: String) = say(text)

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    fun reload() = load()

    fun pullRefresh() {
        if (_refreshing.value) return
        _refreshing.value = true
        viewModelScope.launch {
            load()
            loadJob?.join()
            _refreshing.value = false
        }
    }

    private fun load() {
        loadJob?.cancel()
        val snapshot = _state.value
        _state.update { it.copy(loading = true) }
        loadJob = viewModelScope.launch {
            val outcome: ListOutcome = try {
                withContext(AppDispatchers.io) { listing.listLocation(snapshot.location, snapshot.showHidden, snapshot.sort) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                return@launch
            }
            when (outcome) {
                is ListOutcome.Ok -> {
                    _state.update { cur ->
                        if (cur.location != snapshot.location) cur
                        else {
                            val ids = outcome.items.mapTo(HashSet(outcome.items.size)) { it.id }
                            recomputeVisible(
                                cur.copy(
                                    items = outcome.items, loading = false, archiveTruncated = outcome.truncated,
                                    dirTruncated = cur.location is Location.Dir && outcome.truncated,
                                    archiveEditable = cur.location is Location.Archive && zipSession.load?.model != null,
                                    archiveDirty = cur.location is Location.Archive && zipSession.load?.model?.dirty == true,
                                    selection = cur.selection.filterTo(HashSet()) { id -> id in ids }
                                )
                            )
                        }
                    }
                }
                is ListOutcome.Failure -> {
                    _state.update { cur -> BrowserListOutcomes.applyFailure(cur, snapshot.location) }
                    sayErr(str(BrowserListOutcomes.messageResOf(outcome.failure)))
                }
            }
        }
    }

    fun openDir(dir: File) = navigate(Location.Dir(dir))
    fun openArchive(file: File) = navigate(Location.Archive(file, ""))
    fun openInner(prefix: String) {
        val l = _state.value.location as? Location.Archive ?: return
        navigate(Location.Archive(l.file, prefix))
    }

    private fun navigate(loc: Location, force: Boolean = false) {
        userNavigated = true
        val cur = _state.value.location
        val leaving = cur is Location.Archive && !(loc is Location.Archive && loc.file == cur.file)
        if (leaving && !force && zipSession.load?.model?.dirty == true) {
            zipSession.pendingNav = loc
            _state.update { it.copy(askSave = true) }
            return
        }
        if (leaving) { zipSession.file = null; zipSession.load = null; zipSession.pendingSourceDeletes.clear() }
        savedState[KEY_BROWSER_DIR] = when (loc) {
            is Location.Dir -> loc.dir.path
            is Location.Archive -> loc.file.parentFile?.path
        }
        search.cancel()
        dialogState.closeDialog()
        _state.update {
            recomputeVisible(
                it.copy(location = loc, selection = emptySet(), query = null, items = emptyList(),
                    searchHits = null, searchBusy = false, searchTruncated = false, searchErrors = 0, askSave = false,
                    archiveEditable = false, archiveDirty = false, dirTruncated = false, visible = emptyList())
            )
        }
        load()
    }

    fun navigateUp(): Boolean {
        val s = _state.value
        if (s.selecting) { clearSelection(); return true }
        if (s.query != null) { setQuery(null); return true }
        return when (val l = s.location) {
            is Location.Archive -> {
                if (l.inner.isEmpty()) navigate(Location.Dir(l.file.parentFile ?: root))
                else {
                    val parent = l.inner.trimEnd('/').substringBeforeLast('/', "")
                    navigate(Location.Archive(l.file, if (parent.isEmpty()) "" else "$parent/"))
                }
                true
            }
            is Location.Dir -> {
                val parent = l.dir.parentFile
                val isStorageRoot = storageRoots.any { it == l.dir } || l.dir == root
                if (isStorageRoot || parent == null) false else { navigate(Location.Dir(parent)); true }
            }
        }
    }

    private var userAdjustedOptions = false

    @Volatile
    private var userNavigated = false

    fun setSort(sort: FolderSort) {
        userAdjustedOptions = true
        settings.defaultSort = sort
        _state.update {
            recomputeVisible(
                it.copy(
                    sort = sort,
                    items = sortedFileItems(it.items, sort, settings.foldersFirst),
                    searchHits = it.searchHits?.let { h -> sortedFileItems(h, sort, settings.foldersFirst) }
                )
            )
        }
    }
    fun setGrid(grid: Boolean) {
        userAdjustedOptions = true
        settings.gridView = grid
        _state.update { it.copy(grid = grid) }
    }
    fun toggleHidden() {
        userAdjustedOptions = true
        val next = !_state.value.showHidden
        settings.showHidden = next
        _state.update { it.copy(showHidden = next) }
        load()
    }

}
