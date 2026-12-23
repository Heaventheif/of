package org.openfilemanager.imageedit

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Pure PiP gesture geometry: shortest signed rotation between angles, and
 * finger vector angle measured in screen degrees.
 */
class PipGestureMathTest {

    private fun assertAlmost(expected: Float, actual: Float, eps: Float = 1e-4f) {
        assertTrue(abs(expected - actual) <= eps, "expected $expected±$eps but was $actual")
    }

    @Test
    fun `angle deltas fold into the -180 to 180 range`() {
        assertAlmost(0f, PipGestureMath.normalizeAngleDelta(0f))
        assertAlmost(90f, PipGestureMath.normalizeAngleDelta(90f))
        assertAlmost(-170f, PipGestureMath.normalizeAngleDelta(190f))
        assertAlmost(170f, PipGestureMath.normalizeAngleDelta(-190f))
        assertAlmost(0f, PipGestureMath.normalizeAngleDelta(720f))
        assertAlmost(-90f, PipGestureMath.normalizeAngleDelta(270f))
    }

    @Test
    fun `finger vector angle follows atan2 in degrees`() {
        assertAlmost(0f, PipGestureMath.fingerVectorAngle(1f, 0f))
        assertAlmost(90f, PipGestureMath.fingerVectorAngle(0f, 1f))
        assertAlmost(180f, PipGestureMath.fingerVectorAngle(-1f, 0f))
        assertAlmost(-90f, PipGestureMath.fingerVectorAngle(0f, -1f))
        assertAlmost(45f, PipGestureMath.fingerVectorAngle(1f, 1f))
    }

    @Test
    fun `rotation from gesture is start rotation plus shortest delta`() {
        // 20 - 350 = -330 -> +30 (shortest signed path)
        assertAlmost(30f, PipGestureMath.rotationFromGesture(0f, 350f, 20f))
        // 350 - 10 = 340 -> -20; crossing the wrap boundary must not jump a full turn
        assertAlmost(-20f, PipGestureMath.rotationFromGesture(0f, 10f, 350f))
        // 720 - 0 = 720 -> 0
        assertAlmost(-30f, PipGestureMath.rotationFromGesture(-30f, 0f, 720f))
    }

    @Test
    fun `pip pinch translates layer center by centroid delta`() {
        // Centroid unchanged -> layer stays exactly where the gesture started
        // (no snap to the centroid position).
        assertAlmost(50f, PipGestureMath.pipPinchDelta(startCentroid = 100f, centroid = 100f, startLayerCenter = 50f))
        assertAlmost(40f, PipGestureMath.pipPinchDelta(startCentroid = 100f, centroid = 100f, startLayerCenter = 40f))
        // Centroid moved +30 -> layer center moves +30 from its start center,
        // even though the centroid (130) is far from the layer center.
        assertAlmost(80f, PipGestureMath.pipPinchDelta(startCentroid = 100f, centroid = 130f, startLayerCenter = 50f))
        // Centroid moved -25
        assertAlmost(25f, PipGestureMath.pipPinchDelta(startCentroid = 100f, centroid = 75f, startLayerCenter = 50f))
        // Works symmetrically for the Y axis and negative coordinates.
        assertAlmost(-70f, PipGestureMath.pipPinchDelta(startCentroid = -20f, centroid = -30f, startLayerCenter = -60f))
    }
}
