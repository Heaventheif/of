@file:Suppress("MagicNumber")

package org.openfilemanager.imageedit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.ui.components.OfmSlider
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import kotlin.math.roundToInt

val LocalPanelMaxHeight = compositionLocalOf { 300.dp }

@Composable
fun PanelColumn(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = LocalPanelMaxHeight.current)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg, vertical = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        content = content
    )
}

@Composable
fun PanelLabel(text: String) {
    OfmText(text, style = OfmTheme.typography.label, color = OfmTheme.colors.textSecondary)
}

/** Thin track and small thumb shared by every editor slider. */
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
    OfmSlider(
        value = value.coerceIn(range.start, range.endInclusive),
        onValueChange = onValueChange,
        onValueChangeFinished = onFinished,
        valueRange = range,
        steps = steps,
        trackBrush = trackBrush,
        trackColor = OfmTheme.colors.surfaceRaised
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
    suffix: String = "",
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
            val readout = if (range.endInclusive <= 1f) {
                "${(shown * 100f).roundToInt()}%"
            } else {
                "${shown.roundToInt()}$suffix"
            }
            // Isolated as LTR so a sign or unit does not jump sides in Arabic.
            OfmText(
                "\u2066$readout\u2069", style = OfmTheme.typography.mono,
                color = OfmTheme.colors.textSecondary
            )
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
