package org.openfilemanager.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity

@Stable
class SnackbarAvoidance {
    private val tops = mutableStateMapOf<Any, Float>()

    internal fun report(key: Any, topInWindow: Float) { tops[key] = topInWindow }
    internal fun remove(key: Any) { tops.remove(key) }
    internal fun clearance(overlayBottom: Float): Float = SnackbarPlacement.barClearance(tops.values, overlayBottom)
}

val LocalSnackbarAvoidance = staticCompositionLocalOf { SnackbarAvoidance() }

@Composable
fun Modifier.avoidBySnackbar(): Modifier {
    val avoidance = LocalSnackbarAvoidance.current
    val key = remember { Any() }
    DisposableEffect(avoidance, key) { onDispose { avoidance.remove(key) } }
    return this.onGloballyPositioned { avoidance.report(key, it.positionInWindow().y) }
}

@Composable
fun SnackbarOverlay(state: SnackbarHostState, avoidance: SnackbarAvoidance, modifier: Modifier = Modifier) {
    var overlayBottom by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val bottomPx = SnackbarPlacement.bottomPx(
        barClearance = avoidance.clearance(overlayBottom),
        navigationBar = WindowInsets.navigationBars.getBottom(density),
        ime = WindowInsets.ime.getBottom(density)
    )
    Box(
        modifier.fillMaxSize().onGloballyPositioned { overlayBottom = it.positionInWindow().y + it.size.height },
        contentAlignment = Alignment.BottomCenter
    ) {
        Box(Modifier.padding(bottom = with(density) { bottomPx.toDp() })) { OfmSnackbarHost(state) }
    }
}
