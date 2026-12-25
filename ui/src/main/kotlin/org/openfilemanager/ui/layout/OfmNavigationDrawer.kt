package org.openfilemanager.ui.layout

import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.min
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.launch
import org.openfilemanager.ui.R
import org.openfilemanager.ui.theme.OfmMotion
import org.openfilemanager.ui.theme.OfmTheme

private const val SETTLE_THRESHOLD = 0.5f
private const val CLOSE_THRESHOLD = 0.5f
private const val DRAWER_SCREEN_FRACTION = 0.82f
private val FlingVelocity = 400.dp
private const val EDGE_OPEN_FRACTION = 0.25f

enum class OfmDrawerValue { Closed, Open }

@Stable
class OfmDrawerState(initialValue: OfmDrawerValue = OfmDrawerValue.Closed) {
    private val progress = Animatable(if (initialValue == OfmDrawerValue.Open) 1f else 0f)
    var currentValue by mutableStateOf(initialValue)
        private set

    internal val fraction: Float get() = progress.value
    val isOpen: Boolean get() = currentValue == OfmDrawerValue.Open
    val isClosed: Boolean get() = currentValue == OfmDrawerValue.Closed

    suspend fun open() {
        currentValue = OfmDrawerValue.Open
        progress.animateTo(1f, tween(OfmMotion.SheetMillis))
    }

    suspend fun close() {
        currentValue = OfmDrawerValue.Closed
        progress.animateTo(0f, tween(OfmMotion.SheetMillis))
    }

    suspend fun snapTo(target: OfmDrawerValue) {
        currentValue = target
        progress.snapTo(if (target == OfmDrawerValue.Open) 1f else 0f)
    }

    internal suspend fun dragTo(value: Float) {
        currentValue = if (value > SETTLE_THRESHOLD) OfmDrawerValue.Open else OfmDrawerValue.Closed
        progress.snapTo(value)
    }
}

@Composable
fun rememberOfmDrawerState(initialValue: OfmDrawerValue = OfmDrawerValue.Closed): OfmDrawerState =
    remember { OfmDrawerState(initialValue) }

/**
 * Modal drawer with full RTL slide direction, scrim, swipe-to-open from the
 * reading-start edge, drag-to-close, and system back handling.
 */
@Composable
fun OfmNavigationDrawer(
    drawerState: OfmDrawerState,
    gesturesEnabled: Boolean,
    drawerContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val c = OfmTheme.colors
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    // Narrow phones keep a usable strip of scrim to tap.
    val drawerWidth = min(MaxDrawerWidth, LocalConfiguration.current.screenWidthDp.dp * DRAWER_SCREEN_FRACTION)
    val widthPx = with(density) { drawerWidth.toPx() }
    val fraction = drawerState.fraction
    BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }
    val noIndication = remember { MutableInteractionSource() }

    Box(
        modifier.fillMaxSize()
            .pointerInput(gesturesEnabled, rtl, drawerState.isClosed) {
                if (!gesturesEnabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val edgeZone = 32.dp.toPx()
                    val fromEdge = if (rtl) down.position.x >= size.width - edgeZone else down.position.x <= edgeZone
                    if (!fromEdge || drawerState.isOpen || down.isConsumed) return@awaitEachGesture
                    val slop = viewConfiguration.touchSlop
                    var dragged = 0f
                    var totalX = 0f
                    var totalY = 0f
                    var dragging = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        // A child that consumed the gesture owns it; taps and
                        // vertical scrolling near the edge must stay untouched.
                        if (!change.pressed || change.isConsumed) break
                        if (!dragging) {
                            totalX += change.positionChange().x
                            totalY += change.positionChange().y
                            if (totalX * totalX + totalY * totalY <= slop * slop) continue
                            if (abs(totalX) <= abs(totalY)) break
                            dragging = true
                        }
                        dragged += if (rtl) -change.positionChange().x else change.positionChange().x
                        change.consume()
                    }
                    if (dragging && dragged > widthPx * EDGE_OPEN_FRACTION) scope.launch { drawerState.open() }
                }
            }
    ) {
        // One call site: a second branch would rebuild the screen (and lose
        // its scroll position) every time the drawer opens or closes.
        // TalkBack must not reach the screen behind the open drawer.
        Box(if (fraction > 0f) Modifier.clearAndSetSemantics {} else Modifier) { content() }
        if (fraction > 0f) {
            val closeLabel = stringResource(R.string.ui_close_drawer)
            Box(
                Modifier.fillMaxSize().background(c.scrim.copy(alpha = c.scrim.alpha * fraction))
                    .semantics {
                        contentDescription = closeLabel
                        onClick(label = closeLabel) {
                            scope.launch { drawerState.close() }
                            true
                        }
                    }
                    .clickable(interactionSource = noIndication, indication = null) {
                        scope.launch { drawerState.close() }
                    }
            )
            // Modifier.offset mirrors with the layout direction, so the panel always
            // hides toward the reading-start edge with the same negative offset.
            val hiddenOffset = -(1f - fraction) * widthPx
            val menuLabel = stringResource(R.string.ui_navigation_menu)
            Box(
                Modifier.align(Alignment.CenterStart)
                    .width(drawerWidth).fillMaxHeight()
                    .offset { IntOffset(hiddenOffset.toInt(), 0) }
                    .semantics { paneTitle = menuLabel }
                    .background(c.surface)
                    .drawBehind {
                        val stroke = 1.dp.toPx()
                        val x = if (rtl) stroke / 2f else size.width - stroke / 2f
                        drawLine(c.borderDecorative, Offset(x, 0f), Offset(x, size.height), stroke)
                    }
                    .pointerInput(rtl, widthPx) {
                        val tracker = VelocityTracker()
                        // Accumulated finger travel: local positions move with the panel.
                        var travel = 0f
                        val settle = { velocity: Float ->
                            // Positive velocity points toward the hidden side.
                            val flungShut = velocity > FlingVelocity.toPx()
                            scope.launch {
                                if (flungShut || drawerState.fraction < CLOSE_THRESHOLD) drawerState.close()
                                else drawerState.open()
                            }
                        }
                        detectHorizontalDragGestures(
                            onDragStart = {
                                travel = 0f
                                tracker.resetTracking()
                            },
                            onDragEnd = {
                                val x = tracker.calculateVelocity().x
                                settle(if (rtl) x else -x)
                            },
                            onDragCancel = { settle(0f) }
                        ) { change, dx ->
                            travel += dx
                            tracker.addPosition(change.uptimeMillis, Offset(travel, 0f))
                            change.consume()
                            val delta = (if (rtl) -dx else dx) / widthPx
                            scope.launch {
                                drawerState.snapToProgress((drawerState.fraction + delta).coerceIn(0f, 1f))
                            }
                        }
                    }
            ) {
                drawerContent()
            }
        }
    }
}

internal suspend fun OfmDrawerState.snapToProgress(value: Float) {
    dragTo(value)
}

private val MaxDrawerWidth = 300.dp
