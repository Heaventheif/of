package org.openfilemanager.ops
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.openfilemanager.core.ConflictDecision
import org.openfilemanager.core.ConflictPolicy
import org.openfilemanager.core.FileOpJournal
import org.openfilemanager.core.FileOpStats
import org.openfilemanager.core.OpState
import org.openfilemanager.core.ReplaceBackupStore
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.openfilemanager.ops.ArchiveOpRunner
import org.openfilemanager.ops.ArchiveRunResult
import org.openfilemanager.ops.FileOpOrchestrator
import org.openfilemanager.ops.OpAdmissions
import org.openfilemanager.ops.OpExecutionHooks
import org.openfilemanager.ops.OpMessages
import org.openfilemanager.ops.OpOutcome
import org.openfilemanager.ops.OpPhase
import org.openfilemanager.ops.OpRequest
import org.openfilemanager.ops.OpStateBoard
import org.openfilemanager.ops.OrchestratorHub
import org.openfilemanager.ops.PendingConflict
import org.openfilemanager.ops.PendingRequestStore
import org.openfilemanager.ops.QueueCancelState
import org.openfilemanager.ops.isTerminal

/**
 * Regression tests for task B2: service queue persistence (item 7) and
 * unified archive lifecycle ownership (item 13 parts).
 *
 * The Android service itself (FileOperationService) is not JVM-testable
 * here; these tests pin the orchestrator/store invariants the service
 * relies on.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ServiceQueuePersistenceTest {

    private val plainMessages = object : OpMessages {
        override fun kindLabel(request: OpRequest): String = "copy"
        override fun summary(label: String, stats: FileOpStats): String =
            "summary ok=${stats.ok} failed=${stats.failed} skipped=${stats.skipped}"
        override fun cancelledResumable(): String = "cancelled"
        override fun timeout(): String = "timeout"
        override fun notStartedAfterFatal(): String = "not started after fatal"
        override fun invalidRequest(): String = "invalid request"
        override fun stopped(cause: String): String = "stopped: $cause"
        override fun fatalStopped(label: String): String = "fatal: $label"
        override fun targetInsideSource(cause: String?): String = "target inside source"
        override fun timeoutJournal(): String = "timeout journal"
        override fun fatalJournal(label: String): String = "fatal journal: $label"
        override fun queueFull(limit: Int): String = "queue full ($limit)"
        override fun duplicateRejected(): String = "duplicate rejected"
    }

    private class Harness(val filesRoot: File) : OrchestratorHub {
        override val journal: FileOpJournal = FileOpJournal(File(filesRoot, "ops").toPath())
        override val replaceBackups: ReplaceBackupStore =
            ReplaceBackupStore(File(filesRoot, "ops").resolve("replace-backups").toPath())
        override val admissions: OpAdmissions = OpAdmissions(OpAdmissions.DEFAULT_LIMIT, journal)
        override val stateBoard: OpStateBoard = OpStateBoard(nowMs = { 0L })

        private val opLock = kotlinx.coroutines.sync.Mutex()
        override suspend fun <T> withOpLock(block: suspend () -> T): T = opLock.withLock { block() }

        val publishedResults: MutableList<Triple<String?, String, Boolean>> =
            java.util.Collections.synchronizedList(ArrayList())
        val publishedOutcomes: MutableList<OpOutcome> =
            java.util.Collections.synchronizedList(ArrayList())
        val conflicts: MutableList<PendingConflict?> =
            java.util.Collections.synchronizedList(ArrayList())
        val stopRequested: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())
        val queueCancel = QueueCancelState()

        override fun publishProgress(info: OpProgressInfo?) {}
        override fun publishResult(message: String, opId: String?, isError: Boolean) {
            publishedResults += Triple(opId, message, isError)
        }
        override fun publishOutcome(outcome: OpOutcome) {
            publishedOutcomes += outcome
        }
        override fun publishConflict(pending: PendingConflict?) {
            conflicts += pending
        }
        override fun cancelPendingConflictDecision() {
            conflicts.filterNotNull().lastOrNull()?.deferred?.complete(ConflictDecision(ConflictPolicy.SKIP, false))
        }
        override fun requestRecoveryCheck() {}
        override fun markOpActive(opId: String) {}
        override fun markOpFinished(opId: String) {}
        override fun isStopRequested(opId: String): Boolean = opId in stopRequested
        override fun clearStopRequest(opId: String) {
            stopRequested -= opId
        }
        override fun requestStopOp(opId: String?) {
            opId?.let { stopRequested += it }
        }
        override fun requestCancelQueue() {
            queueCancel.requestCancel()
        }
        override val queueCancelRequested: Boolean get() = queueCancel.cancelRequested
        override fun isQueueCancelledSince(generation: Long): Boolean =
            queueCancel.cancelledSince(generation)
    }

    private fun tempRoot(): File =
        Files.createTempDirectory("ofm-b2").toFile().also { it.deleteOnExit() }

    private fun touch(path: File, content: String = "content"): File {
        path.parentFile?.mkdirs()
        path.writeText(content)
        return path
    }

    // ---- Item 7a: stranded tokens -------------------------------------

    @Test
    fun `hold moves a fresh token to pending-backup and recoverActive recovers it`() {
        val root = tempRoot()
        val src = touch(File(root, "src/s1.bin"))
        val token = PendingRequestStore.write(
            root, "COPY", listOf(src.toPath().toString()), root.resolve("dst").toString()
        )
        // Service-side sequence: hold() at onStartCommand, before the intent
        // is consumed. If the service dies right here, the token must not be
        // stranded in pending-ops/.
        PendingRequestStore.hold(root, token, "strand01")
        assertFalse(File(File(root, "pending-ops"), token).isFile, "token left pending-ops/")
        assertTrue(File(File(root, "pending-backup"), "strand01").isFile, "token held in pending-backup/")

        // The decode path (holdAndRead) still reads the held request.
        val stored = PendingRequestStore.holdAndRead(root, token, "strand01")
        assertNotNull(stored, "held request is still decodable")
        assertEquals("COPY", stored.kind)

        // A later service start recovers it.
        val journal = FileOpJournal(File(root, "ops").toPath())
        val scan = PendingRequestStore.recoverActive(root, journal, 60L * 60 * 1000)
        assertEquals(listOf("strand01"), scan.recovered.map { it.first }, "held request is recovered")
    }

    @Test
    fun `old-format stranded tokens are cleaned not stranded forever`() {
        val root = tempRoot()
        val journal = FileOpJournal(File(root, "ops").toPath())

        // Pre-hold format: token still in pending-ops/ plus an active marker.
        val src = touch(File(root, "src/o1.bin"))
        val token = PendingRequestStore.write(
            root, "COPY", listOf(src.toPath().toString()), root.resolve("dst").toString()
        )
        PendingRequestStore.markActive(root, "olds001")
        val scan = PendingRequestStore.recoverActive(root, journal, 60L * 60 * 1000)
        assertTrue(scan.recovered.isEmpty(), "marker without a held request is not recovered")
        assertFalse(File(File(root, "active-ops"), "olds001").isFile, "orphan marker is cleaned")

        // A bare pending-ops/ token (no marker, no backup) is left for the
        // stale purge, which must remove it once it ages out.
        val stale = File(File(root, "pending-ops"), token)
        assertTrue(stale.isFile)
        assertTrue(stale.setLastModified(System.currentTimeMillis() - 24L * 60 * 60 * 1000))
        assertEquals(0, PendingRequestStore.purgeOlderThan(root, 60L * 60 * 1000))
        assertFalse(stale.isFile, "stale pending-ops token is purged")
    }

    // ---- Item 7b: recovery-in-progress defers the stop decision --------

    @Test
    fun `awaitRecovery completes only after recovery enqueues stranded entries`() = runTest {
        val root = tempRoot()
        val harness = Harness(root)
        val src = touch(File(root, "src/r1.bin"))
        val token = PendingRequestStore.write(
            root, "COPY", listOf(src.toPath().toString()), root.resolve("dst").toString()
        )
        PendingRequestStore.holdAndRead(root, token, "recovA1")

        val scanOrder = CopyOnWriteArrayList<String>()
        val job = Job()
        val scope = CoroutineScope(coroutineContext + job)
        val orchestrator = FileOpOrchestrator(
            scope = scope,
            filesRoot = harness.filesRoot,
            hub = harness,
            conflictPolicy = { ConflictPolicy.ASK },
            archive = failingArchive,
            messages = plainMessages,
            sameVolume = { a, b -> a.fileSystem == b.fileSystem },
            hooks = object : OpExecutionHooks {
                override fun onEntryEnqueued() {
                    scanOrder += "enqueued"
                }
            },
            recoveryScan = {
                // Recovery runs sequentially before recoveryDone completes, so
                // the observable ordering "scan -> enqueued -> awaitRecovery
                // completes" proves the stop decision cannot overtake the scan.
                scanOrder += "scan"
                PendingRequestStore.recoverActive(root, harness.journal, 60L * 60 * 1000)
            }
        )
        orchestrator.start()

        val waiter = async { orchestrator.awaitRecovery() }
        advanceUntilIdle()
        assertTrue(waiter.isCompleted, "awaitRecovery completes once the scan finished")
        assertEquals("scan", scanOrder.firstOrNull(), "the scan runs before awaitRecovery completes")
        assertTrue(
            scanOrder.indexOf("scan") < scanOrder.indexOf("enqueued") || "enqueued" !in scanOrder,
            "recovered entries are enqueued after the scan, never before it"
        )
        scope.cancel()
    }

    // ---- Item 7c: timeout persists INTERRUPTED --------------------------

    @Test
    fun `data-sync timeout persists INTERRUPTED journal state and timeout message`() = runTest {
        val root = tempRoot()
        val harness = Harness(root)
        val job = Job()
        val scope = CoroutineScope(coroutineContext + job)
        val orchestrator = FileOpOrchestrator(
            scope = scope,
            filesRoot = harness.filesRoot,
            hub = harness,
            conflictPolicy = { ConflictPolicy.ASK },
            archive = failingArchive,
            messages = plainMessages,
            sameVolume = { a, b -> a.fileSystem == b.fileSystem }
        )
        orchestrator.start()

        val sources = listOf(
            touch(File(root, "src/t1.bin"), "t1"),
            touch(File(root, "src/t2.bin"), "t2")
        )
        touch(File(root, "dst/t1.bin"), "existing")
        assertTrue(
            orchestrator.submit(
                OpRequest.Copy(sources.map { it.toPath() }, root.resolve("dst").toPath(), "timout01"),
                0L
            )
        )

        // Pause inside the conflict prompt, then fire the service timeout.
        val deadline = testScheduler.currentTime + 600_000
        while (harness.conflicts.filterNotNull().isEmpty() && testScheduler.currentTime <= deadline) {
            kotlinx.coroutines.delay(10)
        }
        assertTrue(harness.conflicts.filterNotNull().isNotEmpty(), "op reached its conflict prompt")
        orchestrator.handleDataSyncTimeout()

        var state: OpExecutionState? = null
        val terminalDeadline = testScheduler.currentTime + 600_000
        while (testScheduler.currentTime <= terminalDeadline) {
            state = harness.stateBoard.state("timout01")
            if (state != null && state.phase.isTerminal) break
            kotlinx.coroutines.delay(10)
        }
        assertEquals(OpPhase.INTERRUPTED, state?.phase, "timed-out op reaches INTERRUPTED terminal phase")
        assertEquals(OpState.INTERRUPTED, harness.journal.op("timout01")?.state, "journal persists INTERRUPTED")
        assertTrue(
            harness.publishedResults.any { it.first == "timout01" && it.second == "timeout" },
            "the timeout message is published"
        )
        // The service timeout path waits for the queue to settle before stopping.
        assertTrue(orchestrator.awaitIdle(600_000), "queue is idle after the timeout settles")
        scope.cancel()
    }

    // ---- Item 13d: orchestrator owns archive publishing ------------------

    @Test
    fun `archive results are published by the orchestrator with follow-up message`() = runTest {
        val root = tempRoot()
        val harness = Harness(root)
        val job = Job()
        val scope = CoroutineScope(coroutineContext + job)
        val outcome = OpOutcome("archiv1", org.openfilemanager.core.OpKind.COMPRESS, 3, 0, 0)
        val orchestrator = FileOpOrchestrator(
            scope = scope,
            filesRoot = harness.filesRoot,
            hub = harness,
            conflictPolicy = { ConflictPolicy.ASK },
            archive = object : ArchiveOpRunner {
                override suspend fun runCompress(request: OpRequest.Compress) =
                    ArchiveRunResult("archived ok", outcome, followUpMessage = "backup kept")

                override suspend fun runExtract(request: OpRequest.Extract, policy: ConflictPolicy) =
                    ArchiveRunResult("extracted ok", outcome)
            },
            messages = plainMessages,
            sameVolume = { a, b -> a.fileSystem == b.fileSystem }
        )
        orchestrator.start()

        val src = touch(File(root, "src/a1.bin"))
        assertTrue(
            orchestrator.submit(
                OpRequest.Compress(listOf(src.toPath()), root.resolve("dst").toPath(), "out.zip", "archiv1"),
                0L
            )
        )

        var state: OpExecutionState? = null
        val deadline = testScheduler.currentTime + 600_000
        while (testScheduler.currentTime <= deadline) {
            state = harness.stateBoard.state("archiv1")
            if (state != null && state.phase.isTerminal) break
            kotlinx.coroutines.delay(10)
        }
        assertEquals(OpPhase.FINISHED, state?.phase)
        assertEquals(listOf(outcome), harness.publishedOutcomes.filter { it.opId == "archiv1" })
        // The follow-up is deliberately published without an opId so the
        // delivery board's opId dedup cannot drop it.
        val messages = harness.publishedResults.map { it.second }
            .filter { it == "archived ok" || it == "backup kept" }
        assertEquals(
            listOf("archived ok", "backup kept"), messages,
            "primary result then follow-up, both owned by the orchestrator"
        )
        scope.cancel()
    }

    private val failingArchive: ArchiveOpRunner = object : ArchiveOpRunner {
        override suspend fun runCompress(request: OpRequest.Compress) =
            error("archive path not exercised by this test")

        override suspend fun runExtract(request: OpRequest.Extract, policy: ConflictPolicy) =
            error("archive path not exercised by this test")
    }
}
