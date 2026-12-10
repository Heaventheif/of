package org.openfilemanager.ui.components

internal object SnackbarPlacement {

    fun barClearance(barTops: Collection<Float>, overlayBottom: Float): Float {
        val top = barTops.filter { it.isFinite() }.minOrNull() ?: return 0f
        return (overlayBottom - top).coerceAtLeast(0f)
    }

    fun bottomPx(barClearance: Float, navigationBar: Int, ime: Int): Float =
        maxOf(barClearance, navigationBar.toFloat(), ime.toFloat(), 0f)
}
