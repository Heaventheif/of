package org.openfilemanager.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.openfilemanager.ui.theme.OfmTheme

private const val INDETERMINATE_PERIOD_MILLIS = 1100
private const val SPIN_PERIOD_MILLIS = 900
private const val INDETERMINATE_SEGMENT_FRACTION = 0.32f

/** Determinate (progress 0..1) or indeterminate (progress == null) sharp editorial bar. */
@Composable
fun OfmLinearProgress(
    progress: Float?,
    modifier: Modifier = Modifier,
    color: Color = OfmTheme.colors.accent,
    trackColor: Color = OfmTheme.colors.surfaceHighest,
    height: Dp = 6.dp,
    radius: Dp = 2.dp
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val phase: Float = if (progress == null) {
        val transition = rememberInfiniteTransition(label = "linearProgress")
        val x by transition.animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(
                tween(INDETERMINATE_PERIOD_MILLIS, easing = LinearEasing),
                RepeatMode.Restart
            ),
            label = "linearProgressPhase"
        )
        x
    } else {
        progress.coerceIn(0f, 1f)
    }
    Canvas(
        modifier.fillMaxWidth().height(height).semantics {
            progressBarRangeInfo = if (progress != null) {
                ProgressBarRangeInfo(phase, 0f..1f)
            } else {
                ProgressBarRangeInfo.Indeterminate
            }
        }
    ) {
        val r = CornerRadius(radius.toPx(), radius.toPx())
        val w = size.width
        val h = size.height
        drawRoundRect(trackColor, Offset.Zero, Size(w, h), cornerRadius = r)
        if (progress != null) {
            val fill = w * phase
            if (fill > 0f) {
                val start = if (rtl) w - fill else 0f
                drawRoundRect(color, Offset(start, 0f), Size(fill, h), cornerRadius = r)
            }
        } else {
            val segment = w * INDETERMINATE_SEGMENT_FRACTION
            val x = (w + segment) * phase - segment
            val left = x.coerceAtLeast(0f)
            val right = (x + segment).coerceAtMost(w)
            if (right > left) {
                val start = if (rtl) w - right else left
                drawRoundRect(color, Offset(start, 0f), Size(right - left, h), cornerRadius = r)
            }
        }
    }
}

@Composable
fun OfmCircularProgress(
    modifier: Modifier = Modifier,
    color: Color = OfmTheme.colors.accent,
    size: Dp = 24.dp,
    strokeWidth: Dp = 2.5.dp
) {
    val transition = rememberInfiniteTransition(label = "circularProgress")
    val angle by transition.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(SPIN_PERIOD_MILLIS, easing = LinearEasing), RepeatMode.Restart),
        label = "circularProgressAngle"
    )
    val sweep by transition.animateFloat(
        initialValue = 60f, targetValue = 300f,
        animationSpec = infiniteRepeatable(tween(SPIN_PERIOD_MILLIS, easing = LinearEasing), RepeatMode.Reverse),
        label = "circularProgressSweep"
    )
    Canvas(modifier.size(size).semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }) {
        val stroke = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round)
        val inset = strokeWidth.toPx() / 2f
        drawArc(
            color = color,
            startAngle = angle,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = Size(this.size.width - inset * 2f, this.size.height - inset * 2f),
            style = stroke
        )
    }
}
