package org.openfilemanager.imageedit.ui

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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.model.BrushStyle
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.ui.LabeledSlider
import org.openfilemanager.imageedit.ui.PanelColumn
import org.openfilemanager.imageedit.ui.PanelLabel
import org.openfilemanager.imageedit.ui.EditorColorRow

@Composable
internal fun DrawToolPanel(vm: ImageEditorViewModel, state: EditorUiState) {
    val sel = state.selected as? EditLayer.Stroke
    PanelColumn {
        FilterChip(
            selected = state.drawEraser,
            onClick = { vm.setDrawSettings(eraser = !state.drawEraser) },
            label = { Text(stringResource(R.string.ie_eraser_strokes)) },
            leadingIcon = { Icon(Icons.Outlined.CleaningServices, null, Modifier.size(18.dp)) }
        )
        if (!state.drawEraser) {
            PanelLabel(stringResource(R.string.ie_brush_style))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BrushStyle.entries.forEach { style ->
                    FilterChip(
                        selected = state.drawStyle == style,
                        onClick = { vm.setDrawSettings(style = style) },
                        label = { Text(stringResource(BRUSH_STYLE_LABEL[style] ?: R.string.ie_brush_pen)) },
                        leadingIcon = {
                            Icon(BRUSH_STYLE_ICON[style] ?: Icons.Outlined.Edit, null, Modifier.size(18.dp))
                        }
                    )
                }
            }
            PanelLabel(stringResource(R.string.ie_color))
            EditorColorRow(state.drawColor) { c -> vm.setDrawSettings(color = c) }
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
