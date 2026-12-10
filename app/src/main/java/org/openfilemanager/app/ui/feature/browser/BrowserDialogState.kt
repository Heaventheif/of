package org.openfilemanager.app.ui.feature.browser

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.openfilemanager.app.ui.common.BrowserDialog
import org.openfilemanager.app.ui.common.BrowserUiState
import org.openfilemanager.app.ui.common.FileItem
import org.openfilemanager.app.ui.common.toFileItem
import java.io.File

/**
 * Dialog open/close + SavedStateHandle encode/restore for the browser
 * (extracted from BrowserViewModel; keys/format unchanged).
 */
internal class BrowserDialogState(
    private val savedState: SavedStateHandle,
    private val state: MutableStateFlow<BrowserUiState>
) {

    private val KEY_DIALOG = "browser_dialog"

    fun openDialog(dialog: BrowserDialog) {
        savedState[KEY_DIALOG] = encodeDialog(dialog)
        state.update { it.copy(dialog = dialog) }
    }

    fun closeDialog() {
        savedState[KEY_DIALOG] = null
        state.update { it.copy(dialog = null) }
    }

    fun restoreDialog(): BrowserDialog? {
        val kind = savedState.get<String>(KEY_DIALOG) ?: return null
        val renamePath = savedState.get<String?>("dialog_rename_path")
        val openAsPath = savedState.get<String?>("dialog_openas_path")
        val compress = savedState.get<Boolean>("dialog_compress") ?: false
        fun itemAt(path: String?): FileItem? =
            path?.let { p -> File(p).takeIf { it.exists() }?.toFileItem() }
        val renameItem = itemAt(renamePath)
        if (!DialogRestorePolicy.canRestore(kind, compress, renamePath != null, renameItem != null)) return null
        return when (kind) {
            "name" -> BrowserDialog.Name(
                titleKey = savedState.get<Int>("dialog_title") ?: 0,
                initial = savedState.get<String>("dialog_initial") ?: "",
                renameItem = renameItem,
                compress = false
            )
            "sort" -> BrowserDialog.Sort
            "create" -> BrowserDialog.Create
            "openas" -> itemAt(openAsPath)?.let { BrowserDialog.OpenAs(it) }
            "details" -> BrowserDialog.Details(savedState.get<ArrayList<String>>("dialog_paths") ?: emptyList())
            else -> null
        }
    }

    private fun encodeDialog(d: BrowserDialog): String {
        var kind = ""
        when (d) {
            is BrowserDialog.Name -> {
                kind = "name"
                savedState["dialog_title"] = d.titleKey
                savedState["dialog_initial"] = d.initial
                savedState["dialog_compress"] = d.compress
                savedState["dialog_rename_path"] = d.renameItem?.path
            }
            is BrowserDialog.OpenAs -> {
                kind = "openas"
                savedState["dialog_openas_path"] = d.item.path
            }
            is BrowserDialog.Details -> {
                kind = "details"
                savedState["dialog_paths"] = ArrayList(d.paths)
            }
            BrowserDialog.ConfirmDelete -> kind = "delete"
            BrowserDialog.Sort -> kind = "sort"
            BrowserDialog.Create -> kind = "create"
            BrowserDialog.BulkRename -> kind = "bulk"
            BrowserDialog.SelectionMore -> kind = "more"
            BrowserDialog.ConfirmDiscard -> kind = "discard"
        }
        return kind
    }

}
