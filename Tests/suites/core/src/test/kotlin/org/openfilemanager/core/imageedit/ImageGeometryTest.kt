package org.openfilemanager.core.imageedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageGeometryTest {

    private fun assertClose(expected: Float, actual: Float, tolerance: Float = 0.01f) {
        assertEquals("expected $expected but was $actual", expected, actual, tolerance)
    }

    @Test
    fun `zero rotation keeps the whole image`() {
        val r = CropMath.largestInscribedRect(400f, 300f, 0f)
        assertClose(0f, r.left)
        assertClose(0f, r.top)
        assertClose(400f, r.width)
        assertClose(300f, r.height)
    }

    @Test
    fun `quarter turn swaps the sides`() {
        val r = CropMath.largestInscribedRect(400f, 300f, 90f)
        assertClose(300f, r.width)
        assertClose(400f, r.height)
    }

    @Test
    fun `rect stays inside the rotated bounds and is centred`() {
        for (angle in listOf(5f, 10f, 17f, 30f, 45f, 60f, 75f, 89f)) {
            val rect = CropMath.largestInscribedRect(1000f, 700f, angle)
            val (bw, bh) = CropMath.rotatedBounds(1000f, 700f, angle)
            assertTrue("left >= 0 at $angle", rect.left >= -0.01f)
            assertTrue("top >= 0 at $angle", rect.top >= -0.01f)
            assertTrue("right inside at $angle", rect.right <= bw + 0.01f)
            assertTrue("bottom inside at $angle", rect.bottom <= bh + 0.01f)
            assertClose(bw / 2f, rect.left + rect.width / 2f, 0.05f)
            assertClose(bh / 2f, rect.top + rect.height / 2f, 0.05f)
        }
    }

    @Test
    fun `square rotated by 45 degrees keeps half of the side squared`() {
        // Largest axis-aligned square inside a square turned by 45 degrees
        // has half the area of the original.
        val side = 600f
        val r = CropMath.largestInscribedRect(side, side, 45f)
        assertClose(side / kotlin.math.sqrt(2f), r.width, 0.5f)
        assertClose(side / kotlin.math.sqrt(2f), r.height, 0.5f)
    }

    @Test
    fun `negative and mirrored angles give the same rect`() {
        val a = CropMath.largestInscribedRect(1200f, 800f, 20f)
        val b = CropMath.largestInscribedRect(1200f, 800f, -20f)
        val c = CropMath.largestInscribedRect(1200f, 800f, 160f)
        assertClose(a.width, b.width)
        assertClose(a.height, b.height)
        assertClose(a.width, c.width)
        assertClose(a.height, c.height)
    }

    @Test
    fun `invalid sizes return an empty rect`() {
        val r = CropMath.largestInscribedRect(0f, 500f, 30f)
        assertTrue(r.width <= 0f || r.height <= 0f)
    }

    @Test
    fun `polygon closes only on the first point after three corners`() {
        val pts = listOf(Pair(10f, 10f), Pair(90f, 10f), Pair(90f, 90f))
        assertTrue(CutShapes.closesPolygon(pts, 12f, 11f, 10f))
        assertTrue(!CutShapes.closesPolygon(pts, 60f, 60f, 10f))
        assertTrue(!CutShapes.closesPolygon(pts.take(2), 10f, 10f, 10f))
    }

    @Test
    fun `nearest point finds the index inside the radius only`() {
        val pts = listOf(Pair(0f, 0f), Pair(50f, 50f), Pair(100f, 0f))
        assertEquals(1, CutShapes.nearestPoint(pts, 52f, 48f, 10f))
        assertEquals(-1, CutShapes.nearestPoint(pts, 30f, 80f, 10f))
    }
}
