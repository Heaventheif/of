@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package org.openfilemanager.imageedit.ui

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.ui.PanelColumn
import org.openfilemanager.ui.components.OfmButton
import org.openfilemanager.ui.components.OfmButtonVariant
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.theme.Spacing

@Composable
internal fun RotateToolPanel(vm: ImageEditorViewModel, state: EditorUiState) {
    PanelColumn {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            OfmButton(variant = OfmButtonVariant.Secondary, onClick = { vm.rotateQuarter(-1) }) {
                OfmText(stringResource(R.string.ie_rotate_ccw))
            }
            OfmButton(variant = OfmButtonVariant.Secondary, onClick = { vm.rotateQuarter(1) }) {
                OfmText(stringResource(R.string.ie_rotate_cw))
            }
            OfmButton(variant = OfmButtonVariant.Secondary, onClick = { vm.rotateQuarter(2) }) {
                OfmText(stringResource(R.string.ie_rotate_180))
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            OfmButton(variant = OfmButtonVariant.Secondary, onClick = { vm.flipTransform(horizontal = true) }) {
                OfmIcon(Icons.Outlined.SwapHoriz, null)
                Spacer(Modifier.width(Spacing.sm))
                OfmText(stringResource(R.string.ie_flip_h))
            }
            OfmButton(variant = OfmButtonVariant.Secondary, onClick = { vm.flipTransform(horizontal = false) }) {
                OfmIcon(Icons.Outlined.SwapVert, null)
                Spacer(Modifier.width(Spacing.sm))
                OfmText(stringResource(R.string.ie_flip_v))
            }
        }
        LabeledSlider(
            stringResource(R.string.ie_free_rotation), state.transform.freeRotation, -45f..45f, suffix = "°"
        ) { v, done ->
            vm.beginSliderCommit()
            vm.setFreeRotationLive(v)
            if (done) vm.endSliderCommit()
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            OfmButton(
                variant = OfmButtonVariant.Outlined,
                onClick = { vm.setFreeRotation(state.transform.freeRotation - 1f) }
            ) { OfmText(stringResource(R.string.ie_straighten_minus1)) }
            OfmButton(
                variant = OfmButtonVariant.Outlined,
                onClick = { vm.setFreeRotation(state.transform.freeRotation + 1f) }
            ) { OfmText(stringResource(R.string.ie_straighten_plus1)) }
        }
        OfmButton(variant = OfmButtonVariant.Secondary, onClick = { vm.resetTransform() }) {
            OfmText(stringResource(R.string.ie_reset))
        }
    }
}
