package org.openfilemanager.app.ui.feature.browser

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.app.ui.common.BrowserUiState
import org.openfilemanager.app.ui.common.FileItem
import org.openfilemanager.app.ui.common.Location
import org.openfilemanager.core.FileKinds
import org.openfilemanager.core.SearchEngine
import java.io.File

/**
 * Debounced directory search for the browser
 * (extracted from BrowserViewModel.setQuery; behavior unchanged).
 */
internal class BrowserSearch(
    private val state: MutableStateFlow<BrowserUiState>,
    private val scope: CoroutineScope,
    private val foldersFirst: () -> Boolean,
    private val recomputeVisible: (BrowserUiState) -> BrowserUiState
) {
        private var searchJob: Job? = null

        fun cancel() {
            searchJob?.cancel()
        }

    fun search(q: String?) {
        state.update { it.copy(query = q) }
        searchJob?.cancel()
        val text = q?.trim().orEmpty()
        val dir = (state.value.location as? Location.Dir)?.dir
        if (text.isEmpty() || dir == null) {
            state.update { recomputeVisible(it.copy(searchHits = null, searchBusy = false, searchTruncated = false, searchErrors = 0)) }
            return
        }
        state.update { it.copy(searchBusy = true) }
        val hidden = state.value.showHidden
        searchJob = scope.launch {
            delay(250)
            val report = withContext(AppDispatchers.io) {
                runCatching {
                    SearchEngine().search(dir.toPath(), SearchEngine.namePredicate(text, hidden), isCancelled = { !isActive }, includeHidden = hidden)
                }.getOrNull()
            }
            if (report == null || report.cancelled) { state.update { it.copy(searchBusy = false) }; return@launch }
            val hits = report.hits.map { h ->
                val f = File(h.dir, h.name)
                FileItem(
                    id = f.absolutePath, name = h.name, isDir = h.isDirectory,
                    size = if (h.isDirectory) -1L else h.size, modified = h.modifiedAt,
                    kind = if (h.isDirectory) null else FileKinds.of(h.name), path = f.absolutePath,
                    parent = File(h.dir).name
                )
            }
            state.update { cur ->
                if (cur.query?.trim() != text) cur
                else {
                    val next = recomputeVisible(
                        cur.copy(
                            searchHits = sortedFileItems(hits, cur.sort, foldersFirst()),
                            searchBusy = false, searchTruncated = report.truncated, searchErrors = report.errors
                        )
                    )
                    // Drop selected items that no longer exist in the results.
                    val ids = next.visible.mapTo(HashSet()) { it.id }
                    next.copy(selection = next.selection.filterTo(HashSet()) { it in ids })
                }
            }
        }
    }

}
