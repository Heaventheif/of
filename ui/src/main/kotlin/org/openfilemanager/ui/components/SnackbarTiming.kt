package org.openfilemanager.ui.components

import androidx.compose.ui.platform.AccessibilityManager

internal fun displayMillis(kind: SnackKind, hasAction: Boolean): Long = when {
    hasAction -> 4_500L
    kind == SnackKind.ERROR -> 2_800L
    kind == SnackKind.INFO -> 1_800L
    else -> 1_600L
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
