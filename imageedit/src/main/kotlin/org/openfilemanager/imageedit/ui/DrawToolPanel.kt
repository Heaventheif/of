package org.openfilemanager.imageedit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import org.openfilemanager.ui.theme.OfmTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.model.BrushStyle
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.ui.EditorColorRow
import org.openfilemanager.ui.components.OfmChip
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.theme.Spacing

@Composable
internal fun DrawToolPanel(vm: ImageEditorViewModel, state: EditorUiState) {
    val sel = state.selected as? EditLayer.Stroke
    PanelColumn {
        OfmChip(role = Role.Checkbox,
            selected = state.drawEraser,
            onClick = { vm.setDrawSettings(eraser = !state.drawEraser) },
            label = { OfmText(stringResource(R.string.ie_eraser_strokes)) },
            leadingIcon = { OfmIcon(Icons.Outlined.CleaningServices, null, Modifier.size(18.dp)) }
        )
        if (!state.drawEraser) {
            PanelLabel(stringResource(R.string.ie_brush_style))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                BrushStyle.entries.forEach { style ->
                    OfmChip(role = Role.RadioButton,
                        selected = state.drawStyle == style,
                        onClick = { vm.setDrawSettings(style = style) },
                        label = { OfmText(stringResource(BRUSH_STYLE_LABEL[style] ?: R.string.ie_brush_pen)) },
                        leadingIcon = {
                            OfmIcon(BRUSH_STYLE_ICON[style] ?: Icons.Outlined.Edit, null, Modifier.size(18.dp))
                        }
                    )
                }
            }
            PanelLabel(stringResource(R.string.ie_color))
            EditorColorRow(state.drawColor) { c -> vm.setDrawSettings(color = c) }
            Box(Modifier.fillMaxWidth().height(32.dp), contentAlignment = Alignment.Center) {
                // Capped so the widest brush still fits the fixed row.
                val dot = with(LocalDensity.current) { state.drawWidthScreenPx.toDp() }.coerceIn(2.dp, 32.dp)
                Box(
                    Modifier.size(dot)
                        .background(Color(state.drawColor.toInt()), CircleShape)
                        .border(1.dp, OfmTheme.colors.borderInteractive, CircleShape)
                )
            }
            LabeledSlider(stringResource(R.string.ie_brush_width), state.drawWidthScreenPx, 2f..60f) { v, _ ->
                vm.setDrawSettings(widthScreenPx = v)
            }
        } else {
            PanelLabel(stringResource(R.string.ie_eraser_hint))
        }
        if (sel != null) LayerCommonRow(vm, state)
    }
}
private val BRUSH_STYLE_LABEL = mapOf(
    BrushStyle.PEN to R.string.ie_brush_pen,
    BrushStyle.MARKER to R.string.ie_brush_marker,
    BrushStyle.NEON to R.string.ie_brush_neon
)

private val BRUSH_STYLE_ICON = mapOf(
    BrushStyle.PEN to Icons.Outlined.Edit,
    BrushStyle.MARKER to Icons.Outlined.Brush,
    BrushStyle.NEON to Icons.Outlined.AutoAwesome
)
