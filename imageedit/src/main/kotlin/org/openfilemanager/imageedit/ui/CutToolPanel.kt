@file:Suppress("MagicNumber")
@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package org.openfilemanager.imageedit.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.CropDin
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.InvertColors
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Square
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.openfilemanager.core.imageedit.CutShape
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.model.CutBackdrop
import org.openfilemanager.imageedit.model.CutCombine
import org.openfilemanager.imageedit.model.CutMode
import org.openfilemanager.imageedit.model.CutOp
import org.openfilemanager.ui.components.OfmButton
import org.openfilemanager.ui.components.OfmButtonVariant
import org.openfilemanager.ui.components.OfmCheckbox
import org.openfilemanager.ui.components.OfmChip
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.OfmTextButton
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

private enum class CutTab(val label: Int) {
    MODE(R.string.ie_cut_tab_mode),
    SHAPE(R.string.ie_cut_shape),
    REFINE(R.string.ie_cut_tab_refine),
    BACKDROP(R.string.ie_cut_tab_backdrop)
}

private val CutMode.drawsShapes: Boolean get() = this == CutMode.KEEP || this == CutMode.ERASE

@Composable
fun CutToolPanel(vm: ImageEditorViewModel, state: EditorUiState) {
    var tab by rememberSaveable { mutableStateOf(CutTab.MODE) }
    // Brush and wand modes have no shape, so that tab goes away with them.
    val tabs = CutTab.entries.filter { it != CutTab.SHAPE || state.cutMode.drawsShapes }
    val shown = if (tab in tabs) tab else CutTab.MODE

    PanelColumn {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            tabs.forEach { t ->
                OfmChip(selected = shown == t, onClick = { tab = t }, label = { OfmText(stringResource(t.label)) })
            }
        }
        when (shown) {
            CutTab.MODE -> CutModeSection(vm, state.cutMode)
            CutTab.SHAPE -> CutShapeSection(vm, state)
            CutTab.REFINE -> CutRefineSection(vm, state)
            CutTab.BACKDROP -> CutBackdropSection(vm, state.cutBackdrop)
        }
        // Outside the tabs: a pending shape must stay applicable from any of them.
        if (state.cutMode.drawsShapes && state.cutPreview != null) CutPreviewActions(vm)
        if (state.cutOps.isNotEmpty()) CutHistoryActions(vm)
    }
}

@Composable
private fun CutModeSection(vm: ImageEditorViewModel, mode: CutMode) {
    OfmButton(
        variant = OfmButtonVariant.Secondary,
        onClick = { vm.autoRemoveBackground() },
        modifier = Modifier.fillMaxWidth()
    ) {
        OfmIcon(Icons.Outlined.AutoFixHigh, null)
        Spacer(Modifier.width(Spacing.sm))
        OfmText(stringResource(R.string.ie_cut_auto))
    }

    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        CutModeChip(mode, CutMode.KEEP, Icons.Outlined.CropFree, R.string.ie_cut_keep, vm)
        CutModeChip(mode, CutMode.ERASE, Icons.Outlined.ContentCut, R.string.ie_cut_erase, vm)
        CutModeChip(mode, CutMode.WAND, Icons.Outlined.AutoFixHigh, R.string.ie_cut_wand, vm)
        CutModeChip(mode, CutMode.ERASER, Icons.Outlined.CleaningServices, R.string.ie_cut_eraser, vm)
        CutModeChip(mode, CutMode.RESTORE, Icons.Outlined.History, R.string.ie_cut_restore, vm)
        CutModeChip(mode, CutMode.MOSAIC, Icons.Outlined.BlurOn, R.string.ie_cut_mosaic, vm)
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
}

@Composable
private fun CutBackdropSection(vm: ImageEditorViewModel, current: CutBackdrop) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        CutBackdropChip(current, CutBackdrop.CHECKER, R.string.ie_cut_backdrop_checker, vm)
        CutBackdropChip(current, CutBackdrop.WHITE, R.string.ie_cut_backdrop_white, vm)
        CutBackdropChip(current, CutBackdrop.BLACK, R.string.ie_cut_backdrop_black, vm)
        CutBackdropChip(current, CutBackdrop.RED, R.string.ie_cut_backdrop_red, vm)
    }
}

@Composable
private fun CutShapeSection(vm: ImageEditorViewModel, state: EditorUiState) {
    PanelLabel(stringResource(R.string.ie_cut_shape))
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        CutShapeChip(state.cutShape, CutShape.FREE, Icons.Outlined.Gesture, R.string.ie_cut_shape_free, vm)
        CutShapeChip(state.cutShape, CutShape.RECT, Icons.Outlined.CropDin, R.string.ie_cut_shape_rect, vm)
        CutShapeChip(
            state.cutShape, CutShape.SQUARE, Icons.Outlined.Square,
            R.string.ie_cut_shape_square, vm
        )
        CutShapeChip(
            state.cutShape, CutShape.ELLIPSE, Icons.Outlined.Circle,
            R.string.ie_cut_shape_ellipse, vm
        )
        CutShapeChip(
            state.cutShape, CutShape.CIRCLE, Icons.Outlined.RadioButtonUnchecked,
            R.string.ie_cut_shape_circle, vm
        )
    }
    if (state.cutShape == CutShape.CIRCLE) {
        PanelLabel(stringResource(R.string.ie_cut_shape_circle_hint))
    }
    if (state.cutShape != CutShape.FREE) {
        PanelLabel(stringResource(R.string.ie_cut_hint_shape))
    }
    // Polygon lasso: tap to add corners instead of dragging.
    OfmChip(
        selected = state.cutPolygon,
        role = Role.Checkbox,
        onClick = { vm.setCutPolygon(!state.cutPolygon) },
        label = { OfmText(stringResource(R.string.ie_cut_polygon), maxLines = 1) }
    )
    if (state.cutPolygon) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            OfmButton(variant = OfmButtonVariant.Outlined, onClick = { vm.closeCutPolygon() }) {
                OfmText(stringResource(R.string.ie_cut_polygon_close))
            }
            OfmButton(variant = OfmButtonVariant.Outlined, onClick = { vm.undoCutPolygonPoint() }) {
                OfmText(stringResource(R.string.ie_cut_polygon_undo_point))
            }
            OfmTextButton(onClick = { vm.cancelCutPolygon() }) {
                OfmText(stringResource(R.string.ie_cut_polygon_cancel))
            }
        }
        PanelLabel(stringResource(R.string.ie_cut_polygon_hint))
    }
}

@Composable
private fun CutRefineSection(vm: ImageEditorViewModel, state: EditorUiState) {
    val last = state.cutOps.lastOrNull()
    val lastFeather = when (last) {
        is CutOp.Keep, is CutOp.Erase, is CutOp.Wand, is CutOp.AutoBg -> last.feather
        else -> null
    }
    val feather = lastFeather ?: state.cutFeather
    when (state.cutMode) {
        CutMode.KEEP, CutMode.ERASE -> {
            CutCombineSection(vm, state)
            CutSlider(vm, stringResource(R.string.ie_cut_feather), feather, 0..100) { v ->
                vm.setCutTuning(feather = v)
            }
        }
        CutMode.WAND -> CutWandSection(vm, state, feather)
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
}

@Composable
private fun CutCombineSection(vm: ImageEditorViewModel, state: EditorUiState) {
    // How this shape joins the cuts already applied.
    PanelLabel(stringResource(R.string.ie_cut_combine))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        CutCombineChip(state, CutCombine.ADD, vm)
        CutCombineChip(state, CutCombine.SUBTRACT, vm)
        CutCombineChip(state, CutCombine.REPLACE, vm)
    }
    val plain = state.transform.quarterTurns % 4 == 0 &&
        state.transform.freeRotation == 0f && !state.transform.flipH &&
        !state.transform.flipV && state.transform.crop == null
    Row(
        Modifier.fillMaxWidth().toggleable(
            value = state.cutAutoTrim,
            enabled = plain,
            role = Role.Checkbox,
            onValueChange = { vm.setCutAutoTrim(it) }
        ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OfmCheckbox(checked = state.cutAutoTrim, onCheckedChange = null, enabled = plain)
        OfmText(stringResource(R.string.ie_cut_trim))
    }
    if (!plain) PanelLabel(stringResource(R.string.ie_cut_trim_unavailable))
}

@Composable
private fun CutWandSection(vm: ImageEditorViewModel, state: EditorUiState, feather: Int) {
    val last = state.cutOps.lastOrNull()
    val lastTol = (last as? CutOp.Wand)?.tolerance ?: (last as? CutOp.AutoBg)?.tolerance
    val lastEdge = (last as? CutOp.Wand)?.edgeStop ?: (last as? CutOp.AutoBg)?.edgeStop
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        OfmChip(
            selected = !state.cutWandGlobal,
            role = Role.RadioButton,
            onClick = { vm.setWandGlobal(false) },
            label = { OfmText(stringResource(R.string.ie_cut_wand_contiguous), maxLines = 1) },
            leadingIcon = { OfmIcon(Icons.Outlined.Gesture, null, Modifier.size(18.dp)) }
        )
        OfmChip(
            selected = state.cutWandGlobal,
            role = Role.RadioButton,
            onClick = { vm.setWandGlobal(true) },
            label = { OfmText(stringResource(R.string.ie_cut_wand_global), maxLines = 1) },
            leadingIcon = { OfmIcon(Icons.Outlined.Public, null, Modifier.size(18.dp)) }
        )
    }
    CutSlider(vm, stringResource(R.string.ie_cut_tolerance), lastTol ?: state.cutTolerance, 0..100) { v ->
        vm.setCutTuning(tolerance = v)
    }
    CutSlider(vm, stringResource(R.string.ie_cut_edge), lastEdge ?: state.cutEdge, 0..100) { v ->
        vm.setCutTuning(edgeStop = v)
    }
    CutSlider(vm, stringResource(R.string.ie_cut_feather), feather, 0..100) { v ->
        vm.setCutTuning(feather = v)
    }
    val lastChoke = when (last) {
        is CutOp.Wand -> last.choke
        is CutOp.AutoBg -> last.choke
        else -> null
    }
    CutSlider(vm, stringResource(R.string.ie_cut_choke), lastChoke ?: state.cutChoke, -8..8) { v ->
        vm.setCutTuning(choke = v)
    }
    if (lastTol != null) PanelLabel(stringResource(R.string.ie_cut_retune_hint))
}

@Composable
private fun CutPreviewActions(vm: ImageEditorViewModel) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        OfmButton(onClick = { vm.applyCutEdit() }) {
            OfmText(stringResource(R.string.ie_cut_apply))
        }
        OfmButton(variant = OfmButtonVariant.Outlined, onClick = { vm.cancelCutEdit() }) {
            OfmText(stringResource(R.string.ie_crop_cancel))
        }
    }
    PanelLabel(stringResource(R.string.ie_cut_edit_hint))
}

@Composable
private fun CutHistoryActions(vm: ImageEditorViewModel) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        OfmButton(variant = OfmButtonVariant.Outlined, onClick = { vm.removeLastCut() }) {
            OfmIcon(Icons.AutoMirrored.Outlined.Undo, null, Modifier.size(18.dp))
            Spacer(Modifier.width(Spacing.sm))
            OfmText(stringResource(R.string.ie_cut_undo_last))
        }
        OfmButton(variant = OfmButtonVariant.Outlined, onClick = { vm.invertCut() }) {
            OfmIcon(Icons.Outlined.InvertColors, null, Modifier.size(18.dp))
            Spacer(Modifier.width(Spacing.sm))
            OfmText(stringResource(R.string.ie_cut_invert))
        }
        OfmTextButton(onClick = { vm.resetCut() }) {
            OfmIcon(Icons.Outlined.RestartAlt, null, Modifier.size(18.dp))
            Spacer(Modifier.width(Spacing.sm))
            OfmText(stringResource(R.string.ie_cut_reset), color = OfmTheme.colors.danger)
        }
    }
}
