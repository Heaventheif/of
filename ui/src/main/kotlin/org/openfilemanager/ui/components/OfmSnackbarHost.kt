package org.openfilemanager.ui.components

import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import org.openfilemanager.ui.theme.Spacing
import org.openfilemanager.ui.theme.Dim
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.openfilemanager.ui.theme.OfmTheme

enum class SnackKind { SUCCESS, ERROR, INFO }

enum class OfmSnackbarResult { ActionPerformed, Dismissed }

class OfmSnackbarVisuals(
    val message: String,
    val kind: SnackKind,
    val actionLabel: String? = null
)

class OfmSnackbarData internal constructor(
    val visuals: OfmSnackbarVisuals,
    private val result: CompletableDeferred<OfmSnackbarResult>
) {
    fun dismiss() {
        result.complete(OfmSnackbarResult.Dismissed)
    }

    fun performAction() {
        result.complete(OfmSnackbarResult.ActionPerformed)
    }
}

/** Decoupled snackbar host state. No Material 3 types leak into callers. */
@Stable
class OfmSnackbarState {
    var currentSnackbarData by mutableStateOf<OfmSnackbarData?>(null)
        private set

    /** Fair lock: concurrent messages queue in FIFO order instead of replacing each other. */
    private val queue = Mutex()

    suspend fun show(
        message: String,
        kind: SnackKind,
        actionLabel: String? = null,
        recommendedTimeout: Long? = null
    ): OfmSnackbarResult = queue.withLock { display(message, kind, actionLabel, recommendedTimeout) }

    private suspend fun display(
        message: String,
        kind: SnackKind,
        actionLabel: String?,
        recommendedTimeout: Long?
    ): OfmSnackbarResult = coroutineScope {
        val display = effectiveMillis(kind, actionLabel != null, recommendedTimeout)
        val visuals = OfmSnackbarVisuals(message, kind, actionLabel)
        val deferred = CompletableDeferred<OfmSnackbarResult>()
        val data = OfmSnackbarData(visuals, deferred)
        currentSnackbarData = data
        val timer = launch {
            delay(display)
            if (currentSnackbarData === data) data.dismiss()
        }
        try {
            deferred.await()
        } finally {
            timer.cancel()
            if (currentSnackbarData === data) currentSnackbarData = null
        }
    }
}

class OfmSnacker(
    private val host: OfmSnackbarState,
    private val accessibilityManager: androidx.compose.ui.platform.AccessibilityManager?
) {
    suspend fun show(message: String, kind: SnackKind, actionLabel: String? = null): OfmSnackbarResult {
        val base = displayMillis(kind, actionLabel != null)
        val rec = recommendedTimeoutFor(accessibilityManager, base, actionLabel != null)
        return host.show(message, kind, actionLabel, recommendedTimeout = rec)
    }
}

private const val EXIT_MILLIS = 110
private const val EDGE_ALPHA = 0.45f
private const val SWIPE_FADE_DISTANCE_FACTOR = 2.5f
private const val SWIPE_MAX_FADE = 0.85f

private val SnackEnter = fadeIn(tween(160, delayMillis = 40)) +
    slideInVertically(spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)) { it / 2 } +
    scaleIn(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium), initialScale = 0.92f)

private val SnackExit = fadeOut(tween(EXIT_MILLIS, easing = FastOutLinearInEasing)) +
    slideOutVertically(tween(EXIT_MILLIS, easing = FastOutLinearInEasing)) { it / 4 } +
    scaleOut(tween(EXIT_MILLIS), targetScale = 0.96f)

@Composable
fun OfmSnackbarHost(state: OfmSnackbarState, modifier: Modifier = Modifier) {
    val data = state.currentSnackbarData
    AnimatedContent(
        targetState = data,
        modifier = modifier,
        contentAlignment = Alignment.BottomCenter,
        transitionSpec = {
            (SnackEnter togetherWith SnackExit).using(SizeTransform(clip = false) { _, _ -> snap() })
        },
        label = "snackbar"
    ) { d ->
        if (d != null) SnackbarCard(d)
    }
}

@Composable
private fun SnackbarCard(data: OfmSnackbarData) {
    val c = OfmTheme.colors
    val kind = data.visuals.kind
    val container = when (kind) {
        SnackKind.SUCCESS -> c.accentContainer
        SnackKind.ERROR -> c.dangerContainer
        SnackKind.INFO -> c.surfaceRaised
    }
    val content = when (kind) {
        SnackKind.SUCCESS -> c.onAccentContainer
        SnackKind.ERROR -> c.onDangerContainer
        SnackKind.INFO -> c.textPrimary
    }
    val icon = when (kind) {
        SnackKind.SUCCESS -> Icons.Outlined.CheckCircle
        SnackKind.ERROR -> Icons.Outlined.ErrorOutline
        SnackKind.INFO -> Icons.Outlined.Info
    }
    val edge = when (kind) {
        SnackKind.SUCCESS -> c.accent.copy(alpha = EDGE_ALPHA)
        SnackKind.ERROR -> c.danger.copy(alpha = EDGE_ALPHA)
        SnackKind.INFO -> c.borderDecorative
    }
    val scope = rememberCoroutineScope()
    val offset = remember(data) { Animatable(0f) }
    val dismissPx = with(LocalDensity.current) { 72.dp.toPx() }
    val shape = OfmTheme.shapes.lg

    Box(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.sm),
        contentAlignment = Alignment.Center
    ) {
        Row(
            Modifier
                .widthIn(max = 480.dp)
                .clip(shape)
                .background(container)
                .border(1.dp, edge, shape)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .graphicsLayer {
                    val faded = abs(offset.value) / (dismissPx * SWIPE_FADE_DISTANCE_FACTOR)
                    alpha = 1f - faded.coerceIn(0f, SWIPE_MAX_FADE)
                }
                .pointerInput(data) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            scope.launch {
                                if (abs(offset.value) > dismissPx) {
                                    data.dismiss()
                                } else offset.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                            }
                        },
                        onDragCancel = { scope.launch { offset.animateTo(0f) } }
                    ) { change, dx ->
                        change.consume()
                        scope.launch { offset.snapTo(offset.value + dx) }
                    }
                }
                .padding(
                    start = Spacing.lg,
                    end = if (data.visuals.actionLabel != null) Spacing.sm else Spacing.lg,
                    top = Spacing.sm, bottom = Spacing.sm
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            OfmIcon(icon, null, tint = content, size = Dim.BarIcon)
            OfmText(
                data.visuals.message,
                style = OfmTheme.typography.body,
                color = content,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            data.visuals.actionLabel?.let { label ->
                OfmTextButton(
                    label, { data.performAction() },
                    color = if (kind == SnackKind.INFO) c.accent else content
                )
            }
        }
    }
}
