package org.openfilemanager.imageedit.ui

import androidx.compose.foundation.border
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.openfilemanager.core.imageedit.Adjust
import org.openfilemanager.core.imageedit.FilterPreset
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.R
import org.openfilemanager.ui.components.OfmButton
import org.openfilemanager.ui.components.OfmButtonVariant
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

@Composable
fun AdjustToolPanel(vm: ImageEditorViewModel, state: EditorUiState) {
    val thumb by vm.thumbBase.collectAsStateWithLifecycle()
    val adj = state.adjust
    val bitmap = thumb
    PanelColumn {
        PanelLabel(stringResource(R.string.ie_adjust_hint))
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            FilterPreset.entries.forEach { preset ->
                val selected = if (preset == FilterPreset.NONE) adj.isIdentity else preset.adjust == adj
                val label = stringResource(
                    when (preset) {
                        FilterPreset.NONE -> R.string.ie_filter_none
                        FilterPreset.VIVID -> R.string.ie_filter_vivid
                        FilterPreset.WARM -> R.string.ie_filter_warm
                        FilterPreset.COOL -> R.string.ie_filter_cool
                        FilterPreset.SEPIA -> R.string.ie_filter_sepia
                        FilterPreset.MONO -> R.string.ie_filter_mono
                        FilterPreset.NOIR -> R.string.ie_filter_noir
                        FilterPreset.FADE -> R.string.ie_filter_fade
                        FilterPreset.VINTAGE -> R.string.ie_filter_vintage
                    }
                )
                Column(
                    Modifier
                        .width(64.dp)
                        .clip(OfmTheme.shapes.lg)
                        .background(
                            if (selected) OfmTheme.colors.accentContainer else Color.Transparent,
                            OfmTheme.shapes.lg
                        )
                        .border(
                            1.dp,
                            if (selected) OfmTheme.colors.accent else OfmTheme.colors.borderDecorative,
                            OfmTheme.shapes.lg
                        )
                        .semantics { this.selected = selected }
                        .clickable(role = Role.RadioButton) { vm.applyFilter(preset) }
                        .padding(Spacing.sm),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = label,
                            contentScale = ContentScale.Crop,
                            colorFilter = if (preset == FilterPreset.NONE) null
                            else ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(preset.adjust.colorMatrix())),
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(OfmTheme.shapes.lg)
                        )
                    }
                    OfmText(
                        label,
                        style = OfmTheme.typography.label,
                        color = if (selected) OfmTheme.colors.accent
                        else OfmTheme.colors.textSecondary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        AdjustSlider(vm, R.string.ie_brightness, adj.brightness, -100..100) { v, a -> a.copy(brightness = v) }
        AdjustSlider(vm, R.string.ie_contrast, adj.contrast, -100..100) { v, a -> a.copy(contrast = v) }
        AdjustSlider(vm, R.string.ie_saturation, adj.saturation, -100..100) { v, a -> a.copy(saturation = v) }
        AdjustSlider(vm, R.string.ie_warmth, adj.warmth, -100..100) { v, a -> a.copy(warmth = v) }
        AdjustSlider(vm, R.string.ie_vignette, adj.vignette, 0..100) { v, a -> a.copy(vignette = v) }

        OfmButton(variant = OfmButtonVariant.Outlined, onClick = { vm.resetAdjust() }, enabled = !adj.isIdentity) {
            OfmText(stringResource(R.string.ie_adjust_reset))
        }
    }
}

@Composable
private fun AdjustSlider(
    vm: ImageEditorViewModel, labelRes: Int, value: Int, range: IntRange,
    set: (Int, Adjust) -> Adjust
) {
    LabeledSlider(stringResource(labelRes), value.toFloat(), range.first.toFloat()..range.last.toFloat()) { v, done ->
        vm.beginSliderCommit()
        vm.updateAdjust { set(v.toInt(), it) }
        if (done) vm.endSliderCommit()
    }
}
