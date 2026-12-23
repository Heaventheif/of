package org.openfilemanager.app.ui.feature.library

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.openfilemanager.app.media.MediaAccess
import org.openfilemanager.app.media.MediaAccessState
import org.openfilemanager.app.media.MediaItem
import org.openfilemanager.app.media.MediaLibrary
import org.openfilemanager.app.media.MediaLoadErrorKind
import org.openfilemanager.app.media.MediaPermissions
import org.openfilemanager.app.media.LibraryTab

sealed interface MediaDialog {
    data class Details(val paths: List<String>) : MediaDialog
    data object ConfirmDelete : MediaDialog
}

data class MediaUiState(
    val tab: LibraryTab,
    val media: List<MediaItem> = emptyList(),
    val loading: Boolean = true,
    val exhausted: Boolean = false,
    val error: String? = null,
    val errorKind: MediaLoadErrorKind? = null,
    val accessState: MediaAccessState = MediaAccessState.FULL,
    val selection: Set<String> = emptySet(),
    val dialog: MediaDialog? = null
) {
    val selecting: Boolean get() = selection.isNotEmpty()
}

class MediaViewModel(
    app: Application,
    initialTab: LibraryTab,
    private val savedState: SavedStateHandle,
    private val lib: MediaLibrary
) : AndroidViewModel(app) {

    private val savedStateMatches = savedState.get<String>("tab")?.let { decodeTab(it) } == initialTab

    private val _state = mutableStateOf(MediaUiState(tab = initialTab, accessState = freshAccess(initialTab)))
    val state: androidx.compose.runtime.State<MediaUiState> = _state

    private var loadedOffset = if (savedStateMatches) savedState.get<Int>("offset") ?: 0 else 0

    var pullRefreshing by mutableStateOf(false)
        private set
    /** Bumped after a pull so the lists are recreated at the top (newest items). */
    var refreshGeneration by mutableStateOf(0)
        private set

    fun pullRefresh() {
        if (_state.value.loading) return
        pullRefreshing = true
        launchLoad {
            try {
                if (loadedOffset == 0) loadMore() else reloadLoadedPages()
                refreshGeneration++
            } finally {
                pullRefreshing = false
            }
        }
    }

    private var refreshQueued = false
    private var loadJob: Job? = null

    private fun launchLoad(block: suspend () -> Unit) {
        // A tab switch must not apply results from the previous tab.
        loadJob?.cancel()
        loadJob = viewModelScope.launch { block() }
    }

    private var positions: Map<String, Int> = emptyMap()
    private var anchor: String? = null

    init {
        if (savedStateMatches) savedState.get<ArrayList<String>>("selection")?.let { sel ->
            _state.value = _state.value.copy(selection = sel.toSet())
        }
        launchLoad {
            if (loadedOffset > 0) reloadLoadedPages() else loadMore()
        }
    }

    private fun decodeTab(name: String): LibraryTab? =
        runCatching { LibraryTab.valueOf(name) }.getOrNull()

    private fun persist() {
        savedState["tab"] = _state.value.tab.name
        savedState["offset"] = loadedOffset
        savedState["selection"] = ArrayList(_state.value.selection)
    }

    private fun freshAccess(tab: LibraryTab): MediaAccessState =
        MediaAccess.kindForTab(tab)?.let { MediaPermissions.stateFor(getApplication(), it) }
            ?: MediaAccessState.FULL

    fun setTab(tab: LibraryTab) {
        if (_state.value.tab == tab) return
        loadedOffset = 0
        anchor = null
        positions = emptyMap()
        _state.value = MediaUiState(tab = tab, accessState = freshAccess(tab))
        persist()
        launchLoad { loadMore() }
    }

    fun onResume() {
        val fresh = freshAccess(_state.value.tab)
        if (fresh == _state.value.accessState) {
            if (fresh == MediaAccessState.LIMITED) {
                // LIMITED (photo-picker "select photos") grants can change
                // without the coarse access state changing: newly picked
                // items must appear after returning from the picker.
                refreshLoaded()
            }
            return
        }
        loadedOffset = 0
        anchor = null
        positions = emptyMap()
        _state.value = MediaUiState(tab = _state.value.tab, accessState = fresh)
        persist()
        launchLoad { loadMore() }
    }

    fun clearSelection() {
        anchor = null
        _state.value = _state.value.copy(selection = emptySet())
        persist()
    }

    fun selectAll() {
        _state.value = _state.value.copy(selection = _state.value.media.mapTo(HashSet()) { it.idKey })
        persist()
    }

    fun toggle(key: String) {
        val sel = _state.value.selection
        _state.value = _state.value.copy(selection = if (key in sel) sel - key else sel + key)
        anchor = if (key in _state.value.selection) key else null
        persist()
    }

    fun longSelect(key: String) {
        val s = _state.value
        val a = anchor?.let { positions[it] } ?: -1
        val b = positions[key] ?: -1
        if (!s.selecting || a < 0 || b < 0 || a == b) { toggle(key); return }
        _state.value = s.copy(selection = s.selection + s.media.subList(minOf(a, b), maxOf(a, b) + 1).map { it.idKey })
        anchor = key
        persist()
    }

    fun selectedPaths(): List<String> = _state.value.media.filter { it.idKey in _state.value.selection }.mapNotNull { it.dataPath }

    /** Selected locations as local path or provider URI (never drops URI-only rows). */
    fun selectedLocations(): List<String> =
        _state.value.media.filter { it.idKey in _state.value.selection }.map { it.dataPath ?: it.uri.toString() }

    fun openDetails(paths: List<String>) { _state.value = _state.value.copy(dialog = MediaDialog.Details(paths)) }
    fun confirmDelete() { _state.value = _state.value.copy(dialog = MediaDialog.ConfirmDelete) }
    fun closeDialog() { _state.value = _state.value.copy(dialog = null) }

    fun afterDelete(plan: MediaDeletePlan) {
        val s = _state.value
        _state.value = s.copy(
            media = s.media.filterNot { it.idKey in plan.removableIds },
            selection = emptySet()
        )
        anchor = null
        loadedOffset = (loadedOffset - plan.removableIds.size).coerceAtLeast(0)
        reindex()
        persist()
    }

    private suspend fun reloadLoadedPages() {
        val requestedTab = _state.value.tab
        setState { it.copy(loading = true, accessState = freshAccess(requestedTab)) }
        val target = loadedOffset
        val fresh = ArrayList<MediaItem>(_state.value.media.size)
        var offset = 0
        var shortPage = false
        var failure: Throwable? = null
        while (offset < target && !shortPage && failure == null) {
            val result = runCatching { lib.page(requestedTab, offset) }
            val page = result.getOrNull()
            if (page == null) {
                failure = result.exceptionOrNull()
                break
            }
            fresh += page
            shortPage = page.size < MediaLibrary.PAGE_SIZE
            offset += page.size
        }
        if (_state.value.tab != requestedTab) return
        // REV-M5: mirror loadMore()'s refreshQueued handling so a refresh
        // requested while THIS reload ran is neither stranded nor dropped.
        if (failure != null || offset < target) {
            refreshQueued = false
        }
        val error = failure
        if (error != null) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            val kind = MediaAccess.classifyFailure(error)
            setState {
                it.copy(
                    loading = false, exhausted = false,
                    error = error.message ?: error.javaClass.simpleName,
                    errorKind = kind,
                    accessState = if (kind == MediaLoadErrorKind.PERMISSION_DENIED) {
                        MediaAccessState.DENIED
                    } else {
                        it.accessState
                    }
                )
            }
            reindex()
            persist()
            return
        }
        // Drain the queued refresh now that this reload succeeded.
        refreshQueued = false
        loadedOffset = offset
        val seen = HashSet<Long>()
        val media = fresh.filter { seen.add(it.id) }
        val present = media.mapTo(HashSet()) { it.idKey }
        setState {
            it.copy(
                media = media, exhausted = shortPage, loading = false,
                selection = it.selection.intersect(present),
                error = null, errorKind = null
            )
        }
        reindex()
        persist()
    }

    suspend fun loadMore() {
        val requestedTab = _state.value.tab
        setState { it.copy(loading = true, accessState = freshAccess(requestedTab)) }
        val result = runCatching { lib.page(requestedTab, loadedOffset) }
        if (_state.value.tab != requestedTab) return
        val page = result.getOrNull()
        if (page == null) {
            val error = result.exceptionOrNull()
                ?: IllegalStateException("media query failed")
            if (error is kotlinx.coroutines.CancellationException) throw error
            // Reset the queued flag on the error path too: a MediaStore event
            // arriving during a FAILED load used to strand refreshQueued=true,
            // after which refreshLoaded() would defer every later refresh.
            refreshQueued = false
            val kind = MediaAccess.classifyFailure(error)
            setState {
                it.copy(
                    loading = false, exhausted = false,
                    error = error.message ?: error.javaClass.simpleName,
                    errorKind = kind,
                    accessState = if (kind == MediaLoadErrorKind.PERMISSION_DENIED) {
                        MediaAccessState.DENIED
                    } else {
                        it.accessState
                    }
                )
            }
            reindex()
            persist()
            return
        }
        loadedOffset += page.size
        val seen = _state.value.media.mapTo(HashSet()) { it.id }
        setState {
            it.copy(
                media = it.media + page.filter { m -> seen.add(m.id) },
                exhausted = page.size < MediaLibrary.PAGE_SIZE,
                loading = false,
                error = null, errorKind = null
            )
        }
        reindex()
        persist()
        if (refreshQueued) {
            refreshQueued = false
            reloadLoadedPages()
        }
    }

    fun refreshLoaded() {
        if (_state.value.loading) { refreshQueued = true; return }
        viewModelScope.launch {
            if (loadedOffset == 0) loadMore() else reloadLoadedPages()
        }
    }

    fun registerObserver(onChange: () -> Unit): () -> Unit = lib.observeChanges(onChange)

    private fun setState(transform: (MediaUiState) -> MediaUiState) {
        _state.value = transform(_state.value)
    }

    private fun reindex() {
        positions = _state.value.media.withIndex().associate { (i, m) -> m.idKey to i }
    }
}
