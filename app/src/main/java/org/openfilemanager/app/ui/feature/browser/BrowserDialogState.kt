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
        // An archive-entry rename has no path; its requested/resolved state is
        // persisted separately so it restores as a rename, never as create.
        val renameEntry = savedState.get<String?>("dialog_rename_entry")
        val renameRequested = savedState.get<Boolean>("dialog_rename_requested") ?: (renamePath != null)
        val openAsPath = savedState.get<String?>("dialog_openas_path")
        val compress = savedState.get<Boolean>("dialog_compress") ?: false
        fun itemAt(path: String?): FileItem? =
            path?.let { p -> File(p).takeIf { it.exists() }?.toFileItem() }
        val renameItem = itemAt(renamePath)
        val renameResolved = renameItem != null || renameEntry != null
        if (!DialogRestorePolicy.canRestore(kind, compress, renameRequested, renameResolved)) return null
        return when (kind) {
            "name" -> BrowserDialog.Name(
                titleKey = savedState.get<Int>("dialog_title") ?: 0,
                initial = savedState.get<String>("dialog_initial") ?: "",
                renameItem = renameItem ?: renameEntry?.let { entry ->
                    // Rebuild the archive-entry FileItem (rename needs only
                    // entry/name/isArchiveEntry; there is no backing file).
                    val trimmed = entry.trimEnd('/')
                    val name = trimmed.substringAfterLast('/')
                    val isDir = entry.endsWith('/')
                    FileItem(
                        id = "entry:$entry", name = name, isDir = isDir,
                        size = 0L, modified = 0L,
                        kind = org.openfilemanager.core.FileKinds.of(name),
                        path = null, entry = entry
                    )
                },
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
                val item = d.renameItem
                if (item != null && item.isArchiveEntry) {
                    // Archive-entry rename: keep the entry so restore can
                    // rebuild the FileItem; a plain path would lose it.
                    savedState["dialog_rename_requested"] = true
                    savedState["dialog_rename_entry"] = item.entry
                    savedState["dialog_rename_path"] = null
                } else {
                    // Clear any stale archive-entry value from an earlier
                    // dialog: at restore time it takes precedence over the path.
                    savedState["dialog_rename_requested"] = item != null
                    savedState["dialog_rename_path"] = item?.path
                    savedState["dialog_rename_entry"] = null
                }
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
