package org.openfilemanager.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.TextSnippet
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import org.openfilemanager.core.FileKind
import org.openfilemanager.ui.theme.OfmKindColors

data class KindStyle(val icon: ImageVector, val accent: Color)

fun kindStyle(name: String, kind: FileKind?, isDir: Boolean, dark: Boolean = true): KindStyle = when {
    // Folders use the accent token so they stay the strongest kind cue.
    isDir -> KindStyle(Icons.Outlined.Folder, OfmKindColors.folder(dark))
    name.endsWith(".apk", ignoreCase = true) -> KindStyle(Icons.Outlined.Android, OfmKindColors.apk(dark))
    else -> when (kind) {
        FileKind.IMAGE -> KindStyle(Icons.Outlined.Image, OfmKindColors.image(dark))
        FileKind.VIDEO -> KindStyle(Icons.Outlined.VideoFile, OfmKindColors.video(dark))
        FileKind.AUDIO -> KindStyle(Icons.Outlined.AudioFile, OfmKindColors.audio(dark))
        FileKind.ARCHIVE -> KindStyle(Icons.Outlined.FolderZip, OfmKindColors.archive(dark))
        FileKind.PDF -> KindStyle(Icons.Outlined.PictureAsPdf, OfmKindColors.pdf(dark))
        FileKind.DOCUMENT -> KindStyle(Icons.Outlined.Description, OfmKindColors.document(dark))
        FileKind.SPREADSHEET -> KindStyle(Icons.Outlined.TableChart, OfmKindColors.spreadsheet(dark))
        FileKind.PRESENTATION -> KindStyle(Icons.Outlined.Slideshow, OfmKindColors.presentation(dark))
        FileKind.CODE -> KindStyle(Icons.Outlined.Code, OfmKindColors.code(dark))
        FileKind.TEXT -> KindStyle(Icons.AutoMirrored.Outlined.TextSnippet, OfmKindColors.text(dark))
        else -> KindStyle(Icons.AutoMirrored.Outlined.InsertDriveFile, OfmKindColors.other(dark))
    }
}
