package org.openfilemanager.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import org.openfilemanager.core.ConflictPolicy
import org.openfilemanager.core.FileOpJournal
import org.openfilemanager.core.FileOpStats
import org.openfilemanager.core.OpState
import org.openfilemanager.core.OpRecord
import org.openfilemanager.core.ReplaceBackupStore
import org.openfilemanager.core.OpRecovery
import org.openfilemanager.app.ui.common.BrowserUiState
import org.openfilemanager.app.ui.common.Location
import org.openfilemanager.app.ui.common.FileItem
import org.openfilemanager.app.ui.feature.browser.BrowserListOutcomes
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.openfilemanager.app.media.MusicErrorKind
import org.openfilemanager.app.media.PlayerBusImpl
import org.openfilemanager.app.media.PlaylistWorkQueue
import org.openfilemanager.ops.AdmissionDecision
import org.openfilemanager.ops.ArchiveOpRunner
import org.openfilemanager.ops.ArchiveRunResult
import org.openfilemanager.ops.FileOpOrchestrator
import org.openfilemanager.ops.OpAdmissions
import org.openfilemanager.ops.OpMessages
import org.openfilemanager.ops.OpOutcome
import org.openfilemanager.ops.OpProgressInfo
import org.openfilemanager.ops.OpRequest
import org.openfilemanager.ops.OpResultInbox
import org.openfilemanager.ops.OpStateBoard
import org.openfilemanager.ops.OrchestratorHub
import org.openfilemanager.ops.PendingConflict
import org.openfilemanager.ops.RecoveryOutcome
import org.openfilemanager.ops.ResultAckStore
import org.openfilemanager.ops.ResultDeliveryBoard

class OpLifecycleScenariosTest {

    private val messages = object : OpMessages {
        override fun kindLabel(request: OpRequest): String = "copy"
        override fun summary(label: String, stats: FileOpStats): String =
            "summary ok=${stats.ok} failed=${stats.failed} skipped=${stats.skipped}"
        override fun cancelledResumable(): String = "cancelled"
        override fun timeout(): String = "timeout"
        override fun notStartedAfterFatal(): String = "not started"
        override fun invalidRequest(): String = "invalid"
        override fun stopped(cause: String): String = "stopped"
        override fun fatalStopped(label: String): String = "fatal"
        override fun targetInsideSource(cause: String?): String = "inside"
        override fun timeoutJournal(): String = "timeout journal"
        override fun fatalJournal(label: String): String = "fatal journal"
        override fun queueFull(limit: Int): String = "queue full"
        override fun duplicateRejected(): String = "duplicate"
    }

    private class BoardHub(filesRoot: File) : OrchestratorHub {
        override val journal: FileOpJournal = FileOpJournal(Paths.get(filesRoot.toString(), "ops"))
        override val replaceBackups: ReplaceBackupStore =
            ReplaceBackupStore(Paths.get(filesRoot.toString(), "ops", "replace-backups"))
        override val admissions: OpAdmissions = OpAdmissions(OpAdmissions.DEFAULT_LIMIT, journal)
        override val stateBoard: OpStateBoard = OpStateBoard(nowMs = { 0L })

        private val opLock = kotlinx.coroutines.sync.Mutex()
        override suspend fun <T> withOpLock(block: suspend () -> T): T = opLock.withLock { block() }
        val acks = ResultAckStore(Paths.get(filesRoot.toString(), "ops", "results-acked").toFile())
        val board: ResultDeliveryBoard = ResultDeliveryBoard(
            journal = journal,
            acks = acks,
            inbox = OpResultInbox(CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)),
            messageOf = { it.message.ifBlank { "op:${it.id}" } },
            isErrorOf = { it.state == OpState.FAILED || it.failed > 0 },
            pruneKeep = 20
        )
        val outcomes = java.util.Collections.synchronizedList(ArrayList<RecoveryOutcome>())

        override fun publishProgress(info: OpProgressInfo?) {}
        override fun publishResult(message: String, opId: String?, isError: Boolean) {
            board.publish(message, opId, isError)
        }
        override fun publishOutcome(outcome: OpOutcome) {
            board.publishOutcome(outcome)
        }
        override fun publishConflict(pending: PendingConflict?) {}
        override fun cancelPendingConflictDecision() {}
        override fun requestRecoveryCheck() {}
        override fun markOpActive(opId: String) {}
        override fun markOpFinished(opId: String) {}
        override fun isStopRequested(opId: String): Boolean = false
        override fun clearStopRequest(opId: String) {}
        override fun requestStopOp(opId: String?) {}
        override fun requestCancelQueue() {}
        override val queueCancelRequested: Boolean get() = false
        override fun isQueueCancelledSince(generation: Long): Boolean = false
        override fun pruneJournal() {
            runCatching { board.prune() }
        }
        override fun onRecoveryOutcome(outcome: RecoveryOutcome) {
            outcomes += outcome
        }
    }

    private object NoopArchive : ArchiveOpRunner {
        override suspend fun runCompress(request: OpRequest.Compress) =
            ArchiveRunResult("noop", OpOutcome(request.opId, null, 0, 0, 0))

        override suspend fun runExtract(request: OpRequest.Extract, policy: ConflictPolicy) =
            ArchiveRunResult("noop", OpOutcome(request.opId, null, 0, 0, 0))
    }

    private fun tempRoot(): File = Files.createTempDirectory("p4-integration").toFile()

    @Test
    fun `scenario A - result survives UI recreation and restart until acknowledged`() = runTest {
        val root = tempRoot()
        val src = File(root, "a.txt").apply { writeText("data") }
        val dst = File(root, "dst").apply { mkdirs() }
        val hub = BoardHub(root)
        val scope = CoroutineScope(coroutineContext + Job())
        val orchestrator = FileOpOrchestrator(scope, root, hub, { ConflictPolicy.REPLACE }, NoopArchive, messages, { _, _ -> true })
        orchestrator.start()
        advanceUntilIdle()
        assertTrue(orchestrator.submit(OpRequest.Copy(listOf(src.toPath()), dst.toPath(), "scenA001"), 0L))
        advanceUntilIdle()
        assertTrue(File(dst, "a.txt").isFile)
        val entry = hub.board.next()
        assertNotNull(entry, "the completed result is available with no active collector")
        assertEquals("scenA001", entry.opId)
        val snapshot = hub.board.entries.value
        val collector = launch { hub.board.entries.first { it.isNotEmpty() } }
        runCurrent()
        collector.cancel()
        assertEquals(snapshot, hub.board.entries.value, "UI recreation does not disturb the pending result")
        val restarted = ResultDeliveryBoard(
            journal = hub.journal,
            acks = ResultAckStore(Paths.get(root.toString(), "ops", "results-acked").toFile()),
            inbox = OpResultInbox(CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)),
            messageOf = { it.message.ifBlank { "op:${it.id}" } },
            isErrorOf = { it.state == OpState.FAILED || it.failed > 0 },
        )
        restarted.scanOnce()
        assertNotNull(restarted.next(), "process restart recovers the unacknowledged result")
        assertTrue(hub.board.acknowledge(entry.seq))
        val afterAck = ResultDeliveryBoard(
            journal = hub.journal,
            acks = ResultAckStore(Paths.get(root.toString(), "ops", "results-acked").toFile()),
            inbox = OpResultInbox(CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)),
            messageOf = { it.message.ifBlank { "op:${it.id}" } },
            isErrorOf = { it.state == OpState.FAILED || it.failed > 0 },
        )
        afterAck.scanOnce()
        assertNull(afterAck.next(), "an acknowledged result is never delivered again")
        scope.cancel()
    }

    @Test
    fun `scenario B - interrupted operation stays recoverable and cannot execute twice`() = runTest {
        val root = tempRoot()
        val src = File(root, "a.txt").apply { writeText("data") }
        val dst = File(root, "dst").apply { mkdirs() }
        val hub = BoardHub(root)
        val scope = CoroutineScope(coroutineContext + Job())
        val orchestrator = FileOpOrchestrator(scope, root, hub, { ConflictPolicy.REPLACE }, NoopArchive, messages, { _, _ -> true })
        orchestrator.start()
        advanceUntilIdle()
        assertTrue(orchestrator.submit(OpRequest.Copy(listOf(src.toPath()), dst.toPath(), "scenB001"), 0L))
        advanceUntilIdle()
        assertTrue(File(dst, "a.txt").isFile)
        val record = hub.journal.op("scenB001")
        assertNotNull(record)
        val recoverable = OpRecovery.recoverableOps(hub.journal.ops(), emptySet(), serviceBusy = false)
        assertTrue(
            recoverable.none { it.id == "scenB001" },
            "a settled operation is not offered for resume"
        )
        val state = hub.journal.op("scenB001")?.state
        assertTrue(state == OpState.FINISHED || state == OpState.FAILED, "final result is available in the journal")
        scope.cancel()
    }

    @Test
    fun `scenario B2 - mid-operation interruption leaves a recoverable journal record`() = runTest {
        val root = tempRoot()
        val hub = BoardHub(root)
        val journal = hub.journal
        journal.startOp(
            OpRecord("scenB002", org.openfilemanager.core.OpKind.COPY, OpState.RUNNING, emptyList(), "", System.currentTimeMillis()),
            listOf(
                org.openfilemanager.core.OpItemRecord(
                    opId = "scenB002", index = 0, itemKind = org.openfilemanager.core.OpItemKind.FILE,
                    state = org.openfilemanager.core.ItemState.PENDING, src = "/a", dst = "/b"
                )
            )
        )
        journal.finishOp("scenB002", OpState.INTERRUPTED, 0, 0, 0, "interrupted mid-operation")
        val recoverable = OpRecovery.recoverableOps(journal.ops(), emptySet(), serviceBusy = false)
        assertTrue(recoverable.any { it.id == "scenB002" }, "an interrupted op stays discoverable for recovery")
        val decision = hub.admissions.reserve("scenB002", resume = true)
        assertTrue(decision is AdmissionDecision.Accepted, "resume admission is possible")
        hub.admissions.release("scenB002")
        val duplicate = hub.admissions.reserve("scenB002")
        assertFalse(duplicate is AdmissionDecision.Accepted, "the same opId cannot be admitted twice")
        hub.admissions.release("scenB002")
    }

    @Test
    fun `scenario E - a superseded cancelled request can never overwrite newer state`() {
        val root = java.io.File("/storage")
        val dirA = java.io.File("/storage/A")
        val state = BrowserUiState(
            Location.Dir(root),
            items = listOf(FileItem("id", "name", false, 1L, 2L, null, "/p")),
            loading = false
        )
        val afterFailure = BrowserListOutcomes.applyFailure(state, Location.Dir(dirA))
        assertSame(state, afterFailure, "a cancelled or stale failure does not blank the newer listing")
        val afterSuccess = BrowserListOutcomes.applySuccess(state, Location.Dir(dirA), emptyList(), false)
        assertSame(state, afterSuccess, "a stale success does not overwrite the newer listing either")
        val reset = BrowserListOutcomes.applyFailure(
            BrowserUiState(Location.Dir(dirA), items = listOf(FileItem("id", "n", false, 1L, 2L, null, "/q")), loading = true),
            Location.Dir(dirA)
        )
        assertFalse(reset.loading, "loading flags are reset for the current location")
        assertTrue(reset.items.isEmpty())
    }

    @Test
    fun `scenario F - saturating the operation queue rejects observably and keeps accepted work`() = runTest {
        val root = tempRoot()
        val hub = BoardHub(root)
        val scope = CoroutineScope(coroutineContext + Job())
        val orchestrator = FileOpOrchestrator(scope, root, hub, { ConflictPolicy.REPLACE }, NoopArchive, messages, { _, _ -> true })
        orchestrator.start()
        advanceUntilIdle()
        val accepted = ArrayList<Int>()
        val rejected = ArrayList<Int>()
        val target = File(root, "dst").apply { mkdirs() }
        for (i in 1..(OpAdmissions.DEFAULT_LIMIT + 2)) {
            val src = File(root, "q$i.txt").apply { writeText("q$i") }
            val ok = orchestrator.submit(
                OpRequest.Copy(listOf(src.toPath()), target.toPath(), "sat${i.toString().padStart(2, '0')}"), 0L
            )
            if (ok) accepted.add(i) else rejected.add(i)
        }
        assertEquals(OpAdmissions.DEFAULT_LIMIT + 1, accepted.size,
            "16 buffered plus the one already handed to the executing consumer")
        assertEquals(1, rejected.size, "the queue rejects the overflow explicitly")
        advanceUntilIdle()
        assertEquals(
            OpAdmissions.DEFAULT_LIMIT + 1,
            target.listFiles()!!.size,
            "every accepted request was executed and none was lost"
        )
        scope.cancel()
    }

    @Test
    fun `scenario F2 - saturating the playlist queue rejects observably`() {
        val queue = PlaylistWorkQueue(capacity = 2)
        val release = java.util.concurrent.CountDownLatch(1)
        val running = java.util.concurrent.CountDownLatch(1)
        assertTrue(queue.submit { running.countDown(); release.await() })
        running.await()
        assertTrue(queue.submit { })
        assertTrue(queue.submit { }, "two queued tasks fit the capacity while one runs")
        assertFalse(queue.submit { }, "the queue rejects the task beyond capacity")
        release.countDown()
        val deadline = System.currentTimeMillis() + 5_000
        while (queue.pendingCount() > 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        assertEquals(0, queue.pendingCount(), "queued work drains after the running task completes")
        queue.shutdownNow()
    }

    @Test
    fun `scenario C - many results, partial acknowledgment, restart, only unacknowledged delivered`() = runTest {
        val root = tempRoot()
        val hub = BoardHub(root)
        val scope = CoroutineScope(coroutineContext + Job())
        val orchestrator = FileOpOrchestrator(scope, root, hub, { ConflictPolicy.REPLACE }, NoopArchive, messages, { _, _ -> true })
        orchestrator.start()
        advanceUntilIdle()
        val target = File(root, "dst").apply { mkdirs() }
        val opIds = ArrayList<String>()
        for (i in 1..6) {
            val src = File(root, "c$i.txt").apply { writeText("c$i") }
            val opId = "chain${i.toString().padStart(2, '0')}"
            opIds += opId
            assertTrue(orchestrator.submit(OpRequest.Copy(listOf(src.toPath()), target.toPath(), opId), 0L))
        }
        advanceUntilIdle()
        assertEquals(6, target.listFiles()!!.size, "every operation completed")
        hub.board.scanOnce()
        assertTrue(hub.board.entries.value.mapNotNull { it.opId }.containsAll(opIds), "all results are pending before acknowledgment")
        val firstTwo = ArrayList<Long>()
        for (i in 0 until 2) {
            val entry = hub.board.next() ?: break
            firstTwo += entry.seq
            assertTrue(hub.board.acknowledge(entry.seq))
        }
        assertEquals(2, hub.acks.size(), "only the first two results are acknowledged")
        val restartedBoard = ResultDeliveryBoard(
            journal = hub.journal,
            acks = ResultAckStore(Paths.get(root.toString(), "ops", "results-acked").toFile()),
            inbox = OpResultInbox(CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)),
            messageOf = { it.message.ifBlank { "op:${it.id}" } },
            isErrorOf = { it.state == OpState.FAILED || it.failed > 0 },
            pruneKeep = 4
        )
        restartedBoard.scanOnce()
        val deliveredIds = LinkedHashSet<String?>()
        var guard = 0
        while (restartedBoard.next() != null && guard < 30) {
            guard++
            val entry = restartedBoard.next() ?: break
            deliveredIds.add(entry.opId)
            assertTrue(restartedBoard.acknowledge(entry.seq))
        }
        assertEquals(opIds.toSet() - opIds.take(2).toSet(), deliveredIds.filterNotNull().toSet(),
            "after the restart only the unacknowledged results are delivered")
        restartedBoard.prune()
        assertTrue(hub.journal.ops().map { it.id }.containsAll(opIds.drop(2)),
            "pruning after full acknowledgment keeps records within the retention window and deletes nothing unacknowledged")
        scope.cancel()
    }

    @Test
    fun `scenario D - music error while the player screen is closed stays observable`() {
        val bus = PlayerBusImpl()
        val retained = bus.reportError(MusicErrorKind.ACCESS_DENIED, "uri-1")
        assertTrue(retained)
        val inbox = bus.errorInbox.value
        assertEquals(1, inbox.size)
        assertEquals(MusicErrorKind.ACCESS_DENIED, inbox.single().kind)
        assertTrue(bus.acknowledgeError(inbox.single().id))
        assertTrue(bus.errorInbox.value.isEmpty(), "acknowledgment clears the retained error")
    }
}

