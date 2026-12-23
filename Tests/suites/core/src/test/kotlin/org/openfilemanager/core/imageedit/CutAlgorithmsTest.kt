package org.openfilemanager.core.imageedit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Behaviour of the background-removal building blocks: the feathered edge must
 * stay where the user drew it, the edge shift must move it by exactly the
 * requested pixel count, and the mask cleanup must drop specks and pinholes
 * without touching large regions.
 */
class CutAlgorithmsTest {

    private fun halfPlaneMask(w: Int, h: Int, split: Int): BooleanArray {
        val m = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until split) m[y * w + x] = true
        return m
    }

    private fun rowCount(mask: BooleanArray, w: Int, row: Int): Int =
        (0 until w).count { mask[row * w + it] }

    @Test
    fun `soften keeps the edge in place and the far sides fully opaque or clear`() {
        val w = 64
        val h = 16
        val split = 32
        val alpha = CutAlgorithms.soften(halfPlaneMask(w, h, split), w, h, 4)
        val row = h / 2
        fun a(x: Int) = alpha[row * w + x].toInt() and 0xFF

        assertEquals(255, a(0), "deep inside the removed area stays fully transparent")
        assertEquals(255, a(12), "far from the edge the mask is untouched")
        assertEquals(0, a(w - 1), "the far outside stays fully clear")
        assertEquals(0, a(52), "far from the edge the kept side is untouched")
        // The ramp is symmetric around the boundary: the boundary pixel and the
        // first outside pixel sum to 255, so the cut edge did not move inward
        // (the old asymmetric ramp eroded the kept area and left a halo).
        for (k in 1..6) {
            assertEquals(
                255, a(split - k) + a(split - 1 + k),
                "the feather ramp is symmetric at distance $k"
            )
        }
        assertTrue(a(split - 1) > a(split), "alpha must fall across the edge")
        for (x in split - 6 until split + 6) {
            assertTrue(a(x) >= a(x + 1), "alpha must fall monotonically across the edge")
        }
    }

    @Test
    fun `shiftEdge moves the boundary by the exact pixel count`() {
        val w = 64
        val h = 8
        val base = halfPlaneMask(w, h, 32)
        val grown = CutAlgorithms.shiftEdge(base, w, h, 3)
        val shrunk = CutAlgorithms.shiftEdge(base, w, h, -3)
        assertEquals(35, rowCount(grown, w, 4), "growing by 3 adds exactly 3 pixels per row")
        assertEquals(29, rowCount(shrunk, w, 4), "shrinking by 3 removes exactly 3 pixels per row")
        assertTrue(CutAlgorithms.shiftEdge(base, w, h, 0) === base, "a zero shift returns the input mask")
    }

    @Test
    fun `mask cleanup removes isolated specks and fills isolated pinholes`() {
        val w = 24
        val h = 24
        val speck = BooleanArray(w * h)
        speck[12 * w + 12] = true
        assertFalse(CutAlgorithms.cleanMask(speck, w, h).any { it }, "an isolated speck is removed")

        val pinhole = BooleanArray(w * h) { true }
        pinhole[12 * w + 12] = false
        assertTrue(CutAlgorithms.cleanMask(pinhole, w, h)[12 * w + 12], "an isolated pinhole is filled")

        val block = BooleanArray(w * h)
        for (y in 4 until 20) for (x in 4 until 20) block[y * w + x] = true
        val cleaned = CutAlgorithms.cleanMask(block, w, h)
        assertTrue(cleaned[12 * w + 12], "a large region survives the cleanup")
        assertFalse(cleaned[0], "the outside stays clear")
    }

    @Test
    fun `decontaminate pulls a half transparent pixel toward the nearest opaque colour`() {
        val w = 3
        val h = 3
        val px = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        px[4] = 0x80000000.toInt() // centre: 50% transparent black
        CutAlgorithms.decontaminate(px, w, h, radius = 2)
        val c = px[4]
        assertEquals(128, (c ushr 24) and 0xFF, "alpha is unchanged")
        val r = (c shr 16) and 0xFF
        assertTrue(r in 100..155, "black was blended halfway toward the white neighbour: $r")
        assertEquals(0xFFFFFFFF.toInt(), px[0], "opaque pixels are untouched")
    }

    @Test
    fun `auto background removes a two-tone backdrop and keeps the subject`() {
        val w = 64
        val h = 64
        val px = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val left = x < w / 2
                px[y * w + x] = when {
                    x in 24 until 40 && y in 24 until 40 -> 0xFF101010.toInt()
                    left -> 0xFFF2F2F2.toInt()
                    else -> 0xFF2040A0.toInt()
                }
            }
        }
        val mask = CutAlgorithms.autoBackground(px, w, h, tolerance = 20, edgeStop = 0)
        assertTrue(mask[0], "the top-left backdrop colour is removed")
        assertTrue(mask[w - 1], "the second backdrop colour is removed too")
        assertFalse(mask[32 * w + 32], "the subject centre is kept")
    }

    @Test
    fun `a subject touching the bottom edge is kept`() {
        val w = 64
        val h = 64
        val px = IntArray(w * h) { 0xFFF5F5F5.toInt() }
        for (y in 40 until h) for (x in 24 until 40) px[y * w + x] = 0xFF141414.toInt()
        val mask = CutAlgorithms.autoBackground(px, w, h, tolerance = 20, edgeStop = 30)
        assertFalse(mask[55 * w + 32], "the part of the subject on the bottom edge is kept")
        assertTrue(mask[2 * w + 2], "the plain backdrop is removed")
    }

    @Test
    fun `simplify keeps corners and drops collinear points`() {
        val l = listOf(
            0f to 0f, 50f to 0f, 50f to 50f, 100f to 50f, 100f to 100f
        )
        assertEquals(l, CutAlgorithms.simplify(l, 2f), "every corner survives")

        val straight = listOf(0f to 0f, 25f to 0f, 50f to 0f)
        assertEquals(2, CutAlgorithms.simplify(straight, 2f).size, "collinear midpoints are dropped")
    }

    @Test
    fun `polygonArea rejects flat paths`() {
        val flat = listOf(0f to 0f, 10f to 0f, 20f to 0f, 30f to 0f)
        assertEquals(0f, CutAlgorithms.polygonArea(flat), "a flat path encloses no area")
        val square = listOf(0f to 0f, 10f to 0f, 10f to 10f, 0f to 10f)
        assertEquals(100f, CutAlgorithms.polygonArea(square), "a 10x10 square has area 100")
    }

    @Test
    fun `global wand removes matching colours outside the connected region`() {
        val w = 8
        val h = 8
        val px = IntArray(w * h) { 0xFF303030.toInt() }
        // Two disconnected patches of the same colour plus a different subject.
        px[0] = 0xFF00FF00.toInt()
        px[w * h - 1] = 0xFF00FF00.toInt()
        px[w * h / 2] = 0xFF000000.toInt()

        val global = CutAlgorithms.floodGlobal(px, w, h, px[0], tolerance = 10)
        assertTrue(global[0], "the seed is selected")
        assertTrue(global[w * h - 1], "the far patch of the same colour is selected")
        assertFalse(global[w * h / 2], "a different colour is not selected")

        val contiguous = CutAlgorithms.flood(px, w, h, intArrayOf(0), px[0], tolerance = 10, edgeStop = 0)
        assertFalse(contiguous[w * h - 1], "contiguous mode stops at the region border")
    }
}
