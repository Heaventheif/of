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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.ui.LabeledSlider

@Composable
internal fun LayerCommonRow(vm: ImageEditorViewModel, state: EditorUiState) {
    val sel = state.selected ?: return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LabeledSlider(
            stringResource(R.string.ie_opacity),
            sel.opacity * 100f,
            5f..100f
        ) { v, done ->
            vm.beginSliderCommit()
            vm.setSelectedOpacity(v / 100f)
            if (done) vm.endSliderCommit()
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = { vm.reorderSelected(front = true) }) {
                Icon(Icons.Outlined.FlipToFront, stringResource(R.string.ie_to_front))
            }
            IconButton(onClick = { vm.reorderSelected(front = false) }) {
                Icon(Icons.Outlined.FlipToBack, stringResource(R.string.ie_to_back))
            }
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = { vm.deleteSelectedLayer() }) {
                Icon(Icons.Outlined.Delete, stringResource(R.string.ie_delete), tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}
