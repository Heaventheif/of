package org.openfilemanager.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import kotlinx.coroutines.isActive

@Composable
fun FocusOnReady(focusRequester: FocusRequester) {
    LaunchedEffect(focusRequester) {
        var attempts = 0
        while (isActive && attempts < FOCUS_RETRY_FRAMES) {
            attempts++
            try {
                focusRequester.requestFocus()
                return@LaunchedEffect
            } catch (_: IllegalStateException) {
                withFrameNanos { }
            }
        }
    }
}

/** Frames to wait for the target node to enter the composition. */
private const val FOCUS_RETRY_FRAMES = 60
