package org.openfilemanager.app.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.text.format.Formatter
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import org.openfilemanager.core.NameRules
import org.openfilemanager.app.R
import org.openfilemanager.app.ui.common.FileItem
import org.openfilemanager.core.FileKind
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import org.openfilemanager.ui.theme.isOfmDark
import org.openfilemanager.ui.uiStartAlign
import java.io.File
import java.text.DateFormat
import java.util.Date

internal sealed interface ThumbModel {
    data class DiskFile(val file: File) : ThumbModel
    data class AudioArtwork(val path: String, val modified: Long) : ThumbModel
    data class ApkIconSource(val path: String, val modified: Long) : ThumbModel
}

@Composable
fun FileThumb(item: FileItem, selected: Boolean, modifier: Modifier = Modifier, size: Dp = Dim.Tile) {
    val style = kindStyle(item.name, item.kind, item.isDir, isOfmDark())
    val ctx = LocalContext.current
    Box(
        modifier.size(size).clip(OfmTheme.shapes.sm).background(style.accent.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center
    ) {
        // The fallback glyph goes away once the picture loads, or it would show
        // through transparent images.
        var loaded by remember(item.id, item.modified) { mutableStateOf(false) }
        if (!loaded) {
            OfmIcon(style.icon, contentDescription = null, tint = style.accent, modifier = Modifier.size(size / 2))
        }
        val path = item.path
        val model: ThumbModel? = when {
            path == null -> null
            item.kind == FileKind.IMAGE || item.kind == FileKind.VIDEO -> ThumbModel.DiskFile(File(path))
            item.kind == FileKind.AUDIO -> ThumbModel.AudioArtwork(path, item.modified)
            item.name.endsWith(".apk", ignoreCase = true) -> ThumbModel.ApkIconSource(path, item.modified)
            else -> null
        }
        if (model != null) {
            AsyncImage(
                model = ImageRequest.Builder(ctx).data(when (model) {
                    is ThumbModel.DiskFile -> model.file
                    is ThumbModel.AudioArtwork -> AudioArt(model.path, model.modified)
                    is ThumbModel.ApkIconSource -> ApkIcon(model.path, model.modified)
                }).size(Size(192, 192)).build(),
                contentDescription = null, contentScale = ContentScale.Crop,
                onSuccess = { loaded = true },
                modifier = Modifier.fillMaxSize()
            )
        }
        if (selected) {
            Box(
                Modifier.align(Alignment.BottomEnd).padding(Spacing.xs).size(16.dp)
                    .background(OfmTheme.colors.accent, CircleShape)
                    .border(1.5.dp, OfmTheme.colors.surface, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                OfmIcon(Icons.Filled.Check, null, tint = OfmTheme.colors.onAccent, modifier = Modifier.size(11.dp))
            }
        }
    }
}

/** One meta fragment; mono is chosen by its type, not by the script it contains. */
data class MetaPart(val text: String, val mono: Boolean)

private val RTL_CODE_RANGES = listOf(0x0590..0x08FF, 0xFB1D..0xFDFF, 0xFE70..0xFEFF)

/** True for text that is safe to set in monospace: no right-to-left letters. */
internal fun monoSafe(text: String): Boolean = text.none { ch ->
    RTL_CODE_RANGES.any { range -> ch.code in range }
}

@Composable
fun rememberMetaParts(item: FileItem): List<MetaPart> {
    val ctx = LocalContext.current
    // Locale-keyed formatter: a process-wide lazy DateFormat would keep the
    // first locale forever (and DateFormat is not thread-safe).
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val dateFormat = remember(locale) { DateFormat.getDateInstance(DateFormat.MEDIUM, locale) }
    return remember(item.id, item.size, item.modified, item.parent, dateFormat) {
        buildList {
            if (item.isDir) add(MetaPart(ctx.getString(R.string.ui_folder), mono = false))
            else {
                if (item.size >= 0) {
                    val size = Formatter.formatShortFileSize(ctx, item.size)
                    add(MetaPart(size, mono = monoSafe(size)))
                }
                NameRules.extensionOf(item.name).takeIf { it.isNotEmpty() && it.length <= 5 }
                    ?.let { add(MetaPart(it.uppercase(), mono = true)) }
            }
            if (item.modified > 0) {
                val date = dateFormat.format(Date(item.modified))
                add(MetaPart(date, mono = monoSafe(date)))
            }
            item.parent?.let { parent ->
                val wrapped = BidiText.wrap(parent)
                add(MetaPart(wrapped, mono = monoSafe(wrapped)))
            }
        }
    }
}

@Composable
fun MetaLine(item: FileItem) {
    val parts = rememberMetaParts(item)
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
        parts.forEachIndexed { i, p ->
            if (i > 0) OfmText("·", style = OfmTheme.typography.supporting, color = OfmTheme.colors.borderInteractive)
            // Only the last part takes the leftover width, so the date is not truncated
            // to a third of the line by equal weights.
            OfmText(
                p.text, style = OfmTheme.typography.supporting.copy(
                    fontFamily = if (p.mono) FontFamily.Monospace else FontFamily.Default
                ),
                color = OfmTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (i == parts.lastIndex) Modifier.weight(1f) else Modifier
            )
        }
    }
}

/** One independent card per file. The outer padding gives 8dp between cards. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileRow(
    item: FileItem, selected: Boolean, selecting: Boolean,
    onClick: () -> Unit, onLongClick: () -> Unit, onMore: () -> Unit,
    modifier: Modifier = Modifier, showMore: Boolean = true
) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier.fillMaxWidth()
            .padding(horizontal = Dim.Gutter, vertical = Spacing.xs)
            .heightIn(min = Dim.RowMinHeight)
            .fileCard(selected)
            .semantics { if (selecting) this.selected = selected }
            .combinedClickable(onClick = onClick, onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onLongClick() })
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FileThumb(item, selected)
        Spacer(Modifier.width(Spacing.md))
        Column(Modifier.weight(1f)) {
            OfmText(
                BidiText.wrap(item.name), style = OfmTheme.typography.itemTitle,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = uiStartAlign(), modifier = Modifier.fillMaxWidth()
            )
            MetaLine(item)
        }
        if (selecting && !selected) {
            Box(
                Modifier.padding(start = Spacing.sm).size(18.dp)
                    .border(Dim.StrokeSelected, OfmTheme.colors.borderInteractive, CircleShape)
            )
        }
        if (!selecting && showMore) {
            OfmIconButton(onClick = onMore, modifier = Modifier.size(Dim.TouchTarget)) {
                OfmIcon(Icons.Outlined.MoreVert, stringResource(R.string.ui_more), tint = OfmTheme.colors.textSecondary)
            }
        }
    }
}

/** Card surface shared by rows and grid cells: no shadow, 2dp accent outline when selected. */
@Composable
private fun Modifier.fileCard(selected: Boolean): Modifier {
    val c = OfmTheme.colors
    val shape = OfmTheme.shapes.lg
    val outline = when {
        selected -> c.accent
        c.isDark -> Color.Transparent
        else -> c.borderDecorative
    }
    return clip(shape)
        .background(if (selected) c.surfaceSelected else c.surface)
        .border(if (selected) Dim.StrokeSelected else Dim.StrokeHairline, outline, shape)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileGridCell(
    item: FileItem, selected: Boolean,
    onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    Column(
        modifier.fileCard(selected)
            .semantics { this.selected = selected }
            .combinedClickable(onClick = onClick, onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onLongClick() })
            .padding(Spacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        FileThumb(item, selected, size = Dim.GridThumb)
        OfmText(
            BidiText.wrap(item.name), style = OfmTheme.typography.body, minLines = 2, maxLines = 2,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
        )
    }
}
