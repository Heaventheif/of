package org.openfilemanager.app.ui.common

import java.io.File
import org.openfilemanager.core.FileKind
import org.openfilemanager.core.FolderSort
import org.openfilemanager.ui.components.SnackKind
sealed interface Location {
    data class Dir(val dir: File) : Location
    data class Archive(val file: File, val inner: String) : Location
}

data class FileItem(
    val id: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
    val kind: FileKind?,
    val path: String?,
    val entry: String? = null,
    val parent: String? = null
) {
    val isArchiveEntry: Boolean get() = path == null
}

class BulkRenameContext(val inputs: List<org.openfilemanager.core.RenameInput>, val existing: List<String>, val strictFat: Boolean)

data class Clipboard(val paths: List<String>, val move: Boolean, val archive: String? = null)

data class BrowserUiState(
    val location: Location,
    val items: List<FileItem> = emptyList(),
    val loading: Boolean = true,
    val selection: Set<String> = emptySet(),
    val sort: FolderSort = FolderSort(),
    val grid: Boolean = false,
    val showHidden: Boolean = false,
    val query: String? = null,
    val clipboard: Clipboard? = null,
    val archiveTruncated: Boolean = false,
    val dirTruncated: Boolean = false,
    val searchHits: List<FileItem>? = null,
    val searchBusy: Boolean = false,
    val searchTruncated: Boolean = false,
    val searchErrors: Int = 0,
    val archiveEditable: Boolean = false,
    val archiveDirty: Boolean = false,
    val saving: Boolean = false,
    val askSave: Boolean = false,
    val dialog: BrowserDialog? = null,
    val visible: List<FileItem> = emptyList()
) {
    val selecting: Boolean get() = selection.isNotEmpty()
}

sealed interface BrowserDialog {
    data class Name(
        val titleKey: Int,
        val initial: String = "",
        val renameItem: FileItem? = null,
        val compress: Boolean = false
    ) : BrowserDialog

    data object ConfirmDelete : BrowserDialog

    data object Sort : BrowserDialog

    data object Create : BrowserDialog

    data object BulkRename : BrowserDialog

    data class OpenAs(val item: FileItem) : BrowserDialog

    data object SelectionMore : BrowserDialog

    data class Details(val paths: List<String>) : BrowserDialog

    data object ConfirmDiscard : BrowserDialog
}

enum class OpenAsKind { TEXT, IMAGE, AUDIO, VIDEO, OTHER }

sealed interface UiEvent {
    data class Message(val text: String, val kind: org.openfilemanager.ui.components.SnackKind = org.openfilemanager.ui.components.SnackKind.SUCCESS) : UiEvent
    data class RenameDone(val text: String) : UiEvent
    data class OpenExtracted(val path: String, val entry: String? = null) : UiEvent
}

fun File.toFileItem(): FileItem {
    val attrs = runCatching {
        java.nio.file.Files.readAttributes(
            toPath(), java.nio.file.attribute.BasicFileAttributes::class.java
        )
    }.getOrNull()
    val dir = attrs?.isDirectory ?: isDirectory
    return FileItem(
        id = absolutePath, name = name, isDir = dir,
        size = if (dir) -1L else attrs?.size() ?: length(),
        modified = attrs?.lastModifiedTime()?.toMillis() ?: lastModified(),
        kind = if (dir) null else org.openfilemanager.core.FileKinds.of(name), path = absolutePath
    )
}
