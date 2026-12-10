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
}
