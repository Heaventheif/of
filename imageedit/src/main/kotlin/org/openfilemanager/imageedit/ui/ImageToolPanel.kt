package org.openfilemanager.imageedit.ui

import androidx.compose.ui.semantics.Role
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.ChangeCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.PipFit
import org.openfilemanager.imageedit.model.PipMask
import org.openfilemanager.imageedit.ui.PanelLabel
import org.openfilemanager.ui.components.OfmButton
import org.openfilemanager.ui.components.OfmButtonVariant
import org.openfilemanager.ui.components.OfmChip
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.theme.Spacing

@Composable
internal fun ImageToolPanel(vm: ImageEditorViewModel, state: EditorUiState) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) vm.addImageLayer(uri.toString())
    }
    val replacePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) vm.replaceSelectedImage(uri.toString())
    }
    val sel = state.selected as? EditLayer.Image
    PanelColumn {
        OfmButton(variant = OfmButtonVariant.Secondary, onClick = { picker.launch("image/*") }) {
            OfmIcon(Icons.Outlined.AddPhotoAlternate, null)
            Spacer(Modifier.width(Spacing.sm))
            OfmText(stringResource(R.string.ie_add_image))
        }
        if (sel != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                OfmIconButton(onClick = { replacePicker.launch("image/*") }) {
                    OfmIcon(Icons.Outlined.ChangeCircle, stringResource(R.string.ie_pip_replace))
                }
                OfmIconButton(onClick = { vm.duplicateSelectedImage() }) {
                    OfmIcon(Icons.Outlined.ContentCopy, stringResource(R.string.ie_pip_duplicate))
                }
                OfmIconButton(onClick = { vm.toggleSelectedImageVisible() }) {
                    OfmIcon(
                        if (sel.visible) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                        stringResource(R.string.ie_pip_toggle_visible)
                    )
                }
                OfmIconButton(onClick = { vm.flipSelectedImage(horizontal = true) }) {
                    OfmIcon(Icons.Outlined.SwapHoriz, stringResource(R.string.ie_flip_h))
                }
                OfmIconButton(onClick = { vm.flipSelectedImage(horizontal = false) }) {
                    OfmIcon(Icons.Outlined.SwapVert, stringResource(R.string.ie_flip_v))
                }
            }

            PanelLabel(stringResource(R.string.ie_pip_presets))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                OfmChip(role = Role.RadioButton,
                    selected = sel.style.mask == PipMask.RECT && sel.style.borderWidthFrac == 0f &&
                        !sel.style.shadow,
                    onClick = { vm.applyPipPreset(ImageEditorViewModel.PipPreset.PLAIN) },
                    label = { OfmText(stringResource(R.string.ie_pip_preset_plain)) })
                OfmChip(role = Role.RadioButton, selected = sel.style.mask == PipMask.CIRCLE,
                    onClick = { vm.applyPipPreset(ImageEditorViewModel.PipPreset.CIRCLE) },
                    label = { OfmText(stringResource(R.string.ie_pip_preset_circle)) })
                OfmChip(
                    role = Role.RadioButton,
                    selected = sel.style.mask == PipMask.ROUNDED && sel.style.frameWidthFrac > 0f,
                    onClick = { vm.applyPipPreset(ImageEditorViewModel.PipPreset.CARD) },
                    label = { OfmText(stringResource(R.string.ie_pip_preset_card)) })
                OfmChip(role = Role.RadioButton, selected = sel.style.polaroid,
                    onClick = { vm.applyPipPreset(ImageEditorViewModel.PipPreset.POLAROID) },
                    label = { OfmText(stringResource(R.string.ie_pip_preset_polaroid)) })
                OfmChip(
                    role = Role.RadioButton,
                    selected = sel.style.borderWidthFrac > 0f && sel.style.frameWidthFrac == 0f,
                    onClick = { vm.applyPipPreset(ImageEditorViewModel.PipPreset.STICKER) },
                    label = { OfmText(stringResource(R.string.ie_pip_preset_sticker)) })
            }

            PanelLabel(stringResource(R.string.ie_pip_mask))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                listOf(
                    PipMask.RECT to R.string.ie_pip_mask_rect,
                    PipMask.ROUNDED to R.string.ie_pip_mask_rounded,
                    PipMask.CIRCLE to R.string.ie_pip_mask_circle,
                    PipMask.ELLIPSE to R.string.ie_pip_mask_ellipse,
                    PipMask.SQUIRCLE to R.string.ie_pip_mask_squircle
                ).forEach { (mask, label) ->
                    OfmChip(role = Role.RadioButton, selected = sel.style.mask == mask,
                        onClick = { vm.updateSelectedImage { it.copy(style = it.style.copy(mask = mask)) } },
                        label = { OfmText(stringResource(label)) })
                }
            }
            if (sel.style.mask == PipMask.ROUNDED || sel.style.mask == PipMask.SQUIRCLE) {
                LabeledSlider(stringResource(R.string.ie_pip_corner_radius),
                    sel.style.cornerRadiusFrac, 0f..0.5f) { v, done ->
                    vm.beginSliderCommit()
                    vm.updateSelectedImage(record = false) { it.copy(style = it.style.copy(cornerRadiusFrac = v)) }
                    if (done) vm.endSliderCommit()
                }
            }

            PanelLabel(stringResource(R.string.ie_pip_fit))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                listOf(
                    PipFit.COVER to R.string.ie_pip_fit_cover,
                    PipFit.CONTAIN to R.string.ie_pip_fit_contain,
                    PipFit.STRETCH to R.string.ie_pip_fit_stretch
                ).forEach { (fit, label) ->
                    OfmChip(role = Role.RadioButton, selected = sel.fit == fit,
                        onClick = { vm.updateSelectedImage { it.copy(fit = fit) } },
                        label = { OfmText(stringResource(label)) })
                }
                OfmChip(role = Role.Button, selected = false,
                    onClick = {
                        vm.updateSelectedImage {
                            it.copy(docWidth = it.frameHeightDoc, docHeight = it.docWidth)
                        }
                    },
                    label = { OfmText(stringResource(R.string.ie_pip_fit_swap)) })
            }

            LabeledSlider(stringResource(R.string.ie_pip_border_width),
                sel.style.borderWidthFrac, 0f..0.1f) { v, done ->
                vm.beginSliderCommit()
                vm.updateSelectedImage(record = false) { it.copy(style = it.style.copy(borderWidthFrac = v)) }
                if (done) vm.endSliderCommit()
            }
            OfmChip(role = Role.Checkbox, selected = sel.style.shadow,
                onClick = { vm.updateSelectedImage { it.copy(style = it.style.copy(shadow = !it.style.shadow)) } },
                label = { OfmText(stringResource(R.string.ie_pip_shadow)) })
            LabeledSlider(stringResource(R.string.ie_pip_frame_width),
                sel.style.frameWidthFrac, 0f..0.25f) { v, done ->
                vm.beginSliderCommit()
                vm.updateSelectedImage(record = false) { it.copy(style = it.style.copy(frameWidthFrac = v)) }
                if (done) vm.endSliderCommit()
            }

            PanelLabel(stringResource(R.string.ie_pip_align))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                OfmChip(
                    role = Role.Button,
                    selected = false, onClick = { vm.alignSelectedImage(ImageEditorViewModel.PipAlign.CENTER_H) },
                    label = { OfmText(stringResource(R.string.ie_pip_align_center_h)) })
                OfmChip(
                    role = Role.Button,
                    selected = false, onClick = { vm.alignSelectedImage(ImageEditorViewModel.PipAlign.CENTER_V) },
                    label = { OfmText(stringResource(R.string.ie_pip_align_center_v)) })
                OfmChip(
                    role = Role.Button,
                    selected = false, onClick = { vm.alignSelectedImage(ImageEditorViewModel.PipAlign.FIT_WIDTH) },
                    label = { OfmText(stringResource(R.string.ie_pip_align_fit_width)) })
                OfmChip(
                    role = Role.Button,
                    selected = false, onClick = { vm.alignSelectedImage(ImageEditorViewModel.PipAlign.FILL) },
                    label = { OfmText(stringResource(R.string.ie_pip_align_fill)) })
            }

            LayerCommonRow(vm, state)
        } else {
            PanelLabel(stringResource(R.string.ie_image_hint))
        }
    }
}
