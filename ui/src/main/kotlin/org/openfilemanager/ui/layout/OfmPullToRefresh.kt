package org.openfilemanager.ui.layout

import androidx.compose.animation.core.animate
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.exp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.openfilemanager.ui.components.OfmSurface
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import org.openfilemanager.ui.components.OfmCircularProgress

private const val REVEAL_FRACTION = 0.25f
private const val INDICATOR_REST_FRACTION = 0.5f
private const val INDICATOR_MAX_FRACTION = 0.6f
private const val MIN_SCALE = 0.6f

/**
 * Lightweight pull-to-refresh built on nested scroll. The indicator lives in a
 * top overlay and activates after a short pull past the top of the content.
 */
@Composable
fun OfmPullToRefresh(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val thresholdPx = with(LocalDensity.current) { 72.dp.toPx() }
    var pull by remember { mutableFloatStateOf(0f) }
    var settle by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val refreshing by rememberUpdatedState(isRefreshing)
    val refresh by rememberUpdatedState(onRefresh)
    val connection = remember(thresholdPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // Retract the indicator BEFORE the content consumes the upward
                // drag (M14): handling the retract only in onPostScroll left
                // the indicator stuck whenever the list still had room to
                // scroll up.
                if (source == NestedScrollSource.UserInput && available.y < 0f && pull > 0f) {
                    settle?.cancel()
                    val used = minOf(pull, -available.y)
                    pull -= used
                    return Offset(0f, -used)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f && !refreshing) {
                    settle?.cancel()
                    pull = (pull + available.y).coerceAtMost(thresholdPx * 2f)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                val shouldRefresh = pull >= thresholdPx && !refreshing
                // Always reset, so a short pull never leaves the indicator stuck.
                if (shouldRefresh) {
                    pull = 0f
                    refresh()
                } else if (pull > 0f) {
                    settle?.cancel()
                    settle = scope.launch { animate(pull, 0f) { value, _ -> pull = value } }
                }
                return Velocity.Zero
            }
        }
    }
    Box(modifier.clipToBounds().nestedScroll(connection)) {
        content()
        if (isRefreshing || pull > thresholdPx * REVEAL_FRACTION) {
            PullIndicator(
                offsetPx = if (isRefreshing) {
                    thresholdPx * INDICATOR_REST_FRACTION
                } else {
                    damped(pull, thresholdPx * INDICATOR_MAX_FRACTION)
                },
                progress = if (isRefreshing) 1f else (pull / thresholdPx).coerceIn(0f, 1f),
                modifier = Modifier.align(Alignment.TopCenter)
            )
        }
    }
}

/** Resistance curve: follows the finger at first and approaches [limit] without passing it. */
private fun damped(pull: Float, limit: Float): Float = limit * (1f - exp(-pull * INDICATOR_REST_FRACTION / limit))

@Composable
private fun PullIndicator(offsetPx: Float, progress: Float, modifier: Modifier) {
    Box(
        modifier
            .offset { IntOffset(0, offsetPx.roundToInt()) }
            .fillMaxWidth()
            .padding(top = Spacing.md),
        contentAlignment = Alignment.Center
    ) {
        OfmSurface(
            modifier = Modifier.size(36.dp).graphicsLayer {
                alpha = progress
                scaleX = MIN_SCALE + (1f - MIN_SCALE) * progress
                scaleY = scaleX
            },
            shape = CircleShape,
            color = OfmTheme.colors.surfaceRaised,
            borderColor = OfmTheme.colors.borderDecorative
        ) {
            OfmCircularProgress(Modifier.align(Alignment.Center), size = 22.dp)
        }
    }
}
