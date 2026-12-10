package org.openfilemanager.app.ui.feature.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.openfilemanager.app.ui.common.BrowserUiState
import org.openfilemanager.app.ui.common.FileItem

/**
 * Selection + range-select anchor for the browser
 * (extracted from BrowserViewModel; behavior unchanged).
 */
internal class BrowserSelectionState(
    private val state: MutableStateFlow<BrowserUiState>
) {

    private var anchor: String? = null

    fun toggleSelect(id: String) {
        state.update {
            it.copy(selection = if (id in it.selection) it.selection - id else it.selection + id)
        }
        anchor = if (id in state.value.selection) id else null
    }

    fun longSelect(id: String) {
        val st = state.value
        val anchorId = anchor
        if (!st.selecting || anchorId == null || anchorId == id) { toggleSelect(id); return }
        val list = st.visible
        val a = list.indexOfFirst { it.id == anchorId }
        val b = list.indexOfFirst { it.id == id }
        if (a < 0 || b < 0) { toggleSelect(id); return }
        val range = list.subList(minOf(a, b), maxOf(a, b) + 1).map { it.id }
        state.update { it.copy(selection = it.selection + range) }
        anchor = id
    }
    fun selectAll() = state.update { it.copy(selection = it.visible.mapTo(HashSet()) { i -> i.id }) }

    fun selectedItems(): List<FileItem> = state.value.let { s -> s.visible.filter { it.id in s.selection } }

    fun orderedSelection(): List<FileItem> =
        state.value.let { s -> s.visible.filter { it.id in s.selection } }

        fun clear() {
            anchor = null
            state.update { it.copy(selection = emptySet()) }
        }
}
