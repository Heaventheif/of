package org.openfilemanager.imageedit.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.automirrored.outlined.RotateLeft
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.CropAspect
import org.openfilemanager.imageedit.model.EditorTool
import org.openfilemanager.imageedit.ui.LabeledSlider
import org.openfilemanager.imageedit.ui.PanelColumn
import org.openfilemanager.imageedit.ui.PanelLabel
import org.openfilemanager.core.imageedit.FloatRect
import org.openfilemanager.ui.R as UiR

@Composable
internal fun CropToolPanel(
    vm: ImageEditorViewModel,
    state: EditorUiState,
    cropRect: FloatRect?,
    onCropRectChange: (FloatRect?) -> Unit
) {
    val (pw, ph) = state.transform.preCropSize(state.docW, state.docH)
    val full = FloatRect.xywh(0f, 0f, pw, ph)
    val t = state.transform
    val session = state.cropSession
    var showCustomDialog by remember { mutableStateOf(false) }
    PanelColumn {
        PanelLabel(stringResource(R.string.ie_crop_ratio))
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(selected = session?.aspect is CropAspect.Free || session == null,
                onClick = { vm.setCropAspect(CropAspect.Free) },
                label = { Text(stringResource(R.string.ie_crop_free)) })
            FilterChip(selected = session?.aspect is CropAspect.Original,
                onClick = { vm.setCropAspect(CropAspect.Original) },
                label = { Text(stringResource(R.string.ie_crop_original)) })
            CROP_ASPECTS.forEach { (aspect, label) ->
                val selected = session?.aspect.let { a ->
                    a is CropAspect.Ratio && kotlin.math.abs(a.width / a.height - aspect) < 0.01f
                }
                FilterChip(
                    selected = selected,
                    onClick = { vm.setCropAspect(CropAspect.Ratio(aspect, 1f)) },
                    label = { Text(stringResource(label)) }
                )
            }
            FilterChip(selected = session?.aspect is CropAspect.Custom,
                onClick = { showCustomDialog = true },
                label = { Text(stringResource(R.string.ie_crop_custom)) })
            FilterChip(selected = false,
                onClick = {
                    val current = session?.frame
                    if (current != null && current.width > 0f && current.height > 0f) {
                        vm.setCropAspect(CropAspect.Ratio(current.height / current.width, 1f))
                    }
                },
                label = { Text(stringResource(R.string.ie_crop_swap)) })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = { vm.rotateQuarter(-1) }) {
                Icon(Icons.AutoMirrored.Outlined.RotateLeft, stringResource(R.string.ie_rotate_ccw))
            }
            IconButton(onClick = { vm.rotateQuarter(1) }) {
                Icon(Icons.AutoMirrored.Outlined.RotateRight, stringResource(R.string.ie_rotate_cw))
            }
            IconButton(onClick = { vm.flipTransform(horizontal = true) }) {
                Icon(Icons.Outlined.SwapHoriz, stringResource(R.string.ie_flip_h))
            }
            IconButton(onClick = { vm.flipTransform(horizontal = false) }) {
                Icon(Icons.Outlined.SwapVert, stringResource(R.string.ie_flip_v))
            }
            FilterChip(selected = session?.showGrid != false,
                onClick = { vm.setCropGridVisible(session?.showGrid == false) },
                label = { Text(stringResource(R.string.ie_crop_grid)) })
        }
        LabeledSlider(stringResource(R.string.ie_straighten), t.freeRotation, -45f..45f) { v, done ->
            if (done) vm.setFreeRotation(v) else vm.setFreeRotationLive(v)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            FilledTonalButton(onClick = { vm.setFreeRotation(t.freeRotation - 1f) }) {
                Text(stringResource(R.string.ie_straighten_minus1))
            }
            FilledTonalButton(onClick = { vm.setFreeRotation(t.freeRotation + 1f) }) {
                Text(stringResource(R.string.ie_straighten_plus1))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { vm.resetCropFrame() }) { Text(stringResource(R.string.ie_crop_reset)) }
            FilledTonalButton(onClick = {
                vm.cancelCropSession()
                vm.selectTool(org.openfilemanager.imageedit.model.EditorTool.CROP)
            }) { Text(stringResource(R.string.ie_crop_cancel)) }
            FilledTonalButton(onClick = {
                vm.applyCropSession()
            }) { Text(stringResource(R.string.ie_crop_apply)) }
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ie_crop_custom_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = w, onValueChange = { w = it.filter { c -> c.isDigit() }.take(3) },
                    label = { Text(stringResource(R.string.ie_crop_custom_width)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = h, onValueChange = { h = it.filter { c -> c.isDigit() }.take(3) },
                    label = { Text(stringResource(R.string.ie_crop_custom_height)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onApply(parse(w) ?: 1, parse(h) ?: 1) }) {
                Text(stringResource(R.string.ie_crop_custom_ok))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.ui_cancel)) } }
    )
}

private val CROP_ASPECTS = listOf(
    1f to R.string.ie_crop_1_1, (4f / 3f) to R.string.ie_crop_4_3, (3f / 4f) to R.string.ie_crop_3_4,
    (16f / 9f) to R.string.ie_crop_16_9, (9f / 16f) to R.string.ie_crop_9_16,
    (3f / 2f) to R.string.ie_crop_3_2, (2f / 3f) to R.string.ie_crop_2_3,
    (4f / 5f) to R.string.ie_crop_4_5, (5f / 4f) to R.string.ie_crop_5_4,
    (2f / 1f) to R.string.ie_crop_2_1, (1f / 2f) to R.string.ie_crop_1_2
)
