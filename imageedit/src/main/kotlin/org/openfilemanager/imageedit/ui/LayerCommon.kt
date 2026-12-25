package org.openfilemanager.imageedit.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FlipToBack
import androidx.compose.material.icons.outlined.FlipToFront
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.ui.LabeledSlider
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

@Composable
internal fun LayerCommonRow(vm: ImageEditorViewModel, state: EditorUiState) {
    val sel = state.selected ?: return
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        LabeledSlider(
            stringResource(R.string.ie_opacity),
            sel.opacity * 100f,
            5f..100f
        ) { v, done ->
            vm.beginSliderCommit()
            vm.setSelectedOpacity(v / 100f)
            if (done) vm.endSliderCommit()
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            OfmIconButton(onClick = { vm.reorderSelected(front = true) }) {
                OfmIcon(Icons.Outlined.FlipToFront, stringResource(R.string.ie_to_front))
            }
            OfmIconButton(onClick = { vm.reorderSelected(front = false) }) {
                OfmIcon(Icons.Outlined.FlipToBack, stringResource(R.string.ie_to_back))
            }
            Spacer(Modifier.width(Spacing.sm))
            OfmIconButton(onClick = { vm.deleteSelectedLayer() }) {
                OfmIcon(Icons.Outlined.Delete, stringResource(R.string.ie_delete), tint = OfmTheme.colors.danger)
            }
        }
    }
}
