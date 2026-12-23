package org.openfilemanager.imageedit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ImageEditHistoryTest {

    @Test
    fun `undo and redo walk the recorded states`() {
        // record() stores the state *before* a mutation, like the ViewModel does.
        val history = ImageEditHistory(baseline = "s0")
        history.record("s0")
        history.record("s1")
        assertTrue(history.canUndo)
        assertEquals("s1", history.undo("s2"))
        assertEquals("s0", history.undo("s1"))
        assertFalse(history.canUndo, "no recorded past left")
        assertTrue(history.canRedo)
        assertEquals("s1", history.redo("s0"))
    }

    @Test
    fun `recording after undo drops the redo branch`() {
        val dropped = mutableListOf<String>()
        val history = ImageEditHistory(baseline = "s0", onDropped = { dropped += it })
        history.record("s0")
        history.record("s1")
        history.undo("s2")
        history.record("other")
        assertFalse(history.canRedo)
        assertEquals(listOf("s2"), dropped)
    }

    @Test
    fun `capacity evicts oldest and reports them`() {
        val dropped = mutableListOf<Int>()
        val history = ImageEditHistory(baseline = 0, capacity = 2, onDropped = { dropped += it })
        history.record(1)
        history.record(2)
        history.record(3)
        assertEquals(listOf(1), dropped)
    }

    @Test
    fun `a memory budget evicts oldest snapshots beyond the cost cap`() {
        // Regression: with only the entry cap, 60 bitmap-allocating undo
        // steps could pin hundreds of MB of overlay bitmaps. The byte
        // budget now evicts oldest-first once retained cost exceeds it.
        val dropped = mutableListOf<Int>()
        val history = ImageEditHistory(
            baseline = 0, capacity = 10, onDropped = { dropped += it },
            retainedCostOf = { states -> states.size * 10L },
            maxCostBytes = 25L
        )
        history.record(1) // retained 10
        history.record(2) // retained 20
        history.record(3) // retained 30 -> evicts the oldest
        assertEquals(listOf(1), dropped)
        // undo returns the newest recorded state (the one before the live one)
        assertEquals(3, history.undo(4))
        assertTrue(history.canUndo, "the budget keeps the remaining undo steps")
    }

    @Test
    fun `a memory budget never wipes out the last undo step`() {
        val history = ImageEditHistory(
            baseline = 0, capacity = 10,
            retainedCostOf = { states -> states.size * 100L },
            maxCostBytes = 50L
        )
        history.record(1) // cost 100 already exceeds 50, but one step must survive
        assertTrue(history.canUndo)
        assertEquals(1, history.undo(2))
    }

    @Test
    fun `the default budget bounds overlay-scale retention`() {
        // Default budget is 192 MB; overlay bitmaps are ≤ ~16.7 MB
        // (2048px ARGB_8888), so more than a dozen heavy undo steps can
        // never accumulate (count cap is 60).
        assertTrue(ImageEditHistory.DEFAULT_MAX_COST_BYTES >= 12L * (2048L * 2048L * 4))
        assertTrue(ImageEditHistory.DEFAULT_MAX_COST_BYTES < 60L * (2048L * 2048L * 4))
    }

    @Test
    fun `gesture records once until it ends`() {
        val history = ImageEditHistory(baseline = "s0")
        history.beginGesture("s0")
        history.recordForMutation("intermediate", record = true)
        history.endGesture()
        history.recordForMutation("s2", record = true)
        assertEquals("s2", history.undo("s3"))
        assertEquals("s0", history.undo("s2"))
    }

    @Test
    fun `text edits coalesce inside the window`() {
        var now = 1000L
        val history = ImageEditHistory(baseline = "s0", nowMs = { now })
        assertTrue(history.shouldRecordTextEdit(record = true))
        now += 100
        assertFalse(history.shouldRecordTextEdit(record = true))
        now += 1000
        assertTrue(history.shouldRecordTextEdit(record = true))
        assertFalse(history.shouldRecordTextEdit(record = false))
    }

    @Test
    fun `dirty follows the session baseline`() {
        val history = ImageEditHistory(baseline = "s0")
        assertFalse(history.isDirty("s0"))
        assertTrue(history.isDirty("s1"))
        history.resetSessionBaseline("s1")
        assertFalse(history.isDirty("s1"))
    }
}
