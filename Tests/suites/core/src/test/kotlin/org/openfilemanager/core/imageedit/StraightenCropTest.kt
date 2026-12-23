package org.openfilemanager.core.imageedit

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

class StraightenCropTest {

    /** A straightened crop must lie inside the turned image: no empty corners. */
    @Test
    fun `crop stays inside the image after quarter turns`() {
        for (turns in 0..3) for (deg in listOf(-30f, -5f, 5f, 30f)) {
            val w = if (turns % 2 == 0) 4000f else 3000f
            val h = if (turns % 2 == 0) 3000f else 4000f
            val r = CropMath.straightenCrop(4000f, 3000f, turns, deg)
            val rad = Math.toRadians(deg.toDouble())
            val c = abs(cos(rad))
            val s = abs(sin(rad))
            assertTrue(r.width * c + r.height * s <= w * 1.002, "turns=$turns deg=$deg width overflows: $r")
            assertTrue(r.width * s + r.height * c <= h * 1.002, "turns=$turns deg=$deg height overflows: $r")
        }
    }
}
