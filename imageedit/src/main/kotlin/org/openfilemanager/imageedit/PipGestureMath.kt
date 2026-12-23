package org.openfilemanager.imageedit

import kotlin.math.atan2

object PipGestureMath {

    fun normalizeAngleDelta(degrees: Float): Float {
        var d = degrees % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    fun fingerVectorAngle(vectorX: Float, vectorY: Float): Float =
        Math.toDegrees(atan2(vectorY, vectorX).toDouble()).toFloat()

    fun rotationFromGesture(startRotation: Float, startAngleDeg: Float, currentAngleDeg: Float): Float =
        startRotation + normalizeAngleDelta(currentAngleDeg - startAngleDeg)

    /**
     * New layer center coordinate for a two-finger (PiP) pinch: the layer is
     * translated by the same delta the pinch centroid moved since the gesture
     * started, so the layer follows the fingers instead of snapping its center
     * to the current centroid. Works per axis.
     */
    fun pipPinchDelta(startCentroid: Float, centroid: Float, startLayerCenter: Float): Float =
        startLayerCenter + (centroid - startCentroid)
}
