@file:Suppress("MagicNumber")

package org.openfilemanager.imageedit.ui

import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import kotlin.math.abs
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.openfilemanager.imageedit.R
import org.openfilemanager.ui.theme.OfmContentColors
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

private val PALETTE_TOP = longArrayOf(
    0xFFFFFFFF, 0xFFBDBDBD, 0xFF616161, 0xFF000000, 0xFFE53935, 0xFFD81B60,
    0xFF8E24AA, 0xFF5E35B1, 0xFF3949AB, 0xFF1E88E5, 0xFF039BE5
)
private val PALETTE_BOTTOM = longArrayOf(
    0xFF00ACC1, 0xFF00897B, 0xFF43A047, 0xFF00E476, 0xFFC0CA33, 0xFFFDD835,
    0xFFFFB300, 0xFFFB8C00, 0xFFF4511E, 0xFF6D4C41, 0xFFFFCCBC, 0xFFF8BBD0
)

private const val LOW_CONTRAST_LUMINANCE = 0.12f

private val HUE_COLORS = List(7) { Color(android.graphics.Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f))) }

private fun hsvArgb(h: Float, s: Float, v: Float): Long =
    android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)).toLong() and 0xFFFFFFFFL

@Composable
fun EditorColorRow(selected: Long, onPick: (Long) -> Unit) {
    var custom by rememberSaveable { mutableStateOf(false) }
    val inPalette = PALETTE_TOP.contains(selected) || PALETTE_BOTTOM.contains(selected)

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Column(Modifier.horizontalScroll(rememberScrollState())) {
            Row {
                CustomSwatch(if (inPalette) null else Color(selected.toInt()), custom) { custom = !custom }
                val names = stringArrayResource(R.array.ie_color_names_top)
                PALETTE_TOP.forEachIndexed { i, c ->
                    ColorSwatch(Color(c.toInt()), names[i], c == selected) { onPick(c) }
                }
            }
            Row {
                val names = stringArrayResource(R.array.ie_color_names_bottom)
                PALETTE_BOTTOM.forEachIndexed { i, c ->
                    ColorSwatch(Color(c.toInt()), names[i], c == selected) { onPick(c) }
                }
            }
        }
        if (custom) CustomColorSliders(selected, onPick)
    }
}

/** Starts from the current colour and applies on release (one undo step per drag). */
@Suppress("FunctionNaming")
@Composable
private fun CustomColorSliders(selected: Long, onPick: (Long) -> Unit) {
    // Keyed on `selected`: picking a different palette colour must restart the
    // sliders from that colour, not keep the previous custom drag position.
    val start = remember(selected) {
        FloatArray(3).also { android.graphics.Color.colorToHSV(selected.toInt(), it) }
    }
    var hue by rememberSaveable(selected) { mutableFloatStateOf(start[0]) }
    var sat by rememberSaveable(selected) { mutableFloatStateOf(start[1] * 100f) }
    var bri by rememberSaveable(selected) { mutableFloatStateOf(start[2] * 100f) }
    fun current() = hsvArgb(hue, sat / 100f, bri / 100f)

    LabeledSlider(
        stringResource(R.string.ie_color_hue), hue, 0f..360f,
        trackBrush = Brush.horizontalGradient(HUE_COLORS)
    ) { v, done -> hue = v; if (done) onPick(current()) }
    LabeledSlider(
        stringResource(R.string.ie_color_saturation), sat, 0f..100f,
        trackBrush = Brush.horizontalGradient(
            listOf(Color(hsvArgb(hue, 0f, bri / 100f).toInt()), Color(hsvArgb(hue, 1f, bri / 100f).toInt()))
        )
    ) { v, done -> sat = v; if (done) onPick(current()) }
    LabeledSlider(
        stringResource(R.string.ie_color_brightness), bri, 0f..100f,
        trackBrush = Brush.horizontalGradient(
            listOf(OfmContentColors.MediaBackground, Color(hsvArgb(hue, sat / 100f, 1f).toInt()))
        )
    ) { v, done -> bri = v; if (done) onPick(current()) }
}

/** Rainbow ring that opens the custom mixer; its centre shows an off-palette colour. */
@Suppress("FunctionNaming")
@Composable
private fun CustomSwatch(current: Color?, open: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.ie_custom_color)
    Box(
        Modifier.semantics { contentDescription = label }.size(48.dp)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(30.dp).background(Brush.sweepGradient(HUE_COLORS), CircleShape))
        Box(Modifier.size(18.dp).background(current ?: OfmTheme.colors.surface, CircleShape))
        if (open) Box(
            Modifier.size(36.dp).border(BorderStroke(2.dp, OfmTheme.colors.accent), CircleShape)
        )
    }
}

@Suppress("FunctionNaming")
@Composable
private fun ColorSwatch(color: Color, name: String, isSelected: Boolean, onClick: () -> Unit) {
    // A swatch close to the panel colour needs a visible edge of its own.
    val blendsIn = abs(color.luminance() - OfmTheme.colors.surface.luminance()) < LOW_CONTRAST_LUMINANCE
    val edge = if (blendsIn) OfmTheme.colors.borderInteractive else OfmTheme.colors.borderDecorative
    Box(
        Modifier.size(48.dp)
            .semantics {
                contentDescription = name
                selected = isSelected
            }
            .clickable(role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (isSelected) Box(
            Modifier.size(36.dp).border(BorderStroke(2.dp, OfmTheme.colors.accent), CircleShape)
        )
        Box(
            Modifier
                .size(28.dp)
                .background(color, CircleShape)
                .border(BorderStroke(1.dp, edge), CircleShape)
        )
    }
}
