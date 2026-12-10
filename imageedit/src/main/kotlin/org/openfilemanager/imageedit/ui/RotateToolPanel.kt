package org.openfilemanager.imageedit.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.ui.LabeledSlider
import org.openfilemanager.imageedit.ui.PanelColumn

@Composable
internal fun RotateToolPanel(vm: ImageEditorViewModel, state: EditorUiState) {
    PanelColumn {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { vm.rotateQuarter(-1) }) { Text(stringResource(R.string.ie_rotate_ccw)) }
            FilledTonalButton(onClick = { vm.rotateQuarter(1) }) { Text(stringResource(R.string.ie_rotate_cw)) }
            FilledTonalButton(onClick = { vm.rotateQuarter(2) }) { Text(stringResource(R.string.ie_rotate_180)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { vm.flipTransform(horizontal = true) }) {
                Icon(Icons.Outlined.SwapHoriz, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.ie_flip_h))
            }
            FilledTonalButton(onClick = { vm.flipTransform(horizontal = false) }) {
                Icon(Icons.Outlined.SwapVert, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.ie_flip_v))
            }
        }
        LabeledSlider(stringResource(R.string.ie_free_rotation), state.transform.freeRotation, -45f..45f) { v, done ->
            vm.beginSliderCommit()
            vm.setFreeRotationLive(v)
            if (done) vm.endSliderCommit()
        }
        FilledTonalButton(onClick = { vm.resetTransform() }) { Text(stringResource(R.string.ie_reset)) }
    }
}
