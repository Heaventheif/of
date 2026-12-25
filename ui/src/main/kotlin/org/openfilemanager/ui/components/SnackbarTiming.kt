package org.openfilemanager.ui.components

import androidx.compose.ui.platform.AccessibilityManager

private const val ACTION_MILLIS = 4_500L
private const val ERROR_MILLIS = 2_800L
private const val INFO_MILLIS = 1_800L
private const val DEFAULT_MILLIS = 1_600L

internal fun displayMillis(kind: SnackKind, hasAction: Boolean): Long = when {
    hasAction -> ACTION_MILLIS
    kind == SnackKind.ERROR -> ERROR_MILLIS
    kind == SnackKind.INFO -> INFO_MILLIS
    else -> DEFAULT_MILLIS
}

internal fun effectiveMillis(kind: SnackKind, hasAction: Boolean, recommended: Long?): Long {
    val base = displayMillis(kind, hasAction)
    return if (recommended != null && recommended > base) recommended else base
}

internal fun recommendedTimeoutFor(manager: AccessibilityManager?, base: Long, hasAction: Boolean): Long? =
    manager?.calculateRecommendedTimeoutMillis(
        originalTimeoutMillis = base,
        containsIcons = false,
        containsText = true,
        containsControls = hasAction
    )?.coerceAtLeast(base)
