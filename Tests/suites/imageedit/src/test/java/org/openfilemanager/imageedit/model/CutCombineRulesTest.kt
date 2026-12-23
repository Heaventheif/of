package org.openfilemanager.imageedit.model

import kotlin.test.Test
import kotlin.test.assertEquals

class CutCombineRulesTest {

    private val pts = listOf(0f to 0f, 9f to 0f, 9f to 9f)

    @Test
    fun `erase tool removes even when the combine chip says add`() {
        assertEquals(CutCombine.SUBTRACT, storedCombine(CutCombine.ADD, removes = true, prior = emptyList()))
    }

    @Test
    fun `first keep removes the background`() {
        assertEquals(CutCombine.SUBTRACT, storedCombine(CutCombine.ADD, removes = false, prior = emptyList()))
    }

    @Test
    fun `later keep adds to the kept area`() {
        val prior = listOf<CutOp>(CutOp.Keep(pts))
        assertEquals(CutCombine.ADD, storedCombine(CutCombine.ADD, removes = false, prior = prior))
    }

    @Test
    fun `strokes alone do not count as an earlier selection`() {
        val prior = listOf<CutOp>(CutOp.EraseStroke(pts, 4f))
        assertEquals(CutCombine.SUBTRACT, storedCombine(CutCombine.ADD, removes = false, prior = prior))
    }

    @Test
    fun `replace drops earlier masks and keeps brush work`() {
        val stroke = CutOp.EraseStroke(pts, 4f)
        val replace = CutOp.Erase(pts, combine = CutCombine.REPLACE)
        val ops = listOf(CutOp.Keep(pts), stroke, CutOp.Wand(1f, 1f, 30), replace, CutOp.Invert)
        assertEquals(listOf(stroke, replace, CutOp.Invert), effectiveCutOps(ops))
    }

    @Test
    fun `auto mask tools always erase regardless of the combine chip`() {
        assertEquals(CutCombine.SUBTRACT, AUTO_MASK_COMBINE,
            "wand and auto background must not default to ADD")
    }

    @Test
    fun `replace with a stroke op drops only earlier masks`() {
        val stroke = CutOp.EraseStroke(pts, 4f)
        val invert = CutOp.Invert
        val pixelate = CutOp.Pixelate(listOf(1f to 1f), 10f)
        val prior = listOf(CutOp.Keep(pts), stroke, CutOp.Wand(1f, 1f, 30), invert, pixelate)
        val replace = CutOp.AutoBg(30, combine = CutCombine.REPLACE)
        assertEquals(
            listOf(stroke, invert, pixelate, replace),
            replaceCutOps(prior, replace, replace = true),
            "REPLACE must preserve brush strokes, Invert and Pixelate"
        )
    }

    @Test
    fun `non replace appends and keeps every earlier mask`() {
        val prior = listOf(CutOp.Keep(pts), CutOp.Wand(1f, 1f, 30))
        val next = CutOp.AutoBg(30, combine = CutCombine.ADD)
        assertEquals(prior + next, replaceCutOps(prior, next, replace = false))
    }
}
