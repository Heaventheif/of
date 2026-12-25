package org.openfilemanager.ui.components

import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.runtime.mutableStateOf
import kotlin.math.abs
import org.openfilemanager.ui.theme.Dim
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import org.openfilemanager.ui.theme.OfmTheme

private const val DISABLED_ALPHA = 0.4f
private const val HALO_ALPHA = 0.24f
private const val HALO_SCALE = 2.2f
private const val HAIRLINE_ALPHA = 0.35f
private const val MAX_TICK_STEPS = 24
private val ThumbRadius = 8.dp
private val TrackHeight = 4.dp

/** Value mapping for one slider: range, step snapping and reading direction. */
private class SliderSpec(
    val range: ClosedFloatingPointRange<Float>,
    val steps: Int,
    val rtl: Boolean
) {
    private val span = (range.endInclusive - range.start).takeIf { it != 0f } ?: 1f
    private val intervals = (steps + 1).coerceAtLeast(1)

    fun fractionOf(value: Float): Float = ((value - range.start) / span).coerceIn(0f, 1f)

    /** Clamps to the range, then snaps to a step boundary. */
    fun valueOf(rawFraction: Float): Float {
        val f = rawFraction.coerceIn(0f, 1f)
        val snapped = if (steps > 0) (f * intervals).roundToInt() / intervals.toFloat() else f
        return (range.start + snapped * span).coerceIn(range.start, range.endInclusive)
    }

    fun valueAt(x: Float, widthPx: Int, thumbRadiusPx: Float): Float {
        val usable = (widthPx - thumbRadiusPx * 2f).coerceAtLeast(1f)
        val raw = ((x - thumbRadiusPx) / usable).coerceIn(0f, 1f)
        return valueOf(if (rtl) 1f - raw else raw)
    }
}

/**
 * Continuous editorial slider with a thin track and a crisp circular thumb.
 * Heavy slider math stays in one place so readers and editor panels share it.
 */
@Suppress("LongParameterList")
@Composable
fun OfmSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    enabled: Boolean = true,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    activeColor: Color = OfmTheme.colors.accent,
    trackColor: Color = OfmTheme.colors.surfaceHighest,
    thumbColor: Color = OfmTheme.colors.accent,
    trackBrush: Brush? = null
) {
    var widthPx by remember { mutableIntStateOf(0) }
    var pressed by remember { mutableStateOf(false) }
    val ring = OfmTheme.colors.surface
    val tickColor = OfmTheme.colors.textSecondary
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val thumbRadiusPx = with(LocalDensity.current) { ThumbRadius.toPx() }
    val spec = SliderSpec(valueRange, steps, rtl)
    val fraction = spec.fractionOf(value)
    val range = rememberUpdatedState(valueRange)
    val onChange = rememberUpdatedState(onValueChange)
    val onFinished = rememberUpdatedState(onValueChangeFinished)

    Canvas(
        modifier
            .fillMaxWidth()
            .height(Dim.TouchTarget)
            .onSizeChanged { widthPx = it.width }
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(value, valueRange, steps)
                if (enabled) {
                    setProgress { target ->
                        val r = range.value
                        val span = (r.endInclusive - r.start).takeIf { it != 0f } ?: 1f
                        onChange.value(spec.valueOf((target - r.start) / span))
                        onFinished.value?.invoke()
                        true
                    }
                }
            }
            .pointerInput(enabled, widthPx, rtl, steps, thumbRadiusPx, valueRange) {
                pressed = false
                if (!enabled) return@pointerInput
                detectSliderGesture(
                    valueAt = { x -> spec.valueAt(x, widthPx, thumbRadiusPx) },
                    onChange = { onChange.value(it) },
                    onPressed = { pressed = it },
                    onFinished = { onFinished.value?.invoke() }
                )
            }
    ) {
        drawOfmSlider(
            fraction = fraction,
            rtl = rtl,
            alpha = if (enabled) 1f else DISABLED_ALPHA,
            activeColor = activeColor,
            trackColor = trackColor,
            trackBrush = trackBrush
        )
        drawThumb(
            center = Offset(thumbCenterX(fraction, rtl), size.height / 2f),
            color = thumbColor.copy(alpha = if (enabled) 1f else DISABLED_ALPHA),
            ring = ring.takeIf { trackBrush != null },
            halo = pressed
        )
        if (steps in 1..MAX_TICK_STEPS && trackBrush == null) drawTicks(steps, fraction, rtl, tickColor)
    }
}

/**
 * Tap or horizontal drag. Nothing changes until the gesture is clearly ours: a
 * vertical scroll that starts on the track must not move the value.
 */
private suspend fun PointerInputScope.detectSliderGesture(
    valueAt: (Float) -> Float,
    onChange: (Float) -> Unit,
    onPressed: (Boolean) -> Unit,
    onFinished: () -> Unit
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
        if (start != null) {
            onPressed(true)
            onChange(valueAt(start.position.x))
            horizontalDrag(start.id) { change ->
                onChange(valueAt(change.position.x))
                change.consume()
            }
            onPressed(false)
            onFinished()
        } else {
            val up = currentEvent.changes.firstOrNull { it.id == down.id }
            if (up != null && !up.pressed && !up.isConsumed) {
                up.consume()
                onChange(valueAt(up.position.x))
                onFinished()
            }
        }
    }
}

@Suppress("LongParameterList")
private fun DrawScope.drawOfmSlider(
    fraction: Float,
    rtl: Boolean,
    alpha: Float,
    activeColor: Color,
    trackColor: Color,
    trackBrush: Brush?
) {
    val cy = size.height / 2f
    val trackH = TrackHeight.toPx()
    val cx = thumbCenterX(fraction, rtl)
    val top = cy - trackH / 2f
    val radius = CornerRadius(trackH / 2f, trackH / 2f)
    if (trackBrush != null) {
        // Mirror the gradient in RTL so it still runs from min to max.
        if (rtl) {
            scale(scaleX = -1f, scaleY = 1f, pivot = center) {
                drawRoundRect(trackBrush, Offset(0f, top), Size(size.width, trackH), radius, alpha = alpha)
            }
        } else {
            drawRoundRect(trackBrush, Offset(0f, top), Size(size.width, trackH), radius, alpha = alpha)
        }
    } else {
        drawRoundRect(trackColor.copy(alpha = alpha), Offset(0f, top), Size(size.width, trackH), radius)
        when {
            rtl && cx < size.width -> drawRoundRect(
                activeColor.copy(alpha = alpha), Offset(cx, top), Size(size.width - cx, trackH), radius
            )
            !rtl && cx > 0f -> drawRoundRect(
                activeColor.copy(alpha = alpha), Offset(0f, top), Size(cx, trackH), radius
            )
        }
    }
}

private fun DrawScope.thumbCenterX(fraction: Float, rtl: Boolean): Float {
    val r = ThumbRadius.toPx()
    val usable = (size.width - r * 2f).coerceAtLeast(1f)
    return r + usable * (if (rtl) 1f - fraction else fraction)
}

private fun DrawScope.drawThumb(center: Offset, color: Color, ring: Color?, halo: Boolean) {
    val r = ThumbRadius.toPx()
    if (halo) drawCircle(color.copy(alpha = HALO_ALPHA), radius = r * HALO_SCALE, center = center)
    // Over a gradient track the thumb needs its own contrast, whatever the hue below it.
    if (ring != null) {
        drawCircle(Color.Black.copy(alpha = HAIRLINE_ALPHA), radius = r + 3.dp.toPx(), center = center)
        drawCircle(ring, radius = r + 2.dp.toPx(), center = center)
    }
    drawCircle(color, radius = r, center = center)
}

/** Step marks between the two ends; the one under the thumb is skipped. */
private fun DrawScope.drawTicks(steps: Int, fraction: Float, rtl: Boolean, color: Color) {
    val intervals = steps + 1
    for (i in 1 until intervals) {
        val at = i / intervals.toFloat()
        if (abs(at - fraction) < 1f / (intervals * 2f)) continue
        drawCircle(color, radius = 1.5.dp.toPx(), center = Offset(thumbCenterX(at, rtl), size.height / 2f))
    }
}
