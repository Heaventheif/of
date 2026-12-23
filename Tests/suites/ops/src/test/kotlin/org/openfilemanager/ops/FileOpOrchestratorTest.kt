package org.openfilemanager.ops
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.TestScope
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.openfilemanager.ops.AdmissionDecision
import org.openfilemanager.ops.ArchiveOpRunner
import org.openfilemanager.ops.FileOpOrchestrator
import org.openfilemanager.ops.OpAdmissions
import org.openfilemanager.ops.OpExecutionState
import org.openfilemanager.ops.OpMessages
import org.openfilemanager.ops.OpOutcome
import org.openfilemanager.ops.OpPhase
import org.openfilemanager.ops.OpProgressInfo
import org.openfilemanager.ops.OpRequest
import org.openfilemanager.ops.OpStateBoard
import org.openfilemanager.ops.OrchestratorHub
import org.openfilemanager.ops.PendingConflict
import org.openfilemanager.ops.PendingRequestStore
import org.openfilemanager.ops.QueueCancelState
import org.openfilemanager.ops.isTerminal

@OptIn(ExperimentalCoroutinesApi::class)
class FileOpOrchestratorTest {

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

    private class TestHarness(val filesRoot: File) : OrchestratorHub {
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
        val publishedProgress: MutableList<OpProgressInfo?> =
            java.util.Collections.synchronizedList(ArrayList())
        val publicationOrder: MutableList<String> =
            java.util.Collections.synchronizedList(ArrayList())
        val conflicts: MutableList<PendingConflict?> =
            java.util.Collections.synchronizedList(ArrayList())
        val stopRequested: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())
        val queueCancel = QueueCancelState()
        val activeOps: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())
        val recoveryChecks = java.util.concurrent.atomic.AtomicInteger(0)

        override fun publishProgress(info: OpProgressInfo?) {
            publishedProgress += info
        }

        override fun publishResult(message: String, opId: String?, isError: Boolean) {
            publicationOrder += "result:${opId.orEmpty()}"
            publishedResults += Triple(opId, message, isError)
        }

        override fun publishOutcome(outcome: OpOutcome) {
            publicationOrder += "outcome:${outcome.opId.orEmpty()}"
            publishedOutcomes += outcome
        }

        override fun publishConflict(pending: PendingConflict?) {
            conflicts += pending
        }

        override fun cancelPendingConflictDecision() {
            conflicts.filterNotNull().lastOrNull()?.deferred?.complete(ConflictDecision(ConflictPolicy.SKIP, false))
        }

        override fun requestRecoveryCheck() {
            recoveryChecks.incrementAndGet()
        }

        override fun markOpActive(opId: String) {
            activeOps += opId
        }

        override fun markOpFinished(opId: String) {
            activeOps -= opId
        }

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

        fun outcomesOf(opId: String): List<OpOutcome> = publishedOutcomes.filter { it.opId == opId }

        fun resultsOf(opId: String): List<Triple<String?, String, Boolean>> =
            publishedResults.filter { it.first == opId }
    }

    private fun tempRoot(): File =
        Files.createTempDirectory("ofm-orchestrator").toFile().also { it.deleteOnExit() }

    private fun touch(path: File, content: String = "content"): File {
        path.parentFile?.mkdirs()
        path.writeText(content)
        return path
    }

    private fun TestScope.launchOrchestrator(
        harness: TestHarness,
        capacity: Int = OpAdmissions.DEFAULT_LIMIT,
        conflictPolicy: ConflictPolicy = ConflictPolicy.ASK
    ): Pair<FileOpOrchestrator, CoroutineScope> {
        val job = Job()
        val scope = CoroutineScope(coroutineContext + job)
        val orchestrator = FileOpOrchestrator(
            scope = scope,
            filesRoot = harness.filesRoot,
            hub = harness,
            conflictPolicy = { conflictPolicy },
            archive = object : ArchiveOpRunner {
                override suspend fun runCompress(request: OpRequest.Compress) =
                    error("archive path not exercised by this suite")

                override suspend fun runExtract(request: OpRequest.Extract, policy: ConflictPolicy) =
                    error("archive path not exercised by this suite")
            },
            messages = plainMessages,
            sameVolume = { a, b -> a.fileSystem == b.fileSystem },
            config = OpQueueConfig(queueCapacity = capacity),
            nowMs = { testScheduler.currentTime }
        )
        orchestrator.start()
        return orchestrator to scope
    }

    private suspend fun TestScope.awaitTerminal(harness: TestHarness, opId: String): OpExecutionState {
        val deadline = testScheduler.currentTime + 600_000
        while (true) {
            val state = harness.stateBoard.state(opId)
            if (state != null && state.phase.isTerminal) return state
            if (testScheduler.currentTime > deadline) {
                throw AssertionError(
                    "op $opId never became terminal, board=${harness.stateBoard.states.value}"
                )
            }
            kotlinx.coroutines.delay(10)
        }
    }

    private suspend fun TestScope.awaitConflictN(harness: TestHarness, n: Int): PendingConflict {
        val deadline = testScheduler.currentTime + 600_000
        while (true) {
            val published = harness.conflicts.filterNotNull()
            if (published.size >= n) return published[n - 1]
            if (testScheduler.currentTime > deadline) {
                throw AssertionError("conflict #$n was never published, got ${published.size}")
            }
            kotlinx.coroutines.delay(10)
        }
    }

    private fun copyRequest(src: File, targetDir: File, opId: String): OpRequest.Copy =
        OpRequest.Copy(listOf(src.toPath()), targetDir.toPath(), opId)

    private fun copyManyRequest(sources: List<File>, targetDir: File, opId: String): OpRequest.Copy =
        OpRequest.Copy(sources.map { it.toPath() }, targetDir.toPath(), opId)

    @Test
    fun `single producer submissions complete in FIFO order`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val (orchestrator, scope) = launchOrchestrator(harness)

        val sources = (1..10).map { touch(File(root, "src/file$it.bin"), "data$it") }
        val opIds = sources.map { "fifo${it.nameWithoutExtension.removePrefix("file")}" }
        sources.indices.forEach { i ->
            assertTrue(orchestrator.submit(copyRequest(sources[i], root.resolve("dst"), opIds[i]), 0L))
        }

        opIds.forEach { awaitTerminal(harness, it) }
        val completionOrder = harness.publishedOutcomes.mapNotNull { it.opId }
        assertEquals(opIds, completionOrder, "ops must settle exactly in FIFO submission order")
        opIds.forEach { opId ->
            assertEquals(listOf(1), harness.outcomesOf(opId).map { it.ok }, "op $opId executed once")
        }
        assertEquals(0, harness.admissions.size())
        scope.cancel()
    }

    @Test
    fun `journal is pruned to the retention limit after ops settle`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val (orchestrator, scope) = launchOrchestrator(harness)
        val ids = (0..24).map { "prune$it" }
        ids.forEach { id ->
            val src = touch(File(root, "src/$id.bin"), "data$id")
            assertTrue(orchestrator.submit(copyRequest(src, root.resolve("dst"), id), 0L))
            awaitTerminal(harness, id)
        }
        val opLogs = File(root, "ops").listFiles { f -> f.name.startsWith("op-") && f.name.endsWith(".log") }
        assertTrue(opLogs != null && opLogs.size <= 20, "journal must stay bounded, found ${opLogs?.size} op logs")
        scope.cancel()
    }

    @Test
    fun `concurrent submissions from multiple threads each execute exactly once`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val scope = CoroutineScope(Dispatchers.IO + Job())
        val orchestrator = FileOpOrchestrator(
            scope = scope,
            filesRoot = harness.filesRoot,
            hub = harness,
            conflictPolicy = { ConflictPolicy.ASK },
            archive = object : ArchiveOpRunner {
                override suspend fun runCompress(request: OpRequest.Compress) =
                    error("archive path not exercised by this suite")

                override suspend fun runExtract(request: OpRequest.Extract, policy: ConflictPolicy) =
                    error("archive path not exercised by this suite")
            },
            messages = plainMessages,
            sameVolume = { a, b -> a.fileSystem == b.fileSystem },
            // Capacity above the 40 submissions below: this test pins
            // exactly-once execution, not queue-full rejection (which races
            // executor drain speed on slow machines).
            config = OpQueueConfig(queueCapacity = 64)
        )
        orchestrator.start()

        val threads = 8
        val perThread = 5
        val pool = Executors.newFixedThreadPool(threads)
        val ready = CountDownLatch(threads)
        val done = CountDownLatch(threads)
        val accepted = java.util.Collections.synchronizedList(ArrayList<Boolean>())
        repeat(threads) { t ->
            pool.submit {
                try {
                    ready.countDown()
                    ready.await()
                    repeat(perThread) { i ->
                        val opId = "conc$t-$i"
                        val src = touch(File(root, "src/t$t-$i.bin"), "d$t$i")
                        accepted += orchestrator.submit(copyRequest(src, root.resolve("dst"), opId), 0L)
                        Thread.sleep(150)
                    }
                } finally {
                    done.countDown()
                }
            }
        }
        assertTrue(done.await(60, TimeUnit.SECONDS))
        pool.shutdown()

        assertEquals(threads * perThread, accepted.count { it }, "every concurrent submission accepted")
        val opIds = (0 until threads).flatMap { t -> (0 until perThread).map { "conc$t-$it" } }
        val deadline = System.currentTimeMillis() + 30_000
        while (harness.publishedOutcomes.size < threads * perThread && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
        }
        assertEquals(threads * perThread, harness.publishedOutcomes.size, "one outcome per op")
        opIds.forEach { opId ->
            assertEquals(listOf(1), harness.outcomesOf(opId).map { it.ok }, "op $opId executed once")
        }
        assertEquals(opIds.toSet(), harness.publishedOutcomes.mapNotNull { it.opId }.toSet())
        val finishedIds = harness.publishedOutcomes.filter { it.ok == 1 }.mapNotNull { it.opId }
        assertEquals(opIds.toSet(), finishedIds.toSet(), "every op has a finishing outcome in the durable journal")
        scope.cancel()
    }

    @Test
    fun `queue saturation at capacity rejects observably and cleans up`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val src1 = touch(File(root, "src/a1.bin"))
        val src2 = touch(File(root, "src/a2.bin"))
        val (orchestrator, scope) = launchOrchestrator(harness, capacity = 1)

        assertTrue(orchestrator.submit(copyRequest(src1, root.resolve("dst"), "sat1"), 0L))
        assertFalse(orchestrator.submit(copyRequest(src2, root.resolve("dst"), "sat2"), 0L),
            "second submit must be rejected while the only slot is occupied")

        val rejection = harness.resultsOf("sat2")
        assertEquals(1, rejection.size)
        assertEquals("queue full (1)", rejection[0].second)
        assertEquals(true, rejection[0].third)
        assertEquals(OpPhase.REJECTED, harness.stateBoard.state("sat2")?.phase)
        assertEquals(1, harness.outcomesOf("sat2").size)

        val state1 = awaitTerminal(harness, "sat1")
        assertEquals(OpPhase.FINISHED, state1.phase)
        assertEquals(1, harness.outcomesOf("sat1").size)
        assertEquals(0, harness.admissions.size())
        scope.cancel()
    }

    @Test
    fun `recovery defers admitted requests when the queue is full`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val src = touch(File(root, "src/r.bin"))
        val token = PendingRequestStore.write(
            root, "COPY", listOf(src.toPath().toString()), root.resolve("dst").toString()
        )
        PendingRequestStore.holdAndRead(root, token, "recov1")

        repeat(OpAdmissions.DEFAULT_LIMIT) { i ->
            assertEquals(AdmissionDecision.Accepted, harness.admissions.reserve("dummy$i"))
        }
        assertEquals(AdmissionDecision.QueueFull(OpAdmissions.DEFAULT_LIMIT), harness.admissions.reserve("recov1"))

        val (_, scope) = launchOrchestrator(harness)
        kotlinx.coroutines.delay(500)

        assertNull(harness.stateBoard.state("recov1"), "deferred request must not enter the board")
        assertEquals(0, harness.outcomesOf("recov1").size, "deferred request must not execute")
        assertTrue(
            File(root, "pending-backup/recov1").isFile,
            "deferred request must stay on disk for a later service start"
        )
        harness.admissions.releaseAll()
        scope.cancel()
    }

    @Test
    fun `duplicate opId is rejected and never executes twice`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val (orchestrator, scope) = launchOrchestrator(harness)

        val src = touch(File(root, "src/dup.bin"))
        val request = copyRequest(src, root.resolve("dst"), "dup1")
        assertTrue(orchestrator.submit(request, 0L))
        repeat(20) {
            assertFalse(orchestrator.submit(request, 0L), "duplicate submission must be rejected")
        }

        awaitTerminal(harness, "dup1")
        assertEquals(listOf(1), harness.outcomesOf("dup1").map { it.ok }, "executed exactly once")
        assertEquals(20, harness.resultsOf("dup1").count { it.second == "duplicate rejected" },
            "every duplicate submission must publish an observable rejection")
        scope.cancel()
    }

    @Test
    fun `cancellation during execution yields CANCELLED disposition and resumable journal`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val (orchestrator, scope) = launchOrchestrator(harness)

        val srcA = touch(File(root, "src/execA.bin"), "execA")
        val srcB = touch(File(root, "src/execB.bin"), "execB")
        touch(File(root, "dst/execA.bin"), "existing")
        assertTrue(
            orchestrator.submit(copyManyRequest(listOf(srcA, srcB), root.resolve("dst"), "exec1"), 0L)
        )

        val conflict = awaitConflictN(harness, 1)
        harness.stopRequested += "exec1"
        conflict.deferred.complete(ConflictDecision(ConflictPolicy.SKIP, false))

        val state = awaitTerminal(harness, "exec1")
        assertEquals(OpPhase.CANCELLED, state.phase)
        assertEquals("cancelled", state.message)
        assertEquals(1, harness.resultsOf("exec1").count { it.second == "cancelled" })
        assertEquals(0, harness.outcomesOf("exec1")[0].ok)
        assertEquals(1, harness.outcomesOf("exec1")[0].skipped)
        assertEquals(OpState.CANCELLED, harness.journal.op("exec1")?.state,
            "the engine journals the cancellation")
        assertEquals("existing", root.resolve("dst/execA.bin").readText(),
            "SKIP keeps the existing target untouched")
        assertFalse(root.resolve("dst/execB.bin").isFile, "second item never runs after cancellation")
        scope.cancel()
    }

    @Test
    fun `cancel while queued drops remaining entries with observable results and cleanup`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val (orchestrator, scope) = launchOrchestrator(harness)

        val srcA1 = touch(File(root, "src/qA1.bin"), "qA1")
        val srcA2 = touch(File(root, "src/qA2.bin"), "qA2")
        touch(File(root, "dst/qA1.bin"), "existing")
        assertTrue(
            orchestrator.submit(copyManyRequest(listOf(srcA1, srcA2), root.resolve("dst"), "qA"), 0L)
        )
        val srcB = touch(File(root, "src/qB.bin"))
        assertTrue(orchestrator.submit(copyRequest(srcB, root.resolve("dst"), "qB"), 0L))
        val srcC = touch(File(root, "src/qC.bin"))
        assertTrue(orchestrator.submit(copyRequest(srcC, root.resolve("dst"), "qC"), 0L))

        val conflict = awaitConflictN(harness, 1)
        harness.queueCancel.requestCancel()
        conflict.deferred.complete(ConflictDecision(ConflictPolicy.SKIP, false))

        awaitTerminal(harness, "qA")
        awaitTerminal(harness, "qB")
        awaitTerminal(harness, "qC")
        listOf("qA", "qB", "qC").forEach { opId ->
            val outcomes = harness.outcomesOf(opId)
            assertEquals(1, outcomes.size, "op $opId settles exactly once")
            assertEquals(0, outcomes[0].ok, "none of the cancelled queue executes")
        }
        assertEquals(3, harness.publishedResults.count { it.second == "cancelled" },
            "every dropped entry publishes the cancelled result")
        assertEquals(0, harness.admissions.size(), "admissions released for every settled entry")
        assertFalse(File(root, "pending-backup/qB").isFile, "queued token cleanup on cancel")
        assertFalse(File(root, "pending-backup/qC").isFile, "queued token cleanup on cancel")

        harness.queueCancel.reset()
        val srcD = touch(File(root, "src/qD.bin"))
        assertTrue(orchestrator.submit(copyRequest(srcD, root.resolve("dst"), "qD"), 0L))
        val state = awaitTerminal(harness, "qD")
        assertEquals(OpPhase.FINISHED, state.phase, "post-reset submission runs normally")
        scope.cancel()
    }

    @Test
    fun `recovered queued-at-death request runs exactly once on the recreated orchestrator`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val src = touch(File(root, "src/z1.bin"))

        val token = PendingRequestStore.write(
            root, "COPY", listOf(src.toPath().toString()), root.resolve("dst").toString()
        )
        PendingRequestStore.holdAndRead(root, token, "zdawn1")

        val blockerSrc = touch(File(root, "src/blocker.bin"), "blocker")
        touch(File(root, "dst/blocker.bin"), "existing")
        val (first, firstScope) = launchOrchestrator(harness)
        assertTrue(
            first.submit(copyRequest(blockerSrc, root.resolve("dst"), "blocker1"), 0L)
        )

        awaitConflictN(harness, 1)
        assertEquals(AdmissionDecision.Duplicate("zdawn1"), harness.admissions.reserve("zdawn1"),
            "recovered request is in-flight in the admission gate")
        assertFalse(
            first.submit(copyRequest(src, root.resolve("dst"), "zdawn1"), 0L),
            "duplicate of the recovered queued request must be rejected"
        )

        harness.cancelPendingConflictDecision()
        val blockerState = awaitTerminal(harness, "blocker1")
        val state = awaitTerminal(harness, "zdawn1")
        assertEquals(OpPhase.FINISHED, state.phase, "recovered request executes on the same orchestrator")
        assertEquals(OpPhase.FINISHED, blockerState.phase)
        assertEquals(listOf(1), harness.outcomesOf("zdawn1").map { it.ok }, "executed exactly once")
        assertTrue(root.resolve("dst/z1.bin").isFile)

        firstScope.cancel()
        val (second, secondScope) = launchOrchestrator(harness)
        kotlinx.coroutines.delay(500)
        assertEquals(1, harness.outcomesOf("zdawn1").size,
            "recreation after completion must not re-execute the op")
        secondScope.cancel()
    }

    @Test
    fun `orchestrator recreation mid-run recovers via journal resume and completes exactly once`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val (first, firstScope) = launchOrchestrator(harness)

        val sources = (1..6).map { touch(File(root, "src/m$it.bin"), "m$it") }
        touch(File(root, "dst/m1.bin"), "existing")
        first.submit(copyManyRequest(sources, root.resolve("dst"), "midrun"), 0L)
        awaitConflictN(harness, 1)

        firstScope.cancel()
        advanceUntilIdle()

        assertEquals(OpState.INTERRUPTED, harness.journal.op("midrun")?.state, "journal marks the interrupted op")

        val (second, secondScope) = launchOrchestrator(harness)
        kotlinx.coroutines.delay(500)
        assertEquals(0, harness.outcomesOf("midrun").size,
            "recovery must not re-run the request from scratch")

        assertTrue(second.submit(OpRequest.Resume("midrun"), 0L), "journal resume must be submittable")
        val newConflict = awaitConflictN(harness, 2)
        newConflict.deferred.complete(ConflictDecision(ConflictPolicy.REPLACE, false))
        val state = awaitTerminal(harness, "midrun")

        assertEquals(OpPhase.FINISHED, state.phase)

        val finishing = harness.outcomesOf("midrun").filter { it.ok > 0 }
        assertEquals(1, finishing.size, "the resume completes the op exactly once")
        (1..6).forEach { i ->
            assertEquals("m$i", root.resolve("dst/m$i.bin").readText(), "item $i copied exactly once")
        }
        assertEquals(OpState.FINISHED, harness.journal.op("midrun")?.state)
        secondScope.cancel()
    }

    @Test
    fun `late collector discovers the finished result from journal and live state`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val (orchestrator, scope) = launchOrchestrator(harness)
        val src = touch(File(root, "src/late.bin"))
        orchestrator.submit(copyRequest(src, root.resolve("dst"), "late1"), 0L)
        awaitTerminal(harness, "late1")

        val lateBoardState = harness.stateBoard.states.first { it.containsKey("late1") }["late1"]
        assertEquals(OpPhase.FINISHED, lateBoardState?.phase)

        val freshHarness = TestHarness(root)
        val record = freshHarness.journal.op("late1")
        assertNotNull(record, "the journal must make the outcome retrievable by opId after recreation")
        assertEquals(OpState.FINISHED, record?.state)
        assertEquals(1, record?.ok)
        assertNull(freshHarness.journal.op("never-existed"), "unknown opId yields null, not an error")
        scope.cancel()
    }

    @Test
    fun `rapid repeated submissions of one opId execute exactly once`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val (orchestrator, scope) = launchOrchestrator(harness)
        val src = touch(File(root, "src/rapid.bin"))
        val request = copyRequest(src, root.resolve("dst"), "rapid1")

        repeat(30) { orchestrator.submit(request, 0L) }

        val state = awaitTerminal(harness, "rapid1")
        assertEquals(OpPhase.FINISHED, state.phase)
        assertEquals(listOf(1), harness.outcomesOf("rapid1").map { it.ok }, "executed exactly once")
        assertEquals(29, harness.resultsOf("rapid1").count { it.second == "duplicate rejected" })
        assertEquals(0, harness.admissions.size())
        scope.cancel()
    }

    @Test
    fun `rapid distinct submissions fill the queue then reject observably in FIFO order`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val (orchestrator, scope) = launchOrchestrator(harness)
        val sources = (1..30).map { touch(File(root, "src/r$it.bin"), "r$it") }

        sources.indices.forEach { i ->
            orchestrator.submit(copyRequest(sources[i], root.resolve("dst"), "rpd$i"), 0L)
        }

        (0 until OpAdmissions.DEFAULT_LIMIT).forEach { awaitTerminal(harness, "rpd$it") }
        assertEquals((0 until OpAdmissions.DEFAULT_LIMIT).map { "rpd$it" },
            harness.publishedOutcomes.filter { it.ok == 1 }.mapNotNull { it.opId },
            "the first capacity-many ops settle in FIFO order")
        (0 until OpAdmissions.DEFAULT_LIMIT).forEach { i ->
            assertEquals(listOf(1), harness.outcomesOf("rpd$i").map { it.ok })
        }
        (OpAdmissions.DEFAULT_LIMIT until 30).forEach { i ->
            assertEquals(OpPhase.REJECTED, harness.stateBoard.state("rpd$i")?.phase,
                "submission $i must be rejected, never silently dropped")
            assertEquals(1, harness.resultsOf("rpd$i").count { it.second == "queue full (16)" },
                "rejection carries a durable reason")
        }
        scope.cancel()
    }

    @Test
    fun `no unrelated stale event is shown after acknowledgement`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val (orchestrator, scope) = launchOrchestrator(harness)
        val srcA = touch(File(root, "src/sA.bin"), "A")
        val srcB = touch(File(root, "src/sB.bin"), "B")
        val srcC = touch(File(root, "src/sC.bin"), "C")
        touch(File(root, "dst/sC.bin"), "existing")

        orchestrator.submit(copyRequest(srcA, root.resolve("dst"), "staleA"), 0L)
        awaitTerminal(harness, "staleA")
        assertTrue(harness.stateBoard.onResultAcknowledged("staleA"))

        orchestrator.submit(copyRequest(srcB, root.resolve("dst"), "staleB"), 0L)
        awaitTerminal(harness, "staleB")

        val visible = harness.stateBoard.states.first { it.containsKey("staleB") }
        assertNull(visible["staleA"], "acknowledged op A must not reappear for the new collector")
        assertNotNull(visible["staleB"])
        assertEquals(1, harness.resultsOf("staleA").size, "no duplicated result message for op A")

        val srcC1 = touch(File(root, "src/sC1.bin"), "C1")
        val srcC2 = touch(File(root, "src/sC2.bin"), "C2")
        touch(File(root, "dst/sC1.bin"), "existing")
        orchestrator.submit(copyManyRequest(listOf(srcC1, srcC2), root.resolve("dst"), "staleC"), 0L)
        awaitConflictN(harness, 1)
        val srcD = touch(File(root, "src/sD.bin"), "D")
        assertTrue(orchestrator.submit(copyRequest(srcD, root.resolve("dst"), "staleD"), 0L))

        orchestrator.shutdown()
        scope.cancel()
        advanceUntilIdle()

        val afterShutdown = harness.stateBoard.states.value
        assertNull(afterShutdown["staleC"], "shutdown clears the stuck non-terminal op")
        assertNull(afterShutdown["staleD"], "shutdown clears the never-started queued op")
        assertNull(afterShutdown["staleA"], "acknowledged op stays cleared")
        assertEquals(OpPhase.FINISHED, afterShutdown["staleB"]?.phase,
            "terminal state survives shutdown for late discovery")
        assertEquals(0, harness.outcomesOf("staleC").size, "the dead op never settles")
        assertEquals(0, harness.outcomesOf("staleD").size, "the dead queued op never settles")
    }

    @Test
    fun `recovered request defers observably when the queue buffer is already full`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val src = touch(File(root, "src/rfull.bin"))
        val token = PendingRequestStore.write(
            root, "COPY", listOf(src.toPath().toString()), root.resolve("dst").toString()
        )
        PendingRequestStore.holdAndRead(root, token, "recovFull")

        // Channel capacity 1 (deliberately different from the admission limit,
        // which is 16): the fresh submission below fills the buffer before the
        // consumer loop starts, so recover() must not rely on send() blocking.
        val job = Job()
        val scope = CoroutineScope(coroutineContext + job)
        val orchestrator = FileOpOrchestrator(
            scope = scope,
            filesRoot = harness.filesRoot,
            hub = harness,
            conflictPolicy = { ConflictPolicy.ASK },
            archive = object : ArchiveOpRunner {
                override suspend fun runCompress(request: OpRequest.Compress) =
                    error("archive path not exercised by this suite")

                override suspend fun runExtract(request: OpRequest.Extract, policy: ConflictPolicy) =
                    error("archive path not exercised by this suite")
            },
            messages = plainMessages,
            sameVolume = { a, b -> a.fileSystem == b.fileSystem },
            config = OpQueueConfig(queueCapacity = 1)
        )
        val fresh = touch(File(root, "src/fresh.bin"), "fresh")
        assertTrue(orchestrator.submit(copyRequest(fresh, root.resolve("dst"), "freshFull"), 0L))

        orchestrator.start()

        // With the old suspending send() recover() would block forever here
        // (nothing consumes before it returns), the fresh op would never run
        // and this await would fail. trySend defers the recovered request.
        val freshState = awaitTerminal(harness, "freshFull")
        assertEquals(OpPhase.FINISHED, freshState.phase, "consumer loop must not deadlock on recovery")

        // M17: a deferred recovery is observable as REJECTED (queue full) on
        // the state board instead of being silently absent.
        val deferred = harness.stateBoard.state("recovFull")
        assertEquals(OpPhase.REJECTED, deferred?.phase, "deferred request must be reported as rejected")
        assertEquals("queue full (1)", deferred?.message)
        assertEquals(0, harness.outcomesOf("recovFull").size, "deferred request must not execute")
        assertTrue(
            File(root, "pending-backup/recovFull").isFile,
            "deferred request stays on disk for a later service start"
        )
        assertEquals(0, harness.admissions.size(), "admission of the deferred request must be released")
        scope.cancel()
    }

    @Test
    fun `fatal stop no longer poisons later operations once the queue is idle`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val job = Job()
        val scope = CoroutineScope(coroutineContext + job)
        val orchestrator = FileOpOrchestrator(
            scope = scope,
            filesRoot = harness.filesRoot,
            hub = harness,
            conflictPolicy = { ConflictPolicy.ASK },
            archive = object : ArchiveOpRunner {
                override suspend fun runCompress(request: OpRequest.Compress): ArchiveRunResult =
                    throw AssertionError("boom from archive runner")

                override suspend fun runExtract(request: OpRequest.Extract, policy: ConflictPolicy) =
                    error("archive path not exercised by this suite")
            },
            messages = plainMessages,
            sameVolume = { a, b -> a.fileSystem == b.fileSystem }
        )
        orchestrator.start()

        val archiveSrc = touch(File(root, "src/arch.bin"), "arch")
        // requestRecoveryCheck fires in runOp's finally; wait for the increment
        // so the next submission sees the orchestrator fully idle.
        val checksBeforeFatal = harness.recoveryChecks.get()
        assertTrue(
            orchestrator.submit(
                OpRequest.Compress(listOf(archiveSrc.toPath()), root.resolve("dst").toPath(), "out.zip", "fatal1"),
                0L
            )
        )
        val fatalState = awaitTerminal(harness, "fatal1")
        assertEquals(OpPhase.INTERRUPTED, fatalState.phase, "the fatal op itself is interrupted")
        assertEquals(1, harness.resultsOf("fatal1").count { it.second == "fatal: AssertionError" })

        while (harness.recoveryChecks.get() <= checksBeforeFatal) kotlinx.coroutines.delay(10)

        val src = touch(File(root, "src/after.bin"), "after")
        assertTrue(orchestrator.submit(copyRequest(src, root.resolve("dst"), "after1"), 0L))
        val afterState = awaitTerminal(harness, "after1")
        assertEquals(OpPhase.FINISHED, afterState.phase,
            "a fresh submission after a fatal stop must run again, not be dropped")
        assertEquals(0, harness.resultsOf("after1").count { it.second == "not started after fatal" })
        assertEquals(1, harness.outcomesOf("after1").map { it.ok }[0])
        scope.cancel()
    }

    @Test
    fun `timeout abort outcome keeps the already completed ok count`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val (orchestrator, scope) = launchOrchestrator(harness)

        val srcA = touch(File(root, "src/tA.bin"), "A")
        val srcB = touch(File(root, "src/tB.bin"), "B")
        val srcC = touch(File(root, "src/tC.bin"), "C")
        // B collides with an existing target (conflict), A does not. A finishes
        // and is journaled DONE; the timeout is raised at the conflict. After B
        // is skipped, the engine's cancel check before C throws, so the abort
        // outcome must still carry A's completed count.
        touch(File(root, "dst/tB.bin"), "existing")
        assertTrue(
            orchestrator.submit(copyManyRequest(listOf(srcA, srcB, srcC), root.resolve("dst"), "tout1"), 0L)
        )
        awaitConflictN(harness, 1)

        orchestrator.handleDataSyncTimeout()
        val state = awaitTerminal(harness, "tout1")

        assertEquals(OpPhase.INTERRUPTED, state.phase)
        val outcomes = harness.outcomesOf("tout1")
        assertEquals(1, outcomes.size, "exactly one abort outcome")
        assertEquals(1, outcomes[0].ok, "the finished item is reported in the abort outcome")
        assertEquals(0, outcomes[0].failed)
        assertEquals(OpState.INTERRUPTED, harness.journal.op("tout1")?.state)
        assertEquals(1, harness.journal.op("tout1")?.ok, "journal keeps the completed count")
        assertEquals("A", root.resolve("dst/tA.bin").readText())
        assertTrue(!root.resolve("dst/tC.bin").exists(), "remaining item must not run after timeout")
        scope.cancel()
    }

    @Test
    fun `failed result is marked as error and outcome is published first`() = runTest {
        val root = tempRoot()
        val harness = TestHarness(root)
        val (orchestrator, scope) = launchOrchestrator(harness)

        val missing = File(root, "src/missing.bin")
        val dst = root.resolve("dst").also { it.mkdirs() }
        assertTrue(orchestrator.submit(copyRequest(missing, dst, "fail1"), 0L))
        val state = awaitTerminal(harness, "fail1")
        assertTrue(state.phase.isTerminal)

        val outcome = harness.outcomesOf("fail1").single()
        assertTrue(outcome.failed > 0 || outcome.skipped > 0, "missing source must not report success: $outcome")
        val results = harness.resultsOf("fail1")
        assertTrue(results.isNotEmpty(), "a result message must be published")
        assertTrue(results.all { it.third }, "failed result must carry isError=true: $results")
        val outcomeIdx = harness.publicationOrder.indexOf("outcome:fail1")
        val resultIdx = harness.publicationOrder.indexOf("result:fail1")
        assertTrue(outcomeIdx >= 0 && resultIdx > outcomeIdx,
            "outcome must be published before result: ${harness.publicationOrder}")
        scope.cancel()
    }
}
