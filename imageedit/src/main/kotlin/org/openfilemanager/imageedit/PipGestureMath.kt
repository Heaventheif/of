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

}
