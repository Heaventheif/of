@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package org.openfilemanager.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.openfilemanager.core.pptx.Slide
import org.openfilemanager.core.pptx.SlideBlock
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.common.LocalSnack
import org.openfilemanager.ui.components.OfmDivider
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmSurface
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.SnackKind
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import org.openfilemanager.ui.uiStartAlign

private const val TITLE_SP = 18
private const val NOTES_SP = 13
private const val CELL_CHAR_DP = 8
private const val MIN_CELL_DP = 72f
private const val MAX_CELL_DP = 220f

@Composable
internal fun SlideCard(
    slide: Slide, scale: Float, onClick: () -> Unit
) {
    val clipboard = LocalClipboard.current
    val copied = stringResource(R.string.rd_copied)
    val snack = LocalSnack.current
    val scope = rememberCoroutineScope()
    fun copySlide() {
        scope.launch {
            clipboard.setClipEntry(ClipEntry(android.content.ClipData.newPlainText("pptx", slide.searchText.trim())))
            snack.show(copied, SnackKind.SUCCESS)
        }
    }
    OfmSurface(
        shape = OfmTheme.shapes.lg,
        color = OfmTheme.colors.surface,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = { copySlide() }
            )
    ) {
        Column(Modifier.padding(Spacing.lg)) {
            SlideHeader(slide, scale, onCopy = { copySlide() })
            if (slide.blocks.isEmpty() && slide.notes.isEmpty()) {
                OfmText(
                    stringResource(R.string.rd_pptx_no_text), style = OfmTheme.typography.body,
                    color = OfmTheme.colors.textSecondary, modifier = Modifier.padding(top = 8.dp)
                )
            }
            for (block in slide.blocks) when (block) {
                is SlideBlock.Text -> Column(
                    Modifier.padding(top = Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                ) {
                    for (p in block.paragraphs) ParagraphRow(p.text, p.level, p.bullet, scale)
                }
                is SlideBlock.Table -> SlideTable(block, scale)
            }
            if (slide.notes.isNotBlank()) SlideNotes(slide.notes, scale)
        }
    }
}

@Composable
private fun SlideHeader(slide: Slide, scale: Float, onCopy: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .background(OfmTheme.colors.accent, CircleShape)
                .padding(horizontal = Spacing.sm, vertical = Spacing.xs)
        ) {
            OfmText(slide.number.toString(), style = OfmTheme.typography.label, color = OfmTheme.colors.onAccent)
        }
        Spacer(Modifier.width(Spacing.sm))
        OfmText(
            BidiText.wrap(slide.title.ifBlank { stringResource(R.string.rd_slide_number, slide.number) }),
            textAlign = uiStartAlign(),
            style = OfmTheme.typography.itemTitle,
            fontSize = (TITLE_SP * scale).sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        if (slide.hidden) OfmText(
            stringResource(R.string.rd_pptx_hidden), style = OfmTheme.typography.label,
            color = OfmTheme.colors.warning,
            modifier = Modifier
                .background(OfmTheme.colors.surfaceRaised, OfmTheme.shapes.sm)
                .padding(horizontal = Spacing.sm, vertical = Spacing.xs)
        )
        OfmIconButton(onCopy) {
            OfmIcon(Icons.Outlined.ContentCopy, stringResource(R.string.rd_copy_slide), size = 20.dp)
        }
    }
}

@Composable
private fun SlideNotes(notes: String, scale: Float) {
    Column(Modifier.padding(top = 12.dp)) {
        OfmDivider(color = OfmTheme.colors.borderDecorative)
        OfmText(
            stringResource(R.string.rd_pptx_notes), style = OfmTheme.typography.label,
            color = OfmTheme.colors.accent, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
        )
        OfmText(
            BidiText.wrap(notes), style = OfmTheme.typography.body, fontSize = (NOTES_SP * scale).sp,
            textAlign = uiStartAlign(), modifier = Modifier.fillMaxWidth(),
            color = OfmTheme.colors.textSecondary
        )
    }
}

@Composable
private fun ParagraphRow(text: String, level: Int, bullet: Boolean, scale: Float) {
    Row(Modifier.fillMaxWidth().padding(start = (level * 16).dp)) {
        if (bullet) OfmText(
            if (level % 2 == 0) "•" else "–", fontSize = (15 * scale).sp,
            color = OfmTheme.colors.accent, modifier = Modifier.padding(end = 8.dp)
        )
        OfmText(
            BidiText.wrap(text), style = OfmTheme.typography.body, fontSize = (15 * scale).sp,
            textAlign = uiStartAlign(), modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun SlideTable(table: SlideBlock.Table, scale: Float) {
    val outline = OfmTheme.colors.borderDecorative
    // One width per column, sized from its longest cell, so the rows stay aligned.
    val widths = remember(table, scale) {
        List(table.rows.maxOfOrNull { it.size } ?: 0) { col ->
            val longest = table.rows.maxOf { it.getOrNull(col)?.length ?: 0 }
            (longest * CELL_CHAR_DP * scale).coerceIn(MIN_CELL_DP, MAX_CELL_DP).dp
        }
    }
    Column(
        Modifier
            .padding(top = 10.dp)
            .horizontalScroll(rememberScrollState())
            .border(1.dp, outline, OfmTheme.shapes.sm)
    ) {
        for ((r, row) in table.rows.withIndex()) Row(Modifier.height(IntrinsicSize.Min)) {
            for ((col, cell) in row.withIndex()) Box(
                Modifier
                    .width(widths[col])
                    .fillMaxHeight()
                    .background(if (r == 0) OfmTheme.colors.surfaceRaised else Color.Transparent)
                    .border(0.5.dp, outline)
                    .padding(8.dp)
            ) {
                OfmText(
                    BidiText.wrap(cell), style = OfmTheme.typography.body, fontSize = (13 * scale).sp,
                    fontWeight = if (r == 0) FontWeight.SemiBold else FontWeight.Normal
                )
            }
        }
    }
}
