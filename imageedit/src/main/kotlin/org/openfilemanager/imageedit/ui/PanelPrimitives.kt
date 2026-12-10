package org.openfilemanager.imageedit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.core.imageedit.FloatRect
import org.openfilemanager.imageedit.model.EditorTool

val LocalPanelMaxHeight = androidx.compose.runtime.compositionLocalOf { 300.dp }

@Composable
fun PanelColumn(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = LocalPanelMaxHeight.current)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content
    )
}

@Composable
fun PanelLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onCommit: (Float, Boolean) -> Unit
) {
    var latest by remember { mutableFloatStateOf(value) }
    Column {
        PanelLabel(label)
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = { latest = it; onCommit(it, false) },
            valueRange = range,
            steps = steps,
            onValueChangeFinished = { onCommit(latest, true) },
            thumb = {
                Box(
                    Modifier
                        .size(18.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                )
            }
        )
    }
}

@Composable
fun EditorToolPanel(
    vm: ImageEditorViewModel,
    state: EditorUiState,
    cropRect: FloatRect?,
    onCropRectChange: (FloatRect?) -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
    when (state.tool) {
        org.openfilemanager.imageedit.model.EditorTool.ADJUST -> AdjustToolPanel(vm, state)
        org.openfilemanager.imageedit.model.EditorTool.TEXT -> TextToolPanel(vm, state)
        org.openfilemanager.imageedit.model.EditorTool.CROP -> CropToolPanel(vm, state, cropRect, onCropRectChange)
        org.openfilemanager.imageedit.model.EditorTool.IMAGE -> ImageToolPanel(vm, state)
        org.openfilemanager.imageedit.model.EditorTool.DRAW -> DrawToolPanel(vm, state)
        org.openfilemanager.imageedit.model.EditorTool.SHAPES -> ShapesToolPanel(vm, state)
        org.openfilemanager.imageedit.model.EditorTool.ROTATE -> RotateToolPanel(vm, state)
        org.openfilemanager.imageedit.model.EditorTool.CUT -> CutToolPanel(vm, state)
        org.openfilemanager.imageedit.model.EditorTool.NONE -> {}
    }
    }
}
