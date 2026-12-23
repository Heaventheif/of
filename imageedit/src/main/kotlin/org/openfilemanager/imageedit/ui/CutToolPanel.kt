@file:Suppress("MagicNumber")

package org.openfilemanager.imageedit.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.CropDin
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.InvertColors
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Square
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Checkbox
import org.openfilemanager.imageedit.model.CutCombine
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.model.CutBackdrop
import org.openfilemanager.imageedit.model.CutMode
import org.openfilemanager.imageedit.model.CutOp
import org.openfilemanager.core.imageedit.CutShape
import kotlin.math.roundToInt

@Composable
fun CutToolPanel(vm: ImageEditorViewModel, state: EditorUiState) {
    val mode = state.cutMode
    val last = state.cutOps.lastOrNull()
    val lastTol = (last as? CutOp.Wand)?.tolerance ?: (last as? CutOp.AutoBg)?.tolerance
    val lastEdge = (last as? CutOp.Wand)?.edgeStop ?: (last as? CutOp.AutoBg)?.edgeStop
    val lastFeather = when (last) {
        is CutOp.Keep, is CutOp.Erase, is CutOp.Wand, is CutOp.AutoBg -> last.feather
        else -> null
    }

    PanelColumn {
        FilledTonalButton(onClick = { vm.autoRemoveBackground() }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Outlined.AutoFixHigh, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.ie_cut_auto))
        }

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CutModeChip(mode, CutMode.KEEP, Icons.Outlined.CropFree, R.string.ie_cut_keep, vm)
            CutModeChip(mode, CutMode.ERASE, Icons.Outlined.ContentCut, R.string.ie_cut_erase, vm)
            CutModeChip(mode, CutMode.WAND, Icons.Outlined.AutoFixHigh, R.string.ie_cut_wand, vm)
            CutModeChip(mode, CutMode.ERASER, Icons.Outlined.CleaningServices, R.string.ie_cut_eraser, vm)
            CutModeChip(mode, CutMode.RESTORE, Icons.Outlined.History, R.string.ie_cut_restore, vm)
            CutModeChip(mode, CutMode.MOSAIC, Icons.Outlined.BlurOn, R.string.ie_cut_mosaic, vm)
        }

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CutBackdropChip(state.cutBackdrop, CutBackdrop.CHECKER, R.string.ie_cut_backdrop_checker, vm)
            CutBackdropChip(state.cutBackdrop, CutBackdrop.WHITE, R.string.ie_cut_backdrop_white, vm)
            CutBackdropChip(state.cutBackdrop, CutBackdrop.BLACK, R.string.ie_cut_backdrop_black, vm)
            CutBackdropChip(state.cutBackdrop, CutBackdrop.RED, R.string.ie_cut_backdrop_red, vm)
        }

        PanelLabel(
            stringResource(
                when (mode) {
                    CutMode.KEEP -> R.string.ie_cut_hint_keep
                    CutMode.ERASE -> R.string.ie_cut_hint_erase
                    CutMode.WAND -> R.string.ie_cut_hint_wand
                    CutMode.ERASER -> R.string.ie_cut_hint_eraser
                    CutMode.RESTORE -> R.string.ie_cut_hint_restore
                    CutMode.MOSAIC -> R.string.ie_cut_hint_mosaic
                }
            )
        )

        when (mode) {
            CutMode.KEEP, CutMode.ERASE -> {
                PanelLabel(stringResource(R.string.ie_cut_shape))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CutShapeChip(state.cutShape, CutShape.FREE, Icons.Outlined.Gesture, R.string.ie_cut_shape_free, vm)
                    CutShapeChip(state.cutShape, CutShape.RECT, Icons.Outlined.CropDin, R.string.ie_cut_shape_rect, vm)
                    CutShapeChip(state.cutShape, CutShape.SQUARE, Icons.Outlined.Square, R.string.ie_cut_shape_square, vm)
                    CutShapeChip(state.cutShape, CutShape.ELLIPSE, Icons.Outlined.Circle, R.string.ie_cut_shape_ellipse, vm)
                    CutShapeChip(state.cutShape, CutShape.CIRCLE, Icons.Outlined.RadioButtonUnchecked, R.string.ie_cut_shape_circle, vm)
                }
                if (state.cutShape == CutShape.CIRCLE) {
                    PanelLabel(stringResource(R.string.ie_cut_shape_circle_hint))
                }
                if (state.cutShape != CutShape.FREE) {
                    PanelLabel(stringResource(R.string.ie_cut_hint_shape))
                }
                // Polygon lasso: tap to add corners instead of dragging.
                FilterChip(
                    selected = state.cutPolygon,
                    onClick = { vm.setCutPolygon(!state.cutPolygon) },
                    label = { Text(stringResource(R.string.ie_cut_polygon), maxLines = 1) }
                )
                if (state.cutPolygon) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.closeCutPolygon() }) {
                            Text(stringResource(R.string.ie_cut_polygon_close))
                        }
                        OutlinedButton(onClick = { vm.undoCutPolygonPoint() }) {
                            Text(stringResource(R.string.ie_cut_polygon_undo_point))
                        }
                        TextButton(onClick = { vm.cancelCutPolygon() }) {
                            Text(stringResource(R.string.ie_cut_polygon_cancel))
                        }
                    }
                    PanelLabel(stringResource(R.string.ie_cut_polygon_hint))
                }
                if (state.cutPreview != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { vm.applyCutEdit() }) {
                            Text(stringResource(R.string.ie_cut_apply))
                        }
                        OutlinedButton(onClick = { vm.cancelCutEdit() }) {
                            Text(stringResource(R.string.ie_crop_cancel))
                        }
                    }
                    PanelLabel(stringResource(R.string.ie_cut_edit_hint))
                }
                // How this shape joins the cuts already applied.
                PanelLabel(stringResource(R.string.ie_cut_combine))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CutCombineChip(state, CutCombine.ADD, vm)
                    CutCombineChip(state, CutCombine.SUBTRACT, vm)
                    CutCombineChip(state, CutCombine.REPLACE, vm)
                }
                val plain = state.transform.quarterTurns % 4 == 0 &&
                    state.transform.freeRotation == 0f && !state.transform.flipH &&
                    !state.transform.flipV && state.transform.crop == null
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = state.cutAutoTrim,
                        onCheckedChange = { vm.setCutAutoTrim(it) },
                        enabled = plain
                    )
                    Text(stringResource(R.string.ie_cut_trim))
                }
                if (!plain) PanelLabel(stringResource(R.string.ie_cut_trim_unavailable))
                CutSlider(vm,
                    stringResource(R.string.ie_cut_feather), lastFeather ?: state.cutFeather, 0..100
                ) { v -> vm.setCutTuning(feather = v) }
            }
            CutMode.WAND -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !state.cutWandGlobal,
                        onClick = { vm.setWandGlobal(false) },
                        label = { Text(stringResource(R.string.ie_cut_wand_contiguous), maxLines = 1) },
                        leadingIcon = { Icon(Icons.Outlined.Gesture, null, Modifier.size(18.dp)) }
                    )
                    FilterChip(
                        selected = state.cutWandGlobal,
                        onClick = { vm.setWandGlobal(true) },
                        label = { Text(stringResource(R.string.ie_cut_wand_global), maxLines = 1) },
                        leadingIcon = { Icon(Icons.Outlined.Public, null, Modifier.size(18.dp)) }
                    )
                }
                CutSlider(vm, stringResource(R.string.ie_cut_tolerance), lastTol ?: state.cutTolerance, 0..100) { v ->
                    vm.setCutTuning(tolerance = v)
                }
                CutSlider(vm, stringResource(R.string.ie_cut_edge), lastEdge ?: state.cutEdge, 0..100) { v ->
                    vm.setCutTuning(edgeStop = v)
                }
                CutSlider(vm,
                    stringResource(R.string.ie_cut_feather), lastFeather ?: state.cutFeather, 0..100
                ) { v -> vm.setCutTuning(feather = v) }
                val lastChoke = when (val last = state.cutOps.lastOrNull()) {
                    is CutOp.Wand -> last.choke
                    is CutOp.AutoBg -> last.choke
                    else -> null
                }
                CutSlider(vm, stringResource(R.string.ie_cut_choke), lastChoke ?: state.cutChoke, -8..8) { v ->
                    vm.setCutTuning(choke = v)
                }
                if (lastTol != null) PanelLabel(stringResource(R.string.ie_cut_retune_hint))
            }
            CutMode.ERASER, CutMode.RESTORE -> {
                LabeledSlider(stringResource(R.string.ie_cut_brush_size), state.cutBrushScreenPx, 6f..240f) { v, _ ->
                    vm.setCutBrush(sizeScreenPx = v)
                }
                CutSlider(vm, stringResource(R.string.ie_cut_hardness), state.cutBrushHardness, 0..100) { v ->
                    vm.setCutBrush(hardness = v)
                }
            }
            CutMode.MOSAIC -> {
                LabeledSlider(stringResource(R.string.ie_cut_brush_size), state.cutBrushScreenPx, 10f..300f) { v, _ ->
                    vm.setCutBrush(sizeScreenPx = v)
                }
            }
        }

        if (state.cutOps.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = { vm.removeLastCut() }) {
                    Icon(Icons.AutoMirrored.Outlined.Undo, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.ie_cut_undo_last))
                }
                OutlinedButton(onClick = { vm.invertCut() }) {
                    Icon(Icons.Outlined.InvertColors, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.ie_cut_invert))
                }
                TextButton(onClick = { vm.resetCut() }) {
                    Icon(Icons.Outlined.RestartAlt, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.ie_cut_reset), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun CutModeChip(
    current: CutMode, mode: CutMode, icon: ImageVector, label: Int, vm: ImageEditorViewModel
) {
    FilterChip(
        selected = current == mode,
        onClick = { vm.setCutSettings(mode = mode) },
        label = { Text(stringResource(label), maxLines = 1) },
        leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) }
    )
}

@Suppress("FunctionNaming")
@Composable
private fun CutBackdropChip(
    current: CutBackdrop, backdrop: CutBackdrop, label: Int, vm: ImageEditorViewModel
) {
    FilterChip(
        selected = current == backdrop,
        onClick = { vm.setCutBackdrop(backdrop) },
        label = { Text(stringResource(label), maxLines = 1) }
    )
}

@Suppress("FunctionNaming")
@Composable
private fun CutCombineChip(state: EditorUiState, mode: CutCombine, vm: ImageEditorViewModel) {
    FilterChip(
        selected = state.cutCombine == mode,
        onClick = { vm.setCutCombine(mode) },
        label = {
            Text(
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
private fun CutShapeChip(
    current: CutShape, shape: CutShape, icon: ImageVector, label: Int, vm: ImageEditorViewModel
) {
    FilterChip(
        selected = current == shape,
        onClick = { vm.setCutSettings(shape = shape) },
        label = { Text(stringResource(label), maxLines = 1) },
        leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) }
    )
}

@Composable
private fun CutSlider(
    vm: ImageEditorViewModel, label: String, value: Int, range: IntRange, onCommit: (Int) -> Unit
) {
    LabeledSlider(label, value.toFloat(), range.first.toFloat()..range.last.toFloat()) { v, done ->
        vm.beginCutSliderCommit()
        onCommit(v.roundToInt())
        if (done) vm.endCutSliderCommit()
    }
}
