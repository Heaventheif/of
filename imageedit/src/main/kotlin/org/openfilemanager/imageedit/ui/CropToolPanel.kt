@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package org.openfilemanager.imageedit.ui

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateLeft
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import org.openfilemanager.imageedit.CropAspect
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.R
import org.openfilemanager.ui.R as UiR
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.OfmButton
import org.openfilemanager.ui.components.OfmButtonVariant
import org.openfilemanager.ui.components.OfmChip
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.OfmTextButton
import org.openfilemanager.ui.components.OfmTextField
import org.openfilemanager.ui.components.cancelAction
import org.openfilemanager.ui.theme.Spacing

@Composable
internal fun CropToolPanel(
    vm: ImageEditorViewModel,
    state: EditorUiState
) {
    val t = state.transform
    val session = state.cropSession
    var showCustomDialog by remember { mutableStateOf(false) }
    PanelColumn {
        PanelLabel(stringResource(R.string.ie_crop_ratio))
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            OfmChip(selected = session?.aspect is CropAspect.Free || session == null,
                role = Role.RadioButton,
                onClick = { vm.setCropAspect(CropAspect.Free) },
                label = { OfmText(stringResource(R.string.ie_crop_free)) })
            OfmChip(selected = session?.aspect is CropAspect.Original,
                role = Role.RadioButton,
                onClick = { vm.setCropAspect(CropAspect.Original) },
                label = { OfmText(stringResource(R.string.ie_crop_original)) })
            CROP_ASPECTS.forEach { (aspect, label) ->
                val selected = session?.aspect.let { a ->
                    a is CropAspect.Ratio && kotlin.math.abs(a.width / a.height - aspect) < 0.01f
                }
                OfmChip(
                    selected = selected,
                    role = Role.RadioButton,
                    onClick = { vm.setCropAspect(CropAspect.Ratio(aspect, 1f)) },
                    label = { OfmText(stringResource(label)) }
                )
            }
            OfmChip(selected = session?.aspect is CropAspect.Custom,
                role = Role.RadioButton,
                onClick = { showCustomDialog = true },
                label = { OfmText(stringResource(R.string.ie_crop_custom)) })
            OfmChip(selected = false,
                role = Role.Button,
                onClick = {
                    val current = session?.frame
                    if (current != null && current.width > 0f && current.height > 0f) {
                        vm.setCropAspect(CropAspect.Ratio(current.height / current.width, 1f))
                    }
                },
                label = { OfmText(stringResource(R.string.ie_crop_swap)) })
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            OfmIconButton(onClick = { vm.rotateQuarter(-1) }) {
                OfmIcon(Icons.AutoMirrored.Outlined.RotateLeft, stringResource(R.string.ie_rotate_ccw))
            }
            OfmIconButton(onClick = { vm.rotateQuarter(1) }) {
                OfmIcon(Icons.AutoMirrored.Outlined.RotateRight, stringResource(R.string.ie_rotate_cw))
            }
            OfmIconButton(onClick = { vm.flipTransform(horizontal = true) }) {
                OfmIcon(Icons.Outlined.SwapHoriz, stringResource(R.string.ie_flip_h))
            }
            OfmIconButton(onClick = { vm.flipTransform(horizontal = false) }) {
                OfmIcon(Icons.Outlined.SwapVert, stringResource(R.string.ie_flip_v))
            }
            OfmChip(selected = session?.showGrid != false,
                role = Role.Checkbox,
                onClick = { vm.setCropGridVisible(session?.showGrid == false) },
                label = { OfmText(stringResource(R.string.ie_crop_grid)) })
        }
        LabeledSlider(stringResource(R.string.ie_straighten), t.freeRotation, -45f..45f, suffix = "°") { v, done ->
            if (done) vm.setFreeRotation(v) else vm.setFreeRotationLive(v)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            OfmButton(variant = OfmButtonVariant.Secondary, onClick = { vm.setFreeRotation(t.freeRotation - 1f) }) {
                OfmText(stringResource(R.string.ie_straighten_minus1))
            }
            OfmButton(variant = OfmButtonVariant.Secondary, onClick = { vm.setFreeRotation(t.freeRotation + 1f) }) {
                OfmText(stringResource(R.string.ie_straighten_plus1))
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            OfmButton(variant = OfmButtonVariant.Outlined, onClick = { vm.resetCropFrame() }) {
                OfmText(stringResource(R.string.ie_crop_reset))
            }
            OfmTextButton(onClick = {
                vm.cancelCropSession()
                vm.selectTool(org.openfilemanager.imageedit.model.EditorTool.CROP)
            }) { OfmText(stringResource(R.string.ie_crop_cancel)) }
            OfmButton(onClick = { vm.applyCropSession() }) { OfmText(stringResource(R.string.ie_crop_apply)) }
        }
        PanelLabel(stringResource(R.string.ie_crop_hint))
    }

    if (showCustomDialog) CustomRatioDialog(
        onDismiss = { showCustomDialog = false },
        onApply = { w, h ->
            vm.setCropAspect(CropAspect.Custom(w, h))
            showCustomDialog = false
        }
    )
}

@Composable
private fun CustomRatioDialog(
    onDismiss: () -> Unit,
    onApply: (Int, Int) -> Unit
) {
    var w by remember { mutableStateOf("1") }
    var h by remember { mutableStateOf("1") }
    fun parse(s: String): Int? = s.toIntOrNull()?.takeIf { it in 1..100 }
    val valid = parse(w) != null && parse(h) != null
    val rangeError = stringResource(R.string.ie_crop_custom_range)
    OfmDialog(
        title = stringResource(R.string.ie_crop_custom_title),
        onDismiss = onDismiss,
        text = {
            Column {
                OfmTextField(
                    value = w, onValueChange = { w = it.filter { c -> c.isDigit() }.take(3) },
                    label = stringResource(R.string.ie_crop_custom_width),
                    error = rangeError.takeIf { parse(w) == null },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(Spacing.sm))
                OfmTextField(
                    value = h, onValueChange = { h = it.filter { c -> c.isDigit() }.take(3) },
                    label = stringResource(R.string.ie_crop_custom_height),
                    error = rangeError.takeIf { parse(h) == null },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirm = DialogAction(
            stringResource(R.string.ie_crop_custom_ok),
            { onApply(parse(w) ?: 1, parse(h) ?: 1) },
            enabled = valid
        ),
        dismiss = cancelAction(onDismiss)
    )
}

private val CROP_ASPECTS = listOf(
    1f to R.string.ie_crop_1_1, (4f / 3f) to R.string.ie_crop_4_3, (3f / 4f) to R.string.ie_crop_3_4,
    (16f / 9f) to R.string.ie_crop_16_9, (9f / 16f) to R.string.ie_crop_9_16,
    (3f / 2f) to R.string.ie_crop_3_2, (2f / 3f) to R.string.ie_crop_2_3,
    (4f / 5f) to R.string.ie_crop_4_5, (5f / 4f) to R.string.ie_crop_5_4,
    (2f / 1f) to R.string.ie_crop_2_1, (1f / 2f) to R.string.ie_crop_1_2
)
