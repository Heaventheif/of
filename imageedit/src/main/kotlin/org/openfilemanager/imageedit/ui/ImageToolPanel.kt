package org.openfilemanager.imageedit.ui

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
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.PipMask
import org.openfilemanager.imageedit.model.PipFit
import org.openfilemanager.imageedit.ui.LabeledSlider
import org.openfilemanager.imageedit.ui.PanelColumn
import org.openfilemanager.imageedit.ui.PanelLabel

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
        FilledTonalButton(onClick = { picker.launch("image/*") }) {
            Icon(Icons.Outlined.AddPhotoAlternate, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.ie_add_image))
        }
        if (sel != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = { replacePicker.launch("image/*") }) {
                    Icon(Icons.Outlined.ChangeCircle, stringResource(R.string.ie_pip_replace))
                }
                IconButton(onClick = { vm.duplicateSelectedImage() }) {
                    Icon(Icons.Outlined.ContentCopy, stringResource(R.string.ie_pip_duplicate))
                }
                IconButton(onClick = { vm.toggleSelectedImageVisible() }) {
                    Icon(
                        if (sel.visible) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                        stringResource(R.string.ie_pip_toggle_visible)
                    )
                }
                IconButton(onClick = { vm.flipSelectedImage(horizontal = true) }) {
                    Icon(Icons.Outlined.SwapHoriz, stringResource(R.string.ie_flip_h))
                }
                IconButton(onClick = { vm.flipSelectedImage(horizontal = false) }) {
                    Icon(Icons.Outlined.SwapVert, stringResource(R.string.ie_flip_v))
                }
            }

            PanelLabel(stringResource(R.string.ie_pip_presets))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(selected = sel.style.mask == PipMask.RECT && sel.style.borderWidthFrac == 0f && !sel.style.shadow,
                    onClick = { vm.applyPipPreset(ImageEditorViewModel.PipPreset.PLAIN) },
                    label = { Text(stringResource(R.string.ie_pip_preset_plain)) })
                FilterChip(selected = sel.style.mask == PipMask.CIRCLE,
                    onClick = { vm.applyPipPreset(ImageEditorViewModel.PipPreset.CIRCLE) },
                    label = { Text(stringResource(R.string.ie_pip_preset_circle)) })
                FilterChip(selected = sel.style.mask == PipMask.ROUNDED && sel.style.frameWidthFrac > 0f,
                    onClick = { vm.applyPipPreset(ImageEditorViewModel.PipPreset.CARD) },
                    label = { Text(stringResource(R.string.ie_pip_preset_card)) })
                FilterChip(selected = sel.style.polaroid,
                    onClick = { vm.applyPipPreset(ImageEditorViewModel.PipPreset.POLAROID) },
                    label = { Text(stringResource(R.string.ie_pip_preset_polaroid)) })
                FilterChip(selected = sel.style.borderWidthFrac > 0f && sel.style.frameWidthFrac == 0f,
                    onClick = { vm.applyPipPreset(ImageEditorViewModel.PipPreset.STICKER) },
                    label = { Text(stringResource(R.string.ie_pip_preset_sticker)) })
            }

            PanelLabel(stringResource(R.string.ie_pip_mask))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    PipMask.RECT to R.string.ie_pip_mask_rect,
                    PipMask.ROUNDED to R.string.ie_pip_mask_rounded,
                    PipMask.CIRCLE to R.string.ie_pip_mask_circle,
                    PipMask.ELLIPSE to R.string.ie_pip_mask_ellipse,
                    PipMask.SQUIRCLE to R.string.ie_pip_mask_squircle
                ).forEach { (mask, label) ->
                    FilterChip(selected = sel.style.mask == mask,
                        onClick = { vm.updateSelectedImage { it.copy(style = it.style.copy(mask = mask)) } },
                        label = { Text(stringResource(label)) })
                }
            }
            if (sel.style.mask == PipMask.ROUNDED || sel.style.mask == PipMask.SQUIRCLE) {
                LabeledSlider(stringResource(R.string.ie_pip_corner_radius),
                    sel.style.cornerRadiusFrac, 0f..0.5f) { v, done ->
                    if (done) vm.updateSelectedImage { it.copy(style = it.style.copy(cornerRadiusFrac = v)) }
                }
            }

            PanelLabel(stringResource(R.string.ie_pip_fit))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    PipFit.COVER to R.string.ie_pip_fit_cover,
                    PipFit.CONTAIN to R.string.ie_pip_fit_contain,
                    PipFit.STRETCH to R.string.ie_pip_fit_stretch
                ).forEach { (fit, label) ->
                    FilterChip(selected = sel.fit == fit,
                        onClick = { vm.updateSelectedImage { it.copy(fit = fit) } },
                        label = { Text(stringResource(label)) })
                }
                FilterChip(selected = false,
                    onClick = {
                        vm.updateSelectedImage {
                            it.copy(docWidth = it.frameHeightDoc, docHeight = it.docWidth)
                        }
                    },
                    label = { Text(stringResource(R.string.ie_pip_fit_swap)) })
            }

            LabeledSlider(stringResource(R.string.ie_pip_border_width),
                sel.style.borderWidthFrac, 0f..0.1f) { v, done ->
                if (done) vm.updateSelectedImage { it.copy(style = it.style.copy(borderWidthFrac = v)) }
            }
            FilterChip(selected = sel.style.shadow,
                onClick = { vm.updateSelectedImage { it.copy(style = it.style.copy(shadow = !it.style.shadow)) } },
                label = { Text(stringResource(R.string.ie_pip_shadow)) })
            LabeledSlider(stringResource(R.string.ie_pip_frame_width),
                sel.style.frameWidthFrac, 0f..0.25f) { v, done ->
                if (done) vm.updateSelectedImage { it.copy(style = it.style.copy(frameWidthFrac = v)) }
            }

            PanelLabel(stringResource(R.string.ie_pip_align))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(selected = false, onClick = { vm.alignSelectedImage(ImageEditorViewModel.PipAlign.CENTER_H) },
                    label = { Text(stringResource(R.string.ie_pip_align_center_h)) })
                FilterChip(selected = false, onClick = { vm.alignSelectedImage(ImageEditorViewModel.PipAlign.CENTER_V) },
                    label = { Text(stringResource(R.string.ie_pip_align_center_v)) })
                FilterChip(selected = false, onClick = { vm.alignSelectedImage(ImageEditorViewModel.PipAlign.FIT_WIDTH) },
                    label = { Text(stringResource(R.string.ie_pip_align_fit_width)) })
                FilterChip(selected = false, onClick = { vm.alignSelectedImage(ImageEditorViewModel.PipAlign.FILL) },
                    label = { Text(stringResource(R.string.ie_pip_align_fill)) })
            }

            LayerCommonRow(vm, state)
        } else {
            PanelLabel(stringResource(R.string.ie_image_hint))
        }
    }
}
