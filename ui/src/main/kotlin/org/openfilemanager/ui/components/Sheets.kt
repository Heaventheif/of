package org.openfilemanager.ui.components

import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import org.openfilemanager.ui.theme.OfmMotion
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import org.openfilemanager.core.FolderSort
import org.openfilemanager.core.SortDirectionCore
import org.openfilemanager.core.SortFieldCore
import org.openfilemanager.ui.R
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import org.openfilemanager.ui.uiStartAlign
import kotlin.math.roundToInt

private val DismissDragDistance = 48.dp
private val MaxSheetWidth = 560.dp
private val SheetCorner = 16.dp

/** Bottom sheet with a scrim, drag-to-dismiss on the handle, insets padding and system back close. */
@Composable
fun OfmBottomSheet(
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val c = OfmTheme.colors
    val scope = rememberCoroutineScope()
    // 1 = fully below the screen, 0 = in place.
    val hidden = remember { Animatable(1f) }
    var closing by remember { mutableStateOf(false) }
    val dismiss: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch {
                hidden.animateTo(1f, tween(OfmMotion.SheetMillis))
                onDismissRequest()
            }
        }
    }
    LaunchedEffect(Unit) { hidden.animateTo(0f, tween(OfmMotion.SheetMillis)) }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val noIndication = remember { MutableInteractionSource() }
        val closeLabel = stringResource(R.string.ui_close)
        Box(Modifier.fillMaxSize().background(c.scrim).statusBarsPadding()) {
            Box(
                Modifier.fillMaxSize()
                    .semantics { contentDescription = closeLabel }
                    .clickable(
                        interactionSource = noIndication, indication = null,
                        onClickLabel = closeLabel, onClick = dismiss
                    )
            )
            SheetPanel(
                hiddenFraction = { hidden.value },
                onDismiss = dismiss,
                modifier = Modifier.align(Alignment.BottomCenter),
                content = content
            )
        }
    }
}

@Composable
private fun SheetPanel(
    hiddenFraction: () -> Float,
    onDismiss: () -> Unit,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val c = OfmTheme.colors
    val shape = OfmTheme.shapes.sheet
    val scope = rememberCoroutineScope()
    // The sheet follows the finger while dragging; it dismisses only after
    // the drag ends past the threshold.
    val dragOffset = remember { Animatable(0f) }
    val dismissPx = with(LocalDensity.current) { DismissDragDistance.toPx() }
    val sheetLabel = stringResource(R.string.ui_bottom_sheet)
    Column(
        modifier.widthIn(max = MaxSheetWidth).fillMaxWidth()
            .offset { IntOffset(0, dragOffset.value.roundToInt()) }
            .graphicsLayer { translationY = hiddenFraction() * size.height }
            .semantics { paneTitle = sheetLabel }
            .clip(shape)
            .background(c.surface)
            .drawWithContent {
                drawContent()
                // Hairline along the rounded top; the bottom edge falls outside the clip.
                val stroke = 1.dp.toPx()
                val corner = SheetCorner.toPx()
                drawRoundRect(
                    color = c.borderDecorative,
                    topLeft = Offset(stroke / 2f, stroke / 2f),
                    size = Size(size.width - stroke, size.height + corner),
                    cornerRadius = CornerRadius(corner, corner),
                    style = Stroke(stroke)
                )
            }
            // Absorbs taps so they do not reach the scrim.
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        Box(
            Modifier.fillMaxWidth()
                .pointerInput(dismissPx) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (dragOffset.value > dismissPx) onDismiss()
                            else scope.launch { dragOffset.animateTo(0f) }
                        },
                        onDragCancel = { scope.launch { dragOffset.animateTo(0f) } }
                    ) { change, dragAmount ->
                        change.consume()
                        scope.launch { dragOffset.snapTo((dragOffset.value + dragAmount).coerceAtLeast(0f)) }
                    }
                }
                .padding(vertical = Spacing.md),
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.size(width = 36.dp, height = 4.dp).background(c.borderInteractive, OfmTheme.shapes.xs))
        }
        // Bounded height, so a scrolling child can scroll in landscape instead of clipping.
        Column(
            Modifier.weight(1f, fill = false).navigationBarsPadding().imePadding(),
            content = content
        )
    }
}

data class SheetAction(
    val icon: ImageVector, val label: String,
    val destructive: Boolean = false, val dividerBefore: Boolean = false,
    val onClick: () -> Unit
)

@Composable
fun ActionSheet(title: String?, actions: List<SheetAction>, onDismiss: () -> Unit) {
    val c = OfmTheme.colors
    OfmBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (title != null) {
                OfmText(
                    title, style = OfmTheme.typography.sectionTitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = uiStartAlign(),
                    modifier = Modifier.fillMaxWidth().padding(
                        horizontal = Dim.Gutter + Spacing.sm,
                        vertical = Spacing.sm
                    )
                )
            }
            actions.forEach { a ->
                if (a.dividerBefore) OfmDivider(Modifier.padding(vertical = Spacing.xs))
                val tint = if (a.destructive) c.danger else c.textPrimary
                Row(
                    Modifier.fillMaxWidth().heightIn(min = Dim.SheetItem)
                        .clickable { onDismiss(); a.onClick() }
                        .padding(horizontal = Dim.Gutter + Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BorderedIcon(a.icon, tint = if (a.destructive) tint else c.accent)
                    Spacer(Modifier.width(Spacing.lg))
                    OfmText(a.label, style = OfmTheme.typography.body, color = tint)
                }
            }
            Spacer(Modifier.size(Spacing.md))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SortSheet(current: FolderSort, onPick: (FolderSort) -> Unit, onDismiss: () -> Unit) {
    val c = OfmTheme.colors
    val fields = listOf(
        SortFieldCore.NAME to R.string.ui_sort_name, SortFieldCore.MODIFIED to R.string.ui_sort_modified,
        SortFieldCore.SIZE to R.string.ui_sort_size, SortFieldCore.TYPE to R.string.ui_sort_type
    )
    OfmBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            OfmText(
                stringResource(R.string.ui_sort_by), style = OfmTheme.typography.sectionTitle,
                textAlign = uiStartAlign(),
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = Dim.Gutter + Spacing.sm, vertical = Spacing.sm)
            )
            fields.forEach { (field, label) ->
                val isSelected = field == current.field
                Row(
                    Modifier.fillMaxWidth().heightIn(min = Dim.SheetItem)
                        .selectable(selected = isSelected, role = Role.RadioButton) {
                            onPick(current.copy(field = field))
                        }
                        .padding(horizontal = Dim.Gutter + Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OfmText(stringResource(label), style = OfmTheme.typography.body, modifier = Modifier.weight(1f))
                    if (isSelected) OfmIcon(Icons.Filled.Check, null, tint = c.accent, size = 20.dp)
                }
            }
            OfmDivider(Modifier.padding(vertical = Spacing.sm))
            FlowRow(
                Modifier.padding(horizontal = Dim.Gutter + Spacing.sm),
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.md)
            ) {
                OfmChip(
                    text = stringResource(R.string.ui_ascending),
                    selected = current.direction == SortDirectionCore.ASCENDING,
                    role = Role.RadioButton,
                    onClick = { onPick(current.copy(direction = SortDirectionCore.ASCENDING)) }
                )
                OfmChip(
                    text = stringResource(R.string.ui_descending),
                    selected = current.direction == SortDirectionCore.DESCENDING,
                    role = Role.RadioButton,
                    onClick = { onPick(current.copy(direction = SortDirectionCore.DESCENDING)) }
                )
            }
            Spacer(Modifier.size(Spacing.lg))
        }
    }
}
