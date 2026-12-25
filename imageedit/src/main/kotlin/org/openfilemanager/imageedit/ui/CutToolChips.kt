@file:Suppress("MagicNumber")

package org.openfilemanager.imageedit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import org.openfilemanager.core.imageedit.CutShape
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.model.CutBackdrop
import org.openfilemanager.imageedit.model.CutCombine
import org.openfilemanager.imageedit.model.CutMode
import org.openfilemanager.ui.components.OfmChip
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.theme.OfmTheme

@Composable
internal fun CutModeChip(
    current: CutMode, mode: CutMode, icon: ImageVector, label: Int, vm: ImageEditorViewModel
) {
    OfmChip(
        role = Role.RadioButton,
        selected = current == mode,
        onClick = { vm.setCutSettings(mode = mode) },
        label = { OfmText(stringResource(label), maxLines = 1) },
        leadingIcon = { OfmIcon(icon, null, Modifier.size(18.dp)) }
    )
}

@Suppress("FunctionNaming")
@Composable
internal fun CutBackdropChip(
    current: CutBackdrop, backdrop: CutBackdrop, label: Int, vm: ImageEditorViewModel
) {
    OfmChip(
        selected = current == backdrop,
        role = Role.RadioButton,
        onClick = { vm.setCutBackdrop(backdrop) },
        label = { OfmText(stringResource(label), maxLines = 1) },
        leadingIcon = { BackdropDot(backdrop) }
    )
}

@Composable
private fun BackdropDot(backdrop: CutBackdrop) {
    val color = when (backdrop) {
        CutBackdrop.CHECKER -> Color.Gray
        CutBackdrop.WHITE -> Color.White
        CutBackdrop.BLACK -> Color.Black
        CutBackdrop.RED -> Color.Red
    }
    val edge = OfmTheme.colors.borderInteractive
    Box(Modifier.size(12.dp).background(color, CircleShape).border(1.dp, edge, CircleShape))
}

@Suppress("FunctionNaming")
@Composable
internal fun CutCombineChip(state: EditorUiState, mode: CutCombine, vm: ImageEditorViewModel) {
    OfmChip(
        selected = state.cutCombine == mode,
        role = Role.RadioButton,
        onClick = { vm.setCutCombine(mode) },
        label = {
            OfmText(
                stringResource(
                    when (mode) {
                        CutCombine.ADD -> R.string.ie_cut_combine_add
                        CutCombine.SUBTRACT -> R.string.ie_cut_combine_subtract
                        CutCombine.REPLACE -> R.string.ie_cut_combine_replace
                    }
                ), maxLines = 1
            )
        }
    )
}

@Composable
internal fun CutShapeChip(
    current: CutShape, shape: CutShape, icon: ImageVector, label: Int, vm: ImageEditorViewModel
) {
    OfmChip(
        selected = current == shape,
        role = Role.RadioButton,
        onClick = { vm.setCutSettings(shape = shape) },
        label = { OfmText(stringResource(label), maxLines = 1) },
        leadingIcon = { OfmIcon(icon, null, Modifier.size(18.dp)) }
    )
}

@Composable
internal fun CutSlider(
    vm: ImageEditorViewModel, label: String, value: Int, range: IntRange, onCommit: (Int) -> Unit
) {
    LabeledSlider(label, value.toFloat(), range.first.toFloat()..range.last.toFloat()) { v, done ->
        vm.beginCutSliderCommit()
        onCommit(v.roundToInt())
        if (done) vm.endCutSliderCommit()
    }
}
