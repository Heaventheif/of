package org.openfilemanager.ops

import org.openfilemanager.core.OpKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OpLifecycleTest {

    private val terminals = listOf(
        OpPhase.FINISHED, OpPhase.FAILED, OpPhase.CANCELLED, OpPhase.INTERRUPTED, OpPhase.REJECTED
    )

    @Test
    fun `creation allows any first phase`() {
        for (to in OpPhase.entries) {
            assertTrue(OpLifecycle.canTransition(null, to), "null -> $to")
        }
    }

    @Test
    fun `queued can go anywhere`() {
        for (to in OpPhase.entries) {
            assertTrue(OpLifecycle.canTransition(OpPhase.QUEUED, to), "QUEUED -> $to")
        }
    }

    @Test
    fun `active never goes back to queued`() {
        assertFalse(OpLifecycle.canTransition(OpPhase.ACTIVE, OpPhase.QUEUED))
        assertTrue(OpLifecycle.canTransition(OpPhase.ACTIVE, OpPhase.ACTIVE))
        for (to in terminals) {
            assertTrue(OpLifecycle.canTransition(OpPhase.ACTIVE, to), "ACTIVE -> $to")
        }
    }

    @Test
    fun `terminal allows only same-phase refresh or re-queue`() {
        for (from in terminals) {
            assertTrue(OpLifecycle.canTransition(from, from), "$from -> $from (refresh)")
            assertTrue(OpLifecycle.canTransition(from, OpPhase.QUEUED), "$from -> QUEUED (resume)")
            assertFalse(OpLifecycle.canTransition(from, OpPhase.ACTIVE), "$from -> ACTIVE")
            for (to in terminals) {
                if (to != from) assertFalse(OpLifecycle.canTransition(from, to), "$from -> $to")
            }
        }
    }

    @Test
    fun `board ignores a different terminal overwrite`() {
        val board = OpStateBoard()
        board.setQueued("op1", OpKind.COPY)
        board.setActive("op1")
        board.setTerminal("op1", OpPhase.FINISHED, OpKind.COPY, null, "done")
        board.setTerminal("op1", OpPhase.FAILED, OpKind.COPY, null, "late failure")
        val state = board.state("op1")!!
        assertEquals(OpPhase.FINISHED, state.phase)
        assertEquals("done", state.message)
    }

    @Test
    fun `board allows same-phase terminal refresh`() {
        val board = OpStateBoard()
        board.setQueued("op1", OpKind.COPY)
        board.setActive("op1")
        board.setTerminal("op1", OpPhase.FINISHED, OpKind.COPY, OpOutcome("op1", OpKind.COPY, 1, 0, 0), "done")
        board.setTerminal("op1", OpPhase.FINISHED, OpKind.COPY, OpOutcome("op1", OpKind.COPY, 2, 0, 0), "done2")
        val state = board.state("op1")!!
        assertEquals(OpPhase.FINISHED, state.phase)
        assertEquals("done2", state.message)
        assertEquals(2, state.outcome?.ok)
    }

    @Test
    fun `board re-queues a terminal op for resume`() {
        val board = OpStateBoard()
        board.setQueued("op1", OpKind.COPY)
        board.setActive("op1")
        board.setTerminal("op1", OpPhase.INTERRUPTED, OpKind.COPY, null, "interrupted")
        board.setQueued("op1", OpKind.COPY, "Copy")
        assertEquals(OpPhase.QUEUED, board.state("op1")?.phase)
        board.setActive("op1")
        assertEquals(OpPhase.ACTIVE, board.state("op1")?.phase)
        board.setTerminal("op1", OpPhase.FINISHED, OpKind.COPY, null, "resumed done")
        assertEquals(OpPhase.FINISHED, board.state("op1")?.phase)
    }

    @Test
    fun `board ignores active resurrection of a terminal op`() {
        val board = OpStateBoard()
        board.setTerminal("op1", OpPhase.FAILED, OpKind.COPY, null, "failed")
        board.setActive("op1")
        assertEquals(OpPhase.FAILED, board.state("op1")?.phase)
    }
}
