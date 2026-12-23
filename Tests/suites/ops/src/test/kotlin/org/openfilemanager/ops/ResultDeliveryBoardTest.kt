package org.openfilemanager.ops
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.openfilemanager.core.FileOpJournal
import org.openfilemanager.core.OpItemKind
import org.openfilemanager.core.OpItemRecord
import org.openfilemanager.core.OpJournal
import org.openfilemanager.core.OpKind
import org.openfilemanager.core.OpMessage
import org.openfilemanager.core.OpRecord
import org.openfilemanager.core.OpState
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.openfilemanager.ops.AckLoadOutcome
import org.openfilemanager.ops.OpResultInbox
import org.openfilemanager.ops.PendingResult
import org.openfilemanager.ops.ResultAckStore
import org.openfilemanager.ops.ResultDeliveryBoard
import org.openfilemanager.ops.ScanReport

class ResultDeliveryBoardTest {

    private class Fixture(
        val root: File,
        val journal: OpJournal,
        val acks: ResultAckStore,
        val board: ResultDeliveryBoard,
        val scope: CoroutineScope
    )

    private fun TestScope.fixture(
        maxEntries: Int = 8,
        maxDurable: Int = 64,
        ackFile: File? = null,
        journalOverride: OpJournal? = null,
        pruneKeep: Int = 20,
        onSurfaced: (OpRecord, String) -> Unit = { _, _ -> }
    ): Fixture {
        val root = Files.createTempDirectory("result-board").toFile()
        val journal = journalOverride ?: FileOpJournal(root.resolve("ops").toPath())
        val acks = ResultAckStore(ackFile ?: root.resolve("ops").resolve("results-acked"))
        val scope = CoroutineScope(coroutineContext + Job())
        val board = ResultDeliveryBoard(
            journal = journal,
            acks = acks,
            inbox = OpResultInbox(scope, outcomeBufferCapacity = 16, maxEntries = maxEntries),
            messageOf = { it.message.ifBlank { "${it.kind.name.lowercase()}:${it.id}" } },
            isErrorOf = { it.state == OpState.FAILED || it.failed > 0 },
            maxDurableUnacknowledged = maxDurable,
            pruneKeep = pruneKeep,
            onSurfaced = onSurfaced
        )
        return Fixture(root, journal, acks, board, scope)
    }

    private fun OpJournal.addFinished(id: String, message: String, failed: Int = 0, finishedAtOffsetMs: Long = 0) {
        startOp(
            OpRecord(id, OpKind.COPY, OpState.RUNNING, emptyList(), "", System.currentTimeMillis()),
            listOf(OpItemRecord(opId = id, index = 0, itemKind = OpItemKind.FILE, state = org.openfilemanager.core.ItemState.PENDING, src = "/a", dst = "/b"))
        )
        Thread.sleep(1)
        if (finishedAtOffsetMs > 0) Thread.sleep(finishedAtOffsetMs)
        finishOp(id, OpState.FINISHED, 1, failed, 0, message)
    }

    private fun Fixture.newBoard(maxEntries: Int = 8): ResultDeliveryBoard =
        ResultDeliveryBoard(
            journal = journal,
            acks = ResultAckStore(acksFile()),
            inbox = OpResultInbox(CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined), maxEntries = maxEntries),
            messageOf = { it.message.ifBlank { "${it.kind.name.lowercase()}:${it.id}" } },
            isErrorOf = { it.state == OpState.FAILED || it.failed > 0 },
        )

    private fun Fixture.acksFile(): File = root.resolve("ops").resolve("results-acked")

    @Test
    fun `scan reports each unacknowledged record once and skips acknowledged ones`() = runTest {
        val surfaced = ArrayList<String>()
        val f = fixture(onSurfaced = { op, _ -> surfaced.add(op.id) })
        f.journal.addFinished("opA", "done a")
        f.journal.addFinished("opB", "done b")
        assertTrue(f.acks.acknowledge("opA"))
        f.board.scanOnce()
        f.board.scanOnce()
        assertEquals(listOf("opB"), surfaced)
        f.scope.cancel()
    }

    @Test
    fun `result rejected while acknowledgements are unreadable is delivered by the next scan`() = runTest {
        val f = fixture()
        f.board.scanOnce()
        val file = f.acksFile()
        file.parentFile.mkdirs()
        assertTrue(file.mkdir())
        assertFalse(f.board.publish("late", "opX", isError = false))
        assertTrue(file.delete())
        f.journal.addFinished("opX", "done x")
        f.board.scanOnce()
        assertTrue(f.board.entries.value.any { it.opId == "opX" })
        f.scope.cancel()
    }

    @Test
    fun `outcome published before its result is attached when the result arrives`() = runTest {
        val inbox = OpResultInbox(this, maxEntries = 4)
        val outcome = OpOutcome("early1", OpKind.COPY, ok = 1, failed = 0, skipped = 0)
        inbox.publishOutcome(outcome)
        assertTrue(inbox.publish("copy done", "early1", isError = false))
        val entry = inbox.entries.value.single()
        assertEquals(outcome, entry.outcome, "an early outcome must not be lost")
    }

    @Test
    fun `results produced with no collector remain available to a later collector`() = runTest {
        val f = fixture()
        f.board.publish("copy done", "opA", isError = false)
        f.board.publish("copy failed", "opB", isError = true)
        val seen = ArrayList<List<PendingResult>>()
        val job = launch { f.board.entries.collect { seen.add(it) } }
        runCurrent()
        assertEquals(2, seen.last().size)
        job.cancel()
        f.scope.cancel()
    }

    @Test
    fun `ui starting after several completed operations sees every result`() = runTest {
        val f = fixture()
        repeat(5) { f.journal.addFinished("op$it", "done $it") }
        f.board.scanOnce()
        assertEquals((0 until 5).map { "op$it" }.toSet(), f.board.entries.value.mapNotNull { it.opId }.toSet())
        f.scope.cancel()
    }

    @Test
    fun `more results than one replay batch are drained without loss`() = runTest {
        val f = fixture(maxEntries = 4)
        repeat(12) { f.journal.addFinished("op${it.twoDigits()}", "done ${it.twoDigits()}") }
        f.board.scanOnce()
        assertEquals(4, f.board.entries.value.size)
        assertEquals(8, f.board.unacknowledgedBacklogSize())
        val seenIds = LinkedHashSet<String?>()
        var guard = 0
        while (f.board.next() != null && guard < 40) {
            guard++
            val entry = f.board.next() ?: break
            seenIds.add(entry.opId)
            assertTrue(f.board.acknowledge(entry.seq))
        }
        assertEquals(12, seenIds.size, "every replayed result is delivered across batches")
        f.scope.cancel()
    }

    @Test
    fun `results arriving while replay is draining are not lost`() = runTest {
        val f = fixture(maxEntries = 4)
        repeat(4) { f.journal.addFinished("op${it.twoDigits()}", "done ${it.twoDigits()}") }
        f.board.scanOnce()
        f.board.publish("live result", "liveOp", isError = false)
        val seenIds = LinkedHashSet<String?>()
        var guard = 0
        while (f.board.next() != null && guard < 40) {
            guard++
            val entry = f.board.next() ?: break
            seenIds.add(entry.opId)
            f.board.acknowledge(entry.seq)
        }
        assertTrue("liveOp" in seenIds, "a result arriving during replay is still delivered")
        assertEquals(5, seenIds.size)
        f.scope.cancel()
    }

    @Test
    fun `ui recreation during replay keeps entries`() = runTest {
        val f = fixture(maxEntries = 4)
        repeat(6) { f.journal.addFinished("op${it.twoDigits()}", "done ${it.twoDigits()}") }
        f.board.scanOnce()
        val first = launch { f.board.entries.collect { } }
        runCurrent()
        first.cancel()
        assertEquals(4, f.board.entries.value.size)
        val second = launch { f.board.entries.collect { } }
        runCurrent()
        second.cancel()
        assertEquals(4, f.board.entries.value.size, "a recreated collector sees the same pending entries")
        f.scope.cancel()
    }

    @Test
    fun `process death before acknowledgment then restart recovers the result`() = runTest {
        val f = fixture(maxEntries = 8)
        f.journal.addFinished("opX", "done X")
        f.board.scanOnce()
        assertEquals(1, f.board.entries.value.size)
        val restarted = f.newBoard()
        restarted.scanOnce()
        assertEquals(1, restarted.entries.value.size, "unacknowledged result survives process death")
        val entry = restarted.next()
        assertNotNull(entry)
        assertEquals("opX", entry.opId)
        assertTrue(restarted.acknowledge(entry.seq))
        val afterRestart = f.newBoard()
        afterRestart.scanOnce()
        assertNull(afterRestart.next(), "acknowledged result is not delivered again after restart")
        f.scope.cancel()
    }

    @Test
    fun `duplicate delivery collapses and does not duplicate entries`() = runTest {
        val f = fixture()
        assertTrue(f.board.publish("copy done", "opD", isError = false))
        assertFalse(f.board.publish("copy done", "opD", isError = false))
        assertEquals(1, f.board.entries.value.size)
        val second = f.newBoard()
        second.scanOnce()
        f.board.publish("copy done", "opD", isError = false)
        assertEquals(1, f.board.entries.value.size)
        f.scope.cancel()
    }

    @Test
    fun `duplicate acknowledgment is a no-op`() = runTest {
        val f = fixture()
        f.board.publish("copy done", "opAck", isError = false)
        val entry = f.board.next() ?: throw AssertionError("entry expected")
        assertTrue(f.board.acknowledge(entry.seq))
        assertFalse(f.board.acknowledge(entry.seq))
        assertTrue(f.acks.isAcknowledged("opAck"))
        f.scope.cancel()
    }

    @Test
    fun `partial acknowledgment keeps the other results pending`() = runTest {
        val f = fixture()
        f.board.publish("r1", "p1", isError = false)
        f.board.publish("r2", "p2", isError = false)
        f.board.publish("r3", "p3", isError = false)
        val middle = f.board.entries.value[1]
        assertTrue(f.board.acknowledge(middle.seq))
        assertFalse(f.acks.isAcknowledged("p1"))
        assertTrue(f.acks.isAcknowledged("p2"))
        assertFalse(f.acks.isAcknowledged("p3"))
        assertEquals(2, f.board.entries.value.size)
        f.scope.cancel()
    }

    @Test
    fun `in-memory capacity eviction never destroys the durable record`() = runTest {
        val f = fixture(maxEntries = 2, maxDurable = 8)
        f.board.scanOnce()
        repeat(5) { f.board.publish("done ${it.twoDigits()}", "ev${it.twoDigits()}", isError = false) }
        assertEquals(2, f.board.entries.value.size)
        assertEquals(3, f.board.unacknowledgedBacklogSize())
        var drained = 0
        var iter = 0
        while (f.board.next() != null && iter < 40) {
            iter++
            f.board.acknowledge(f.board.next()!!.seq)
            drained++
        }
        assertEquals(5, drained, "all evicted unacknowledged results are drained from the backlog")
        f.scope.cancel()
    }

    @Test
    fun `durable acknowledgment failure keeps the result pending`() = runTest {
        val f = fixture()
        // Loadable (missing) at scan time; persistence is broken below, after
        // the scan. (A parent-as-regular-file fails the *load* with ENOTDIR on
        // Linux before any entry can surface, which is not this scenario.)
        val ackDir = f.root.resolve("blocked")
        assertTrue(ackDir.mkdirs())
        val ackFile = ackDir.resolve("results-acked")
        val failingAcks = ResultAckStore(ackFile)
        val board = ResultDeliveryBoard(
            journal = f.journal,
            acks = failingAcks,
            inbox = OpResultInbox(f.scope, maxEntries = 8),
            messageOf = { it.message },
            isErrorOf = { false },
        )
        f.journal.addFinished("opFail", "failed persistence")
        board.scanOnce()
        val entry = board.next()
        assertNotNull(entry)
        assertEquals("opFail", entry.opId)
        // Break persistence now: a directory sits where the ack file belongs,
        // so neither a reload nor the atomic replace can succeed.
        Files.createDirectory(ackFile.toPath())
        assertFalse(board.acknowledge(entry.seq), "acknowledgment must fail when persistence fails")
        assertNotNull(board.next(), "result stays pending for a safe retry")
        board.publish("retry later notice", null, isError = false)
        assertTrue(board.acknowledge(board.entries.value.first { it.opId == null }.seq))
        f.scope.cancel()
    }

    @Test
    fun `acknowledged results are cleaned up by prune`() = runTest {
        val f = fixture(maxEntries = 8)
        repeat(22) { f.journal.addFinished("clean${it.twoDigits()}", "msg ${it.twoDigits()}") }
        f.board.scanOnce()
        var drained = 0
        while (f.board.next() != null && drained < 40) {
            drained++
            f.board.acknowledge(f.board.next()!!.seq)
        }
        assertEquals(22, drained)
        f.board.prune()
        assertEquals(20, f.journal.ops().size, "prune removes acknowledged history beyond the keep window") 
        f.scope.cancel()
    }

    @Test
    fun `prune never deletes unacknowledged results beyond the keep window`() = runTest {
        val f = fixture(pruneKeep = 3)
        repeat(10) { f.journal.addFinished("keep${it.twoDigits()}", "unacked ${it.twoDigits()}") }
        f.board.scanOnce()
        val unackedBefore = f.journal.ops().map { it.id }.toSet()
        f.board.prune()
        val after = f.journal.ops().map { it.id }.toSet()
        assertTrue(unackedBefore.all { it in after }, "no unacknowledged result is removed by prune")
        val entry = f.board.next()
        assertNotNull(entry)
        assertTrue(f.board.acknowledge(entry.seq))
        f.board.prune()
        val afterAck = f.journal.ops().map { it.id }.toSet()
        assertEquals(after.size - 1, afterAck.size, "once acknowledged the oldest record becomes prunable")
        f.scope.cancel()
    }

    @Test
    fun `legacy seen marker migration treats pre-upgrade results as acknowledged`() = runTest {
        val f = fixture(maxEntries = 8)
        val marker = f.root.resolve("ops").resolve("results-seen")
        f.journal.addFinished("legacyA", "legacy done A", finishedAtOffsetMs = 2)
        val cutoff = System.currentTimeMillis()
        Thread.sleep(2)
        f.journal.addFinished("freshB", "fresh done B")
        marker.writeText(cutoff.toString())
        val board = ResultDeliveryBoard(
            journal = f.journal,
            acks = ResultAckStore(f.acksFile()),
            inbox = OpResultInbox(f.scope, maxEntries = 8),
            messageOf = { it.message },
            isErrorOf = { false },
            legacySeenMarker = marker,
            legacyTerminalBefore = { time ->
                f.journal.ops().filter { it.finishedAt in 1..time }.map { it.id }
            }
        )
        board.scanOnce()
        assertTrue(f.acks.isAcknowledged("legacyA"))
        val entry = board.next()
        assertNotNull(entry)
        assertEquals("freshB", entry.opId, "only results newer than the legacy marker are replayed")
        f.scope.cancel()
    }

    @Test
    fun `durable overflow is delivered in the same process without acknowledgment loss`() = runTest {
        val f = fixture(maxEntries = 4, maxDurable = 4)
        repeat(30) { f.journal.addFinished("over${it.twoDigits()}", "overflow ${it.twoDigits()}") }
        val report = f.board.scanOnce()
        assertTrue(report.overflowRetained > 0, "results beyond the bounded in-memory window remain in the journal")
        assertEquals(0, f.acks.size(), "queue overflow must never acknowledge anything automatically")
        assertEquals(4, f.board.unacknowledgedBacklogSize(), "the in-memory backlog remains bounded")
        assertEquals(30, f.journal.ops().size, "every unacknowledged record remains durable")

        val delivered = LinkedHashSet<String>()
        var guard = 0
        while (f.board.next() != null && guard < 100) {
            guard++
            val entry = f.board.next() ?: break
            assertTrue(f.board.acknowledge(entry.seq))
            entry.opId?.let { assertTrue(delivered.add(it), "an operation is delivered only once: $it") }
        }
        assertEquals((0 until 30).map { "over${it.twoDigits()}" }.toSet(), delivered)
        assertEquals(0, f.board.entries.value.count { it.opId != null })
        assertEquals(0, f.board.unacknowledgedBacklogSize())
        f.scope.cancel()
    }

    @Test
    fun `journal scan failure is reported instead of pretending emptiness`() = runTest {
        val failing = object : OpJournal by FileOpJournal(Files.createTempDirectory("jj")) {
            override fun ops(): List<OpRecord> = throw java.io.IOException("disk unavailable")
        }
        val root = Files.createTempDirectory("result-board").toFile()
        val scope = CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val issues = ArrayList<String>()
        val board = ResultDeliveryBoard(
            journal = failing,
            acks = ResultAckStore(root.resolve("results-acked")),
            inbox = OpResultInbox(scope, maxEntries = 8),
            messageOf = { it.message },
            isErrorOf = { false },
            onIssue = { message, _ -> issues.add(message) }
        )
        val report = board.scanOnce()
        assertTrue(report.journalError)
        assertTrue(issues.isNotEmpty())
        assertEquals(0, board.entries.value.size)
        scope.cancel()
    }

    @Test
    fun `a failed scan can be retried safely and discovers every eligible result`() = runTest {
        var failOnce = true
        val journalDir = Files.createTempDirectory("retry").toFile().resolve("ops")
        val backing = FileOpJournal(journalDir.toPath())
        val flaky = object : OpJournal by backing {
            override fun ops(): List<OpRecord> {
                if (failOnce) throw java.io.IOException("transient disk error")
                return backing.ops()
            }
        }
        val root = Files.createTempDirectory("result-board").toFile()
        val scope = CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val board = ResultDeliveryBoard(
            journal = flaky,
            acks = ResultAckStore(root.resolve("results-acked")),
            inbox = OpResultInbox(scope, maxEntries = 8),
            messageOf = { it.message },
            isErrorOf = { false },
        )
        val addFinishedHelper = OpJournalAddFinished(backing)
        addFinishedHelper.add("r1", "done 1")
        addFinishedHelper.add("r2", "done 2")
        val first = board.scanOnce()
        assertTrue(first.journalError, "the first scan fails")
        assertEquals(0, board.entries.value.size, "a failed scan publishes nothing")
        failOnce = false
        val second = board.scanOnce()
        assertFalse(second.journalError, "a retry is allowed after a failed scan")
        assertFalse(second.alreadyCompleted)
        assertEquals(setOf("r1", "r2"), board.entries.value.mapNotNull { it.opId }.toSet(), "the successful retry discovers every eligible result")
        val third = board.scanOnce()
        assertTrue(third.alreadyCompleted, "a completed scan is not repeated within the process")
        scope.cancel()
    }

    private class OpJournalAddFinished(private val journal: OpJournal) {
        fun add(id: String, message: String) {
            journal.startOp(
                OpRecord(id, OpKind.COPY, OpState.RUNNING, emptyList(), "", System.currentTimeMillis()),
                listOf(OpItemRecord(opId = id, index = 0, itemKind = OpItemKind.FILE, state = org.openfilemanager.core.ItemState.PENDING, src = "/a", dst = "/b"))
            )
            Thread.sleep(1)
            journal.finishOp(id, OpState.FINISHED, 1, 0, 0, message)
        }
    }

    @Test
    fun `concurrent scan requests do not duplicate entries`() = runTest {
        val gate = java.util.concurrent.CountDownLatch(1)
        val backing = FileOpJournal(Files.createTempDirectory("conc").toFile().resolve("ops").toPath())
        val slowJournal = object : OpJournal by backing {
            override fun ops(): List<OpRecord> {
                gate.await()
                return backing.ops()
            }
        }
        repeat(3) { OpJournalAddFinished(backing).add("dup${it.twoDigits()}", "done ${it.twoDigits()}") }
        val root = Files.createTempDirectory("result-board").toFile()
        val scope = CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val board = ResultDeliveryBoard(
            journal = slowJournal,
            acks = ResultAckStore(root.resolve("results-acked")),
            inbox = OpResultInbox(scope, maxEntries = 8),
            messageOf = { it.message },
            isErrorOf = { false },
        )
        val reports = java.util.Collections.synchronizedList(ArrayList<ScanReport>())
        val threads = (1..4).map { Thread { reports.add(board.scanOnce()) } }
        threads.forEach { it.start() }
        Thread.sleep(100)
        gate.countDown()
        threads.forEach { it.join(10_000) }
        assertEquals(4, reports.size)
        assertTrue(reports.count { it.skippedInProgress } >= 3, "all but one concurrent scan are skipped while one runs")
        assertEquals(3, board.entries.value.size, "no result is published twice")
        assertEquals(3, board.entries.value.mapNotNull { it.opId }.toSet().size)
        scope.cancel()
    }

    @Test
    fun `results completed while a scan is running are not lost`() = runTest {
        val gate = java.util.concurrent.CountDownLatch(1)
        val released = java.util.concurrent.CountDownLatch(1)
        val backing = FileOpJournal(Files.createTempDirectory("during").toFile().resolve("ops").toPath())
        val slowJournal = object : OpJournal by backing {
            override fun ops(): List<OpRecord> {
                gate.await()
                released.countDown()
                return backing.ops()
            }
        }
        val root = Files.createTempDirectory("result-board").toFile()
        val scope = CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val board = ResultDeliveryBoard(
            journal = slowJournal,
            acks = ResultAckStore(root.resolve("results-acked")),
            inbox = OpResultInbox(scope, maxEntries = 8),
            messageOf = { it.message },
            isErrorOf = { false },
        )
        val adder = OpJournalAddFinished(backing)
        adder.add("pre1", "pre done")
        val scanner = Thread { board.scanOnce() }
        scanner.start()
        Thread.sleep(50)
        assertTrue(board.publish("live done", "live1", isError = false), "a live result is delivered while the scan is running")
        gate.countDown()
        released.await()
        scanner.join(10_000)
        assertEquals(
            setOf("pre1", "live1"),
            board.entries.value.mapNotNull { it.opId }.toSet(),
            "results published during the scan are neither lost nor duplicated"
        )
        scope.cancel()
    }

    @Test
    fun `an empty journal is a legitimate successful scan`() = runTest {
        val f = fixture()
        val report = f.board.scanOnce()
        assertFalse(report.journalError)
        assertFalse(report.ackStoreError)
        assertFalse(report.alreadyCompleted)
        assertEquals(0, board0Entries(f.board))
        f.scope.cancel()
    }

    private fun board0Entries(board: ResultDeliveryBoard): Int = board.entries.value.size

    @Test
    fun `restart runs a fresh scan that respects the same protections`() = runTest {
        val f = fixture()
        f.journal.addFinished("restart1", "done")
        f.board.scanOnce()
        val restarted = f.newBoard()
        val report = restarted.scanOnce()
        assertFalse(report.alreadyCompleted)
        assertFalse(report.journalError)
        assertEquals("restart1", restarted.next()?.opId)
        f.scope.cancel()
    }

    @Test
    fun `acknowledging an item currently sitting in the backlog is durable`() = runTest {
        val f = fixture(maxEntries = 2)
        repeat(4) { f.journal.addFinished("bl${it.twoDigits()}", "done ${it.twoDigits()}") }
        f.board.scanOnce()
        assertEquals(2, f.board.entries.value.size)
        assertEquals(2, f.board.unacknowledgedBacklogSize())
        val backlogged = (0 until 4).map { "bl${it.twoDigits()}" }
            .filterNot { id -> id in f.board.entries.value.mapNotNull { it.opId } }
        assertTrue(backlogged.isNotEmpty())
        assertTrue(f.board.acknowledgeOpId(backlogged.first()), "a backlog item can be acknowledged by id")
        assertTrue(f.acks.isAcknowledged(backlogged.first()))
        assertTrue(f.board.acknowledgeOpId(backlogged.first()), "repeat acknowledgment is an idempotent success")
        assertFalse(f.board.entries.value.mapNotNull { it.opId }.contains(backlogged.first()))
        assertFalse(
            f.board.publish("done again", backlogged.first(), isError = false),
            "an acknowledged operation id never reappears in the current session"
        )
        f.scope.cancel()
    }

    @Test
    fun `concurrent acknowledgment requests stay consistent`() = runTest {
        val f = fixture()
        f.board.publish("done", "concA", isError = false)
        val entry = f.board.next() ?: throw AssertionError("entry expected")
        val results = (1..4).map {
            Thread { f.board.acknowledge(entry.seq) }.also { it.start() }
        }
        results.forEach { it.join(10_000) }
        assertTrue(f.acks.isAcknowledged("concA"))
        assertEquals(0, f.board.entries.value.size)
        assertEquals(0, f.board.unacknowledgedBacklogSize(), "no acknowledged id lingers in any in-memory queue")
        f.scope.cancel()
    }

    @Test
    fun `publication during acknowledgment cannot resurrect an acknowledged id`() = runTest {
        val f = fixture()
        val ackGate = java.util.concurrent.CountDownLatch(1)
        val acks = f.acks
        val board = ResultDeliveryBoard(
            journal = f.journal,
            acks = acks,
            inbox = OpResultInbox(f.scope, maxEntries = 8),
            messageOf = { it.message },
            isErrorOf = { false },
        )
        board.publish("done", "race1", isError = false)
        val entry = board.next() ?: throw AssertionError("entry expected")
        val acker = Thread {
            ackGate.await()
            board.acknowledge(entry.seq)
        }
        acker.start()
        board.publish("other done", "race2", isError = false)
        ackGate.countDown()
        acker.join(10_000)
        assertTrue(acks.isAcknowledged("race1"))
        assertFalse(
            board.publish("done again", "race1", isError = false),
            "a republished result for an acknowledged id is rejected"
        )
        assertEquals(
            listOf("race2"),
            board.entries.value.mapNotNull { it.opId },
            "only the unacknowledged result remains"
        )
        f.scope.cancel()
    }

    @Test
    fun `more than sixty four results are drained in the same process and remain protected`() = runTest {
        val f = fixture(maxEntries = 8, pruneKeep = 20)
        repeat(80) { f.journal.addFinished("big${it.toString().padStart(3, '0')}", "done ${it.toString().padStart(3, '0')}") }
        val report = f.board.scanOnce()
        assertTrue(report.overflowRetained > 0, "the initial bounded page does not load every record into memory")
        f.board.prune()
        assertEquals(80, f.journal.ops().size, "prune never deletes unacknowledged results regardless of count")
        val delivered = LinkedHashSet<String>()
        var guard = 0
        while (f.board.next() != null && guard < 300) {
            guard++
            val entry = f.board.next() ?: break
            assertTrue(f.board.acknowledge(entry.seq))
            entry.opId?.let { assertTrue(delivered.add(it), "duplicate delivery: $it") }
        }
        assertEquals((0 until 80).map { "big${it.toString().padStart(3, '0')}" }.toSet(), delivered)
        f.board.prune()
        assertEquals(20, f.journal.ops().size, "acknowledged old records are pruned after all results are delivered")
        f.scope.cancel()
    }

    @Test
    fun `acknowledgment during a paused scan cannot be cleared by the stale scan snapshot`() = runTest {
        val backing = FileOpJournal(Files.createTempDirectory("scan-ack-race").toFile().resolve("ops").toPath())
        val enteredOps = java.util.concurrent.CountDownLatch(1)
        val continueOps = java.util.concurrent.CountDownLatch(1)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val gated = object : OpJournal by backing {
            override fun ops(): List<OpRecord> {
                if (calls.incrementAndGet() == 1) {
                    enteredOps.countDown()
                    check(continueOps.await(10, java.util.concurrent.TimeUnit.SECONDS))
                }
                return backing.ops()
            }
        }
        val f = fixture(journalOverride = gated)
        backing.startOp(
            OpRecord("race-ack", OpKind.COPY, OpState.RUNNING, emptyList(), "", System.currentTimeMillis()),
            listOf(OpItemRecord("race-ack", 0, OpItemKind.FILE, org.openfilemanager.core.ItemState.PENDING, "/a", "/b"))
        )
        backing.finishOp("race-ack", OpState.FINISHED, 1, 0, 0, "done")
        assertTrue(f.board.publish("done", "race-ack", false))
        val scan = Thread { f.board.scanOnce() }
        scan.start()
        assertTrue(enteredOps.await(10, java.util.concurrent.TimeUnit.SECONDS))
        val pending = f.board.next() ?: throw AssertionError("pre-published result expected")
        assertTrue(f.board.acknowledge(pending.seq))
        continueOps.countDown()
        scan.join(10_000)
        assertFalse(scan.isAlive)
        assertTrue(f.acks.isAcknowledged("race-ack"))
        assertFalse(f.board.entries.value.any { it.opId == "race-ack" })
        assertEquals(0, f.board.unacknowledgedBacklogSize())
        f.scope.cancel()
    }

    @Test
    fun `failed journal pruning never compacts acknowledgment ids even beyond 256`() = runTest {
        val backing = FileOpJournal(Files.createTempDirectory("ack-prune-fail").toFile().resolve("ops").toPath())
        repeat(300) { i ->
            val id = "ack${i.toString().padStart(3, '0')}"
            backing.startOp(
                OpRecord(id, OpKind.COPY, OpState.RUNNING, emptyList(), "", System.currentTimeMillis()),
                listOf(OpItemRecord(id, 0, OpItemKind.FILE, org.openfilemanager.core.ItemState.PENDING, "/a", "/b"))
            )
            backing.finishOp(id, OpState.FINISHED, 1, 0, 0, "done")
        }
        val failingJournal = object : OpJournal by backing {
            override fun prune(keep: Int, protectIds: Set<String>) {
                throw java.io.IOException("simulated journal prune failure")
            }
        }
        val f = fixture(journalOverride = failingJournal)
        f.board.scanOnce()
        val allIds = backing.ops().map { it.id }
        assertTrue(f.acks.acknowledgeAll(allIds))
        f.board.prune()
        assertEquals(300, f.acks.size(), "a failed prune cannot authorize acknowledgment compaction")
        f.scope.cancel()
    }

    @Test
    fun `acknowledged records beyond the retention window are pruned and pruning is idempotent`() = runTest {
        val f = fixture(pruneKeep = 5)
        repeat(12) { f.journal.addFinished("idem${it.twoDigits()}", "done ${it.twoDigits()}") }
        f.board.scanOnce()
        f.acks.acknowledgeAll((0 until 12).map { "idem${it.twoDigits()}" })
        f.board.prune()
        val afterFirst = f.journal.ops().size
        assertEquals(5, afterFirst, "acknowledged records are pruned down to the keep window")
        f.board.prune()
        assertEquals(5, f.journal.ops().size, "repeated pruning is idempotent")
        f.board.prune()
        assertEquals(5, f.journal.ops().size)
        f.scope.cancel()
    }

    @Test
    fun `an unreadable acknowledgement store prevents unsafe pruning`() = runTest {
        val f = fixture(pruneKeep = 3)
        repeat(6) { f.journal.addFinished("uack${it.twoDigits()}", "done ${it.twoDigits()}") }
        f.board.scanOnce()
        val protectedDir = f.root.resolve("protected-store")
        assertTrue(protectedDir.mkdirs())
        val ackFile = protectedDir.resolve("results-acked")
        ackFile.writeText("garbage!!")
        val unreadable = ResultAckStore(ackFile)
        val issues = ArrayList<String>()
        val board = ResultDeliveryBoard(
            journal = f.journal,
            acks = unreadable,
            inbox = OpResultInbox(f.scope, maxEntries = 8),
            messageOf = { it.message },
            isErrorOf = { false },
            onIssue = { message, _ -> issues.add(message) }
        )
        board.scanOnce()
        assertTrue(issues.isNotEmpty() || unreadable.loadState() is AckLoadOutcome.Failed)
        val before = f.journal.ops().size
        board.prune()
        assertEquals(before, f.journal.ops().size, "prune must not run when the acknowledgement store is unreadable")
        assertTrue(issues.any { it.contains("prune skipped") })
        f.scope.cancel()
    }

    @Test
    fun `a failed scan prevents pruning until a scan succeeds`() = runTest {
        var failScan = true
        val backing = FileOpJournal(Files.createTempDirectory("pscan").toFile().resolve("ops").toPath())
        repeat(4) { i ->
            OpJournalAddFinished(backing).add("ps${i.twoDigits()}", "done ${i.twoDigits()}")
        }
        val flaky = object : OpJournal by backing {
            override fun ops(): List<OpRecord> =
                if (failScan) throw java.io.IOException("scan unavailable") else backing.ops()
        }
        val root = Files.createTempDirectory("result-board").toFile()
        val scope = CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val issues = ArrayList<String>()
        val board = ResultDeliveryBoard(
            journal = flaky,
            acks = ResultAckStore(root.resolve("results-acked")),
            inbox = OpResultInbox(scope, maxEntries = 8),
            messageOf = { it.message },
            isErrorOf = { false },
            onIssue = { message, _ -> issues.add(message) }
        )
        board.prune()
        assertTrue(issues.any { it.contains("prune skipped") }, "a failed scan blocks pruning")
        assertEquals(4, backing.ops().size)
        issues.clear()
        failScan = false
        board.acknowledgeOpId("ps00")
        board.prune()
        assertFalse(issues.any { it.contains("prune skipped") }, "after a successful scan prune may proceed")
        assertEquals(4, backing.ops().size, "the three unacknowledged records stay protected")
        scope.cancel()
    }

    @Test
    fun `restart does not change which records are protected`() = runTest {
        val f = fixture(pruneKeep = 4)
        repeat(8) { f.journal.addFinished("keep${it.twoDigits()}", "done ${it.twoDigits()}") }
        f.board.scanOnce()
        val entry = f.board.next()
        assertNotNull(entry)
        assertTrue(f.board.acknowledge(entry.seq))
        val protectedBefore = f.journal.ops().map { it.id }.toSet()
        f.board.prune()
        val afterFirst = f.journal.ops().map { it.id }.toSet()
        val restarted = f.newBoard()
        restarted.scanOnce()
        restarted.prune()
        val afterRestart = f.journal.ops().map { it.id }.toSet()
        assertEquals(afterFirst, afterRestart, "protection is stable across a process restart")
        assertTrue(protectedBefore.containsAll(afterFirst))
        f.scope.cancel()
    }

    @Test
    fun `acknowledged bulk rename results are not replayed after restart`() = runTest {
        // Bulk-rename results are delivered synchronously by the UI and then
        // acknowledged (OpsCenter.acknowledgeDeliveredResult); the restart
        // scan must not replay them, while unacknowledged ones still surface
        // with a decodable typed message.
        val f = fixture()
        f.journal.addFinished("bulkA", OpMessage.BulkRename.encode())
        f.journal.addFinished("bulkB", "BULK_RENAME_ROLLED_BACK")
        assertTrue(f.acks.acknowledge("bulkA"))
        val restarted = f.newBoard()
        restarted.scanOnce()
        val replayed = restarted.entries.value.mapNotNull { it.opId }
        assertEquals(listOf("bulkB"), replayed, "only the unacknowledged bulk rename is replayed")
        assertEquals(
            OpMessage.BulkRenameRolledBack,
            OpMessage.decode(restarted.entries.value.first { it.opId == "bulkB" }.message),
            "the legacy raw journal string still decodes to the typed message"
        )
        f.scope.cancel()
    }

    private fun Int.twoDigits(): String = if (this < 10) "0$this" else this.toString()
}
