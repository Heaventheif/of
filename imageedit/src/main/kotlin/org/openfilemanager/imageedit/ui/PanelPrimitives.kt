@file:Suppress("MagicNumber")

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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt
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

val LocalPanelMaxHeight = compositionLocalOf { 300.dp }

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

/** Thin track and small thumb shared by every editor slider. */
@OptIn(ExperimentalMaterial3Api::class)
@Suppress("FunctionNaming", "LongParameterList")
@Composable
fun EditorSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onFinished: () -> Unit = {},
    steps: Int = 0,
    trackBrush: Brush? = null
) {
    val active = MaterialTheme.colorScheme.primary
    val inactive = MaterialTheme.colorScheme.surfaceVariant
    Slider(
        value = value.coerceIn(range.start, range.endInclusive),
        onValueChange = onValueChange,
        onValueChangeFinished = onFinished,
        valueRange = range,
        steps = steps,
        modifier = Modifier.height(32.dp),
        thumb = {
            Box(
                Modifier
                    .size(16.dp)
                    .background(Color.White, CircleShape)
                    .border(3.dp, active, CircleShape)
            )
        },
        track = { slider ->
            val span = slider.valueRange.endInclusive - slider.valueRange.start
            val fraction = if (span > 0f) ((slider.value - slider.valueRange.start) / span).coerceIn(0f, 1f) else 0f
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(if (trackBrush != null) 8.dp else 4.dp)
                    .clip(CircleShape)
                    .then(if (trackBrush != null) Modifier.background(trackBrush) else Modifier.background(inactive))
            ) {
                if (trackBrush == null) Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(active))
            }
        }
    )
}

@Suppress("FunctionNaming", "LongParameterList")
@Composable
fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    trackBrush: Brush? = null,
    onCommit: (Float, Boolean) -> Unit
) {
    // Local value while dragging, so the thumb follows the finger even when
    // the caller only applies the value on release.
    var drag by remember { mutableStateOf<Float?>(null) }
    val shown = drag ?: value
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            PanelLabel(label)
            // Ranges up to 1 are fractions of the image and read as percentages.
            PanelLabel(if (range.endInclusive <= 1f) "${(shown * 100f).roundToInt()}%" else "${shown.roundToInt()}")
        }
        EditorSlider(
            value = shown,
            range = range,
            steps = steps,
            trackBrush = trackBrush,
            onValueChange = { drag = it; onCommit(it, false) },
            onFinished = {
                drag?.let { onCommit(it, true) }
                drag = null
            }
        )
    }
}

@Composable
fun EditorToolPanel(
    vm: ImageEditorViewModel,
    state: EditorUiState
) {
    Column(Modifier.fillMaxWidth()) {
    when (state.tool) {
        org.openfilemanager.imageedit.model.EditorTool.ADJUST -> AdjustToolPanel(vm, state)
        org.openfilemanager.imageedit.model.EditorTool.TEXT -> TextToolPanel(vm, state)
        org.openfilemanager.imageedit.model.EditorTool.CROP -> CropToolPanel(vm, state)
        org.openfilemanager.imageedit.model.EditorTool.IMAGE -> ImageToolPanel(vm, state)
        org.openfilemanager.imageedit.model.EditorTool.DRAW -> DrawToolPanel(vm, state)
        org.openfilemanager.imageedit.model.EditorTool.SHAPES -> ShapesToolPanel(vm, state)
        org.openfilemanager.imageedit.model.EditorTool.ROTATE -> RotateToolPanel(vm, state)
        org.openfilemanager.imageedit.model.EditorTool.CUT -> CutToolPanel(vm, state)
        org.openfilemanager.imageedit.model.EditorTool.NONE -> {}
    }
    }
}
