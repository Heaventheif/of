package org.openfilemanager.ops
import org.openfilemanager.core.OpItemRecord
import org.openfilemanager.core.OpJournal
import org.openfilemanager.core.OpKind
import org.openfilemanager.core.OpRecord
import org.openfilemanager.core.OpState
import org.openfilemanager.core.ItemState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.openfilemanager.ops.AdmissionDecision
import org.openfilemanager.ops.OpAdmissions
import org.openfilemanager.ops.OpOutcome
import org.openfilemanager.ops.OpPhase
import org.openfilemanager.ops.OpProgressInfo
import org.openfilemanager.ops.OpStateBoard

class OpAdmissionsTest {

    private class FakeJournal : OpJournal {
        val states = HashMap<String, OpState>()

        override fun startOp(record: OpRecord, items: List<OpItemRecord>) {
            states[record.id] = record.state
        }

        override fun addItems(opId: String, items: List<OpItemRecord>) = Unit

        override fun updateItem(opId: String, index: Int, state: ItemState, extra: String, error: String, dst: String) =
            Unit

        override fun finishOp(opId: String, state: OpState, ok: Int, failed: Int, skipped: Int, message: String) {
            states[opId] = state
        }

        override fun ops(): List<OpRecord> = emptyList()

        override fun op(id: String): OpRecord? = states[id]?.let {
            OpRecord(id, OpKind.COPY, it, emptyList(), "", 0)
        }

        override fun items(opId: String): List<OpItemRecord> = emptyList()

        override fun remove(opId: String) {
            states.remove(opId)
        }

        override fun prune(keep: Int, protectIds: Set<String>) = Unit
    }

    @Test
    fun `respects the capacity limit and reports the limit on rejection`() {
        val admissions = OpAdmissions(limit = 3, journal = FakeJournal())
        repeat(3) { assertEquals(AdmissionDecision.Accepted, admissions.reserve("op$it")) }
        assertEquals(AdmissionDecision.QueueFull(3), admissions.reserve("op3"))
        assertEquals(3, admissions.size())
        admissions.release("op0")
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("op3"))
        assertEquals(3, admissions.size())
    }

    @Test
    fun `duplicate in-flight opId is rejected until released`() {
        val admissions = OpAdmissions(limit = 4, journal = FakeJournal())
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("abc"))
        assertEquals(AdmissionDecision.Duplicate("abc"), admissions.reserve("abc"))
        admissions.release("abc")
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("abc"))
    }

    @Test
    fun `journal RUNNING or INTERRUPTED op is a duplicate but finished ops are not`() {
        val journal = FakeJournal()
        val admissions = OpAdmissions(limit = 4, journal = journal)
        journal.states["run1"] = OpState.RUNNING
        journal.states["int1"] = OpState.INTERRUPTED
        journal.states["fin1"] = OpState.FINISHED
        assertEquals(AdmissionDecision.Duplicate("run1"), admissions.reserve("run1"))
        assertEquals(AdmissionDecision.Duplicate("int1"), admissions.reserve("int1"))
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("fin1"))
    }

    @Test
    fun `resume requests bypass the journal duplicate check but not the in-flight check`() {
        val journal = FakeJournal()
        val admissions = OpAdmissions(limit = 4, journal = journal)
        journal.states["int1"] = OpState.INTERRUPTED
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("int1", resume = true))
        assertEquals(AdmissionDecision.Duplicate("int1"), admissions.reserve("int1", resume = true))
        admissions.release("int1")
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("int1", resume = true))
    }

    @Test
    fun `releaseAll clears every reservation`() {
        val admissions = OpAdmissions(limit = 8, journal = FakeJournal())
        repeat(4) { admissions.reserve("op$it") }
        assertEquals(setOf("op0", "op1", "op2", "op3"), admissions.admittedOpIds())
        admissions.releaseAll()
        assertEquals(0, admissions.size())
        assertEquals(emptySet(), admissions.admittedOpIds())
    }

    @Test
    fun `journal read failure degrades to capacity-only admission`() {
        val broken = object : OpJournal by FakeJournal() {
            override fun op(id: String): OpRecord? = error("disk gone")
        }
        val admissions = OpAdmissions(limit = 2, journal = broken)
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("a"))
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("b"))
        assertEquals(AdmissionDecision.QueueFull(2), admissions.reserve("c"))
    }

    @Test
    fun `concurrent reserve and release never exceed the limit`() {
        val admissions = OpAdmissions(limit = 8, journal = FakeJournal())
        val threads = 8
        val iterations = 500
        val pool = java.util.concurrent.Executors.newFixedThreadPool(threads)
        val violations = java.util.Collections.synchronizedList(ArrayList<String>())
        val done = java.util.concurrent.CountDownLatch(threads)
        repeat(threads) { t ->
            pool.submit {
                try {
                    repeat(iterations) { i ->
                        val id = "t$t-$i"
                        when (admissions.reserve(id)) {
                            is AdmissionDecision.Accepted -> {
                                if (admissions.size() > 8) violations.add("over limit: ${admissions.size()}")
                                admissions.release(id)
                            }
                            is AdmissionDecision.Duplicate -> violations.add("duplicate of fresh id $id")
                            is AdmissionDecision.QueueFull -> violations.add("full at size ${admissions.size()}")
                        }
                    }
                } finally {
                    done.countDown()
                }
            }
        }
        assertTrue(done.await(60, java.util.concurrent.TimeUnit.SECONDS))
        pool.shutdown()
        assertEquals(emptyList(), violations)
    }
    @Test
    fun `service creation keeps fresh reservations made by the enqueue that started it`() {
        val admissions = OpAdmissions(limit = 4, journal = FakeJournal())
        // enqueue() reserves before startForegroundService; if that call
        // creates the service, onCreate used to wipe the reservation.
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("fresh1"))
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("fresh2"))
        assertEquals(0, admissions.releaseOrphaned())
        assertEquals(2, admissions.size(), "fresh reservations must survive service creation")
        assertEquals(AdmissionDecision.Duplicate("fresh1"), admissions.reserve("fresh1"),
            "duplicate protection must still work for the first batch")
    }

    @Test
    fun `releaseOrphaned reclaims only admissions leaked by a dead service instance`() {
        val admissions = OpAdmissions(limit = 4, journal = FakeJournal())
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("leaked1"))
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("leaked2"))
        // Service dies with both ops still queued: their admissions leak.
        admissions.markAllOrphaned()
        // Fresh enqueue after the old service died but before the new one started.
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("fresh3"))
        assertEquals(2, admissions.releaseOrphaned(), "exactly the two orphaned admissions are reclaimed")
        assertEquals(setOf("fresh3"), admissions.admittedOpIds(),
            "the fresh reservation survives, the orphans are gone")
        assertEquals(1, admissions.size())
    }

    @Test
    fun `admissions issued after the orphan ceiling are never reclaimed`() {
        // M13: a replacement service can reserve while the old service is
        // marking orphans; a ticket ceiling keeps the new reservations safe.
        val admissions = OpAdmissions(limit = 4, journal = FakeJournal())
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("old"))
        val ceiling = admissions.ticketCeiling()
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("new"))
        admissions.markAllOrphaned(ceiling)
        assertEquals(1, admissions.releaseOrphaned(), "only the pre-ceiling admission is orphaned")
        assertEquals(setOf("new"), admissions.admittedOpIds())
    }

    @Test
    fun `release clears the orphan tag so a settled op frees its slot fully`() {
        val admissions = OpAdmissions(limit = 4, journal = FakeJournal())
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("opX"))
        admissions.markAllOrphaned()
        admissions.release("opX")
        assertEquals(0, admissions.releaseOrphaned())
        assertEquals(0, admissions.size())
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("opX"))
    }

    @Test
    fun `releaseAll clears orphans as well`() {
        val admissions = OpAdmissions(limit = 4, journal = FakeJournal())
        assertEquals(AdmissionDecision.Accepted, admissions.reserve("opY"))
        admissions.markAllOrphaned()
        admissions.releaseAll()
        assertEquals(0, admissions.releaseOrphaned())
    }
}


class OpStateBoardTest {

    private var tick = 0L

    private fun board(maxTerminal: Int = 32): OpStateBoard = OpStateBoard(
        nowMs = { tick },
        maxTerminalEntries = maxTerminal
    )

    @Test
    fun `queued then active then terminal transitions with label and kind preserved`() {
        val board = board()
        board.setQueued("op1", OpKind.COPY, "Copy")
        assertEquals(OpPhase.QUEUED, board.state("op1")?.phase)
        board.setActive("op1")
        val active = board.state("op1")
        assertEquals(OpPhase.ACTIVE, active?.phase)
        assertEquals("Copy", active?.label)
        assertEquals(OpKind.COPY, active?.kind)
        board.setTerminal("op1", OpPhase.FINISHED, OpKind.COPY, OpOutcome("op1", OpKind.COPY, 3, 0, 0), "done")
        val finished = board.state("op1")
        assertEquals(OpPhase.FINISHED, finished?.phase)
        assertEquals("done", finished?.message)
        assertEquals(OpKind.COPY, finished?.kind)
        assertEquals(3, finished?.outcome?.ok)
    }

    @Test
    fun `progress is only recorded while active`() {
        val board = board()
        val progress = OpProgressInfo("op1", "Copy", 1, 4, 10, 100, "a.txt")
        board.setQueued("op1", OpKind.COPY)
        board.setProgress("op1", progress)
        assertEquals(null, board.state("op1")?.progress)
        board.setActive("op1")
        board.setProgress("op1", progress)
        assertEquals(progress, board.state("op1")?.progress)
        board.setTerminal("op1", OpPhase.FINISHED, OpKind.COPY, null, "")
        assertEquals(null, board.state("op1")?.progress)
    }

    @Test
    fun `terminal entries are acknowledged and removed but active entries are not`() {
        val board = board()
        board.setQueued("op1", OpKind.COPY)
        board.setActive("op1")
        assertEquals(false, board.onResultAcknowledged("op1"))
        board.setTerminal("op1", OpPhase.FINISHED, OpKind.COPY, null, "done")
        assertEquals(true, board.onResultAcknowledged("op1"))
        assertEquals(null, board.state("op1"))
    }

    @Test
    fun `retention bound evicts the oldest terminal entries and keeps the queue intact`() {
        val board = board(maxTerminal = 2)
        board.setQueued("q1", OpKind.COPY)
        listOf("t1", "t2", "t3").forEachIndexed { i, id ->
            tick = i.toLong()
            board.setQueued(id, OpKind.DELETE)
            board.setActive(id)
            board.setTerminal(id, OpPhase.FINISHED, OpKind.DELETE, null, "m")
        }
        assertEquals(null, board.state("t1"))
        assertEquals(OpPhase.FINISHED, board.state("t2")?.phase)
        assertEquals(OpPhase.FINISHED, board.state("t3")?.phase)
        assertEquals(OpPhase.QUEUED, board.state("q1")?.phase)
    }

    @Test
    fun `state flow emits a full keyed map`() {
        val board = board()
        board.setQueued("a", OpKind.COPY, "A")
        board.setQueued("b", OpKind.MOVE, "B")
        val snapshot = board.states.value
        assertEquals(setOf("a", "b"), snapshot.keys)
        assertEquals(OpPhase.QUEUED, snapshot["a"]?.phase)
        assertEquals("A", snapshot["a"]?.label)
        assertEquals(OpPhase.QUEUED, snapshot["b"]?.phase)
    }

    @Test
    fun `setLabel updates the running label`() {
        val board = board()
        board.setQueued("op1", OpKind.EXTRACT)
        board.setActive("op1")
        board.setLabel("op1", "Extract")
        assertEquals("Extract", board.state("op1")?.label)
    }

    @Test
    fun `stale queued signal cannot downgrade an active op`() {
        // A fast operation may finish before some late observer re-projects a
        // QUEUED state; the board must ignore the stale downgrade.
        val board = board()
        board.setQueued("op1", OpKind.COPY, "Copy")
        board.setActive("op1")
        board.setQueued("op1", OpKind.COPY, "Copy (stale)")
        val state = board.state("op1")
        assertEquals(OpPhase.ACTIVE, state?.phase, "a stale QUEUED update must not downgrade ACTIVE")
        assertEquals("Copy", state?.label, "the stale update must not rewrite the label either")
    }

    @Test
    fun `terminal outcome stays stable against a different terminal signal`() {
        // Once FINISHED is recorded, a conflicting FAILED/INTERRUPTED signal
        // for the same op must be ignored - the first terminal outcome wins.
        val board = board()
        board.setQueued("op1", OpKind.COPY)
        board.setActive("op1")
        board.setTerminal("op1", OpPhase.FINISHED, OpKind.COPY, OpOutcome("op1", OpKind.COPY, 3, 0, 0), "done")
        board.setTerminal("op1", OpPhase.FAILED, OpKind.COPY, OpOutcome("op1", OpKind.COPY, 0, 3, 0), "late failure")
        val state = board.state("op1")
        assertEquals(OpPhase.FINISHED, state?.phase, "a different terminal phase must not overwrite FINISHED")
        assertEquals("done", state?.message)
        assertEquals(3, state?.outcome?.ok, "the original outcome must survive")
    }

    @Test
    fun `a terminal op only re-enters the lifecycle via an explicit re-queue`() {
        // FINISHED -> QUEUED is the documented resume path; it must reset the
        // phase deliberately, and the follow-up terminal must be recordable.
        val board = board()
        board.setQueued("op1", OpKind.MOVE)
        board.setActive("op1")
        board.setTerminal("op1", OpPhase.INTERRUPTED, OpKind.MOVE, null, "stopped")
        board.setQueued("op1", OpKind.MOVE, "Resume move")
        assertEquals(OpPhase.QUEUED, board.state("op1")?.phase, "explicit resume re-queue is accepted")
        board.setActive("op1")
        board.setTerminal("op1", OpPhase.FINISHED, OpKind.MOVE, OpOutcome("op1", OpKind.MOVE, 1, 0, 0), "done")
        assertEquals(OpPhase.FINISHED, board.state("op1")?.phase)
    }
}
