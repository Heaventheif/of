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

    // Complexity inherited from the original restoreDialog; the map-based
    // reads (M6) only replaced the savedState accesses.
    @Suppress("CyclomaticComplexMethod", "ReturnCount")
    fun restoreDialog(saved: Map<String, Any?> = readSavedDialog()): BrowserDialog? {
        val kind = saved[KEY_DIALOG] as? String ?: return null
        val renamePath = saved["dialog_rename_path"] as? String
        // An archive-entry rename has no path; its requested/resolved state is
        // persisted separately so it restores as a rename, never as create.
        val renameEntry = saved["dialog_rename_entry"] as? String
        val renameRequested = (saved["dialog_rename_requested"] as? Boolean) ?: (renamePath != null)
        val openAsPath = saved["dialog_openas_path"] as? String
        val compress = (saved["dialog_compress"] as? Boolean) ?: false
        fun itemAt(path: String?): FileItem? =
            path?.let { p -> File(p).takeIf { it.exists() }?.toFileItem() }
        val renameItem = itemAt(renamePath)
        val renameResolved = renameItem != null || renameEntry != null
        if (!DialogRestorePolicy.canRestore(kind, compress, renameRequested, renameResolved)) return null
        return when (kind) {
            "name" -> BrowserDialog.Name(
                titleKey = (saved["dialog_title"] as? Int) ?: 0,
                initial = (saved["dialog_initial"] as? String) ?: "",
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
            "details" -> BrowserDialog.Details(
                (saved["dialog_paths"] as? ArrayList<String>) ?: emptyList()
            )
            else -> null
        }
    }

    /**
     * Main-thread snapshot of every persisted dialog value the restore reads
     * (M6): SavedStateHandle reads must stay on Main, while the restore's
     * disk probes (existence checks) run on IO and use this snapshot.
     */
    fun readSavedDialog(): Map<String, Any?> = mapOf(
        KEY_DIALOG to savedState.get<String>(KEY_DIALOG),
        "dialog_rename_path" to savedState.get<String?>("dialog_rename_path"),
        "dialog_rename_entry" to savedState.get<String?>("dialog_rename_entry"),
        "dialog_rename_requested" to savedState.get<Boolean>("dialog_rename_requested"),
        "dialog_openas_path" to savedState.get<String?>("dialog_openas_path"),
        "dialog_compress" to savedState.get<Boolean>("dialog_compress"),
        "dialog_title" to savedState.get<Int>("dialog_title"),
        "dialog_initial" to savedState.get<String>("dialog_initial"),
        "dialog_paths" to savedState.get<ArrayList<String>>("dialog_paths")
    )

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
