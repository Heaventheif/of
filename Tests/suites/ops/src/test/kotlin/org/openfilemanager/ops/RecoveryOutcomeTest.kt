package org.openfilemanager.ops
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.openfilemanager.core.ConflictPolicy
import org.openfilemanager.core.FileOpJournal
import org.openfilemanager.core.FileOpStats
import org.openfilemanager.core.OpState
import org.openfilemanager.core.ReplaceBackupStore
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.openfilemanager.ops.ArchiveOpRunner
import org.openfilemanager.ops.ArchiveRunResult
import org.openfilemanager.ops.FileOpOrchestrator
import org.openfilemanager.ops.OpAdmissions
import org.openfilemanager.ops.OpMessages
import org.openfilemanager.ops.OpOutcome
import org.openfilemanager.ops.OpProgressInfo
import org.openfilemanager.ops.OpRequest
import org.openfilemanager.ops.OpStateBoard
import org.openfilemanager.ops.OrchestratorHub
import org.openfilemanager.ops.PendingConflict
import org.openfilemanager.ops.PendingRequestStore
import org.openfilemanager.ops.RecoveryOutcome
import org.openfilemanager.ops.RecoveryScan

class RecoveryOutcomeTest {

    private val messages = object : OpMessages {
        override fun kindLabel(request: OpRequest): String = "copy"
        override fun summary(label: String, stats: FileOpStats): String = "summary"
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

    private class RecordingHub(filesRoot: File) : OrchestratorHub {
        override val journal: FileOpJournal = FileOpJournal(File(filesRoot, "ops").toPath())
        override val replaceBackups: ReplaceBackupStore =
            ReplaceBackupStore(File(filesRoot, "ops").resolve("replace-backups").toPath())
        override val admissions: OpAdmissions = OpAdmissions(OpAdmissions.DEFAULT_LIMIT, journal)
        override val stateBoard: OpStateBoard = OpStateBoard(nowMs = { 0L })

        private val opLock = kotlinx.coroutines.sync.Mutex()
        override suspend fun <T> withOpLock(block: suspend () -> T): T = opLock.withLock { block() }
        val outcomes = java.util.Collections.synchronizedList(ArrayList<RecoveryOutcome>())
        val results = java.util.Collections.synchronizedList(ArrayList<Triple<String?, String, Boolean>>())

        override fun publishProgress(info: OpProgressInfo?) {}
        override fun publishResult(message: String, opId: String?, isError: Boolean) {
            results += Triple(opId, message, isError)
        }
        override fun publishOutcome(outcome: OpOutcome) {}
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
        override fun onRecoveryOutcome(outcome: RecoveryOutcome) {
            outcomes += outcome
        }
    }

    private fun tempRoot(): File = Files.createTempDirectory("recovery-test").toFile()

    private fun FileOpJournal.interruptedRecord(opId: String) {
        startOp(
            org.openfilemanager.core.OpRecord(
                opId, org.openfilemanager.core.OpKind.COPY, OpState.RUNNING,
                emptyList(), "", System.currentTimeMillis()
            ),
            listOf(
                org.openfilemanager.core.OpItemRecord(
                    opId = opId, index = 0, itemKind = org.openfilemanager.core.OpItemKind.FILE,
                    state = org.openfilemanager.core.ItemState.PENDING, src = "/a", dst = "/b"
                )
            )
        )
        finishOp(opId, OpState.INTERRUPTED, 0, 0, 0, "interrupted")
    }

    @Test
    fun `no pending operations yields NoPending`() = runTest {
        val root = tempRoot()
        val hub = RecordingHub(root)
        val scope = CoroutineScope(coroutineContext + Job())
        val orchestrator = FileOpOrchestrator(scope, root, hub, { ConflictPolicy.REPLACE }, NoopArchive, messages, { _, _ -> true })
        orchestrator.start()
        advanceUntilIdle()
        assertEquals(listOf(RecoveryOutcome.NoPending), hub.outcomes)
        scope.cancel()
    }

    @Test
    fun `one valid pending operation is recovered exactly once`() = runTest {
        val root = tempRoot()
        val hub = RecordingHub(root)
        val src = File(root, "a.txt").apply { writeText("data") }
        val targetDir = File(root, "dst").apply { mkdirs() }
        val opId = "rec0001"
        val token = PendingRequestStore.write(
            root, PendingRequestStore.KIND_COPY, listOf(src.absolutePath), targetDir.absolutePath
        )
        PendingRequestStore.holdAndRead(root, token, opId)
        val scope = CoroutineScope(coroutineContext + Job())
        val orchestrator = FileOpOrchestrator(scope, root, hub, { ConflictPolicy.REPLACE }, NoopArchive, messages, { _, _ -> true })
        orchestrator.start()
        advanceUntilIdle()
        assertEquals(listOf<RecoveryOutcome>(RecoveryOutcome.Recovered(1)), hub.outcomes)
        assertTrue(File(targetDir, "a.txt").isFile, "the recovered request actually executed")
        scope.cancel()
    }

    @Test
    fun `several pending operations are all recovered`() = runTest {
        val root = tempRoot()
        val hub = RecordingHub(root)
        repeat(3) { i ->
            val src = File(root, "s$i.txt").apply { writeText("d$i") }
            val targetDir = File(root, "d$i").apply { mkdirs() }
            val opId = "rec000$i"
            val token = PendingRequestStore.write(
                root, PendingRequestStore.KIND_COPY, listOf(src.absolutePath), targetDir.absolutePath
            )
            PendingRequestStore.holdAndRead(root, token, opId)
        }
        val scope = CoroutineScope(coroutineContext + Job())
        val orchestrator = FileOpOrchestrator(scope, root, hub, { ConflictPolicy.REPLACE }, NoopArchive, messages, { _, _ -> true })
        orchestrator.start()
        advanceUntilIdle()
        assertEquals(listOf<RecoveryOutcome>(RecoveryOutcome.Recovered(3)), hub.outcomes)
        assertTrue(File(root, "d0/s0.txt").isFile)
        assertTrue(File(root, "d1/s1.txt").isFile)
        assertTrue(File(root, "d2/s2.txt").isFile)
        scope.cancel()
    }

    @Test
    fun `corrupted recovery data is discarded without touching valid records`() = runTest {
        val root = tempRoot()
        val backupDir = File(root, "pending-backup").apply { mkdirs() }
        Files.write(backupDir.resolve("bad0001").toPath(), byteArrayOf(0, 0, 0, 0))
        val src = File(root, "ok.txt").apply { writeText("ok") }
        val targetDir = File(root, "dst").apply { mkdirs() }
        val token = PendingRequestStore.write(
            root, PendingRequestStore.KIND_COPY, listOf(src.absolutePath), targetDir.absolutePath
        )
        PendingRequestStore.holdAndRead(root, token, "good0001")
        val scan = PendingRequestStore.recoverActive(root, org.openfilemanager.core.FileOpJournal(java.nio.file.Paths.get(root.toString(), "ops")), 60L * 60 * 1000)
        assertEquals(1, scan.recovered.size)
        assertEquals(setOf("bad0001"), scan.discarded.toSet())
        assertTrue(backupDir.resolve("bad0001").isFile.not(), "corrupt record removed")
        assertNotNull(scan.recovered.firstOrNull { it.first == "good0001" })
    }

    @Test
    fun `storage read failure becomes a Failed outcome and preserves data`() = runTest {
        val root = tempRoot()
        val backupDir = File(root, "pending-backup").apply { mkdirs() }
        val activeDir = File(root, "active-ops")
        assertTrue(activeDir.mkdirs())
        Files.write(backupDir.resolve("rec0001").toPath(), byteArrayOf(1))
        assertTrue(activeDir.delete())
        assertTrue(activeDir.createNewFile())
        val scope = CoroutineScope(coroutineContext + Job())
        val hub = RecordingHub(root)
        val orchestrator = FileOpOrchestrator(
            scope, root, hub, { ConflictPolicy.REPLACE }, NoopArchive, messages, { _, _ -> true },
            recoveryScan = { throw java.io.IOException("active-ops unreadable") }
        )
        orchestrator.start()
        advanceUntilIdle()
        val outcome = hub.outcomes.singleOrNull()
        assertIs<RecoveryOutcome.Failed>(outcome)
        assertTrue(backupDir.resolve("rec0001").isFile, "failure preserves pending data")
        scope.cancel()
    }

    @Test
    fun `non IO failure in the recovery scan becomes a Failed outcome and does not escape`() = runTest {
        val root = tempRoot()
        val backupDir = File(root, "pending-backup").apply { mkdirs() }
        Files.write(backupDir.resolve("rec0002").toPath(), byteArrayOf(1))
        val scope = CoroutineScope(coroutineContext + Job())
        val hub = RecordingHub(root)
        val orchestrator = FileOpOrchestrator(
            scope, root, hub, { ConflictPolicy.REPLACE }, NoopArchive, messages, { _, _ -> true },
            recoveryScan = { throw SecurityException("denied") }
        )
        orchestrator.start()
        advanceUntilIdle()
        val outcome = assertIs<RecoveryOutcome.Failed>(hub.outcomes.single())
        assertIs<SecurityException>(outcome.cause)
        assertTrue(backupDir.resolve("rec0002").isFile, "failure preserves pending data")
        assertTrue(scope.isActive, "the orchestrator scope survives an unexpected scan failure")
        scope.cancel()
    }

    @Test
    fun `storage write failure during markActive is observable and never silent`() = runTest {
        val root = tempRoot()
        val src = File(root, "a.txt").apply { writeText("x") }
        val targetDir = File(root, "dst").apply { mkdirs() }
        val scope = CoroutineScope(coroutineContext + Job())
        val hub = RecordingHub(root)
        val logged = ArrayList<String>()
        val blocked = File(root, "active-ops")
        assertTrue(blocked.createNewFile())
        val orchestrator = FileOpOrchestrator(
            scope, root, hub, { ConflictPolicy.REPLACE }, NoopArchive, messages, { _, _ -> true },
            logError = { _, message, _ -> logged.add(message) }
        )
        orchestrator.start()
        advanceUntilIdle()
        assertTrue(orchestrator.submit(OpRequest.Copy(listOf(src.toPath()), targetDir.toPath(), "write001"), 0L))
        advanceUntilIdle()
        assertTrue(logged.any { it.contains("active marker write failed") }, "the write failure is observable in the log")
        assertTrue(File(targetDir, "a.txt").isFile, "the operation still completes from the durable journal record")
        assertTrue(hub.journal.op("write001")?.state == OpState.FINISHED, "journal keeps the record for recovery")
        scope.cancel()
    }

    @Test
    fun `failure then successful retry recovers without duplication`() = runTest {
        val root = tempRoot()
        val src = File(root, "a.txt").apply { writeText("data") }
        val targetDir = File(root, "dst").apply { mkdirs() }
        val opId = "retry0001"
        val token = PendingRequestStore.write(
            root, PendingRequestStore.KIND_COPY, listOf(src.absolutePath), targetDir.absolutePath
        )
        PendingRequestStore.holdAndRead(root, token, opId)
        val hub = RecordingHub(root)
        val scope1 = CoroutineScope(coroutineContext + Job())
        val failing = FileOpOrchestrator(
            scope1, root, hub, { ConflictPolicy.REPLACE }, NoopArchive, messages, { _, _ -> true },
            recoveryScan = { throw java.io.IOException("temporary failure") }
        )
        failing.start()
        advanceUntilIdle()
        assertIs<RecoveryOutcome.Failed>(hub.outcomes.single())
        assertTrue(File(root, "pending-backup/$opId").isFile, "request survives the failure")
        val scope2 = CoroutineScope(coroutineContext + Job())
        val retrying = FileOpOrchestrator(scope2, root, hub, { ConflictPolicy.REPLACE }, NoopArchive, messages, { _, _ -> true })
        retrying.start()
        advanceUntilIdle()
        assertEquals(1, targetDir.listFiles()!!.size, "the retried recovery executes exactly once")
        assertTrue(File(targetDir, "a.txt").isFile)
        scope1.cancel()
        scope2.cancel()
    }

    @Test
    fun `cancellation during recovery is reported as Cancelled and not as failure`() = runTest {
        val root = tempRoot()
        val hub = RecordingHub(root)
        val scope = CoroutineScope(coroutineContext + Job())
        val orchestrator = FileOpOrchestrator(
            scope, root, hub, { ConflictPolicy.REPLACE }, NoopArchive, messages, { _, _ -> true },
            recoveryScan = { throw kotlinx.coroutines.CancellationException("stopping") }
        )
        orchestrator.start()
        runCurrent()
        assertTrue(
            hub.outcomes.contains(RecoveryOutcome.Cancelled),
            "cancellation is distinguishable from an empty success"
        )
        scope.cancel()
    }

    @Test
    fun `restart during recovery never executes an operation twice`() = runTest {
        val root = tempRoot()
        val hub = RecordingHub(root)
        val targetA = File(root, "dstA").apply { mkdirs() }
        val targetB = File(root, "dstB").apply { mkdirs() }
        val srcA = File(root, "a.txt").apply { writeText("a") }
        val srcB = File(root, "b.txt").apply { writeText("b") }
        val tokenA = PendingRequestStore.write(
            root, PendingRequestStore.KIND_COPY, listOf(srcA.absolutePath), targetA.absolutePath
        )
        PendingRequestStore.holdAndRead(root, tokenA, "twiceA01")
        val tokenB = PendingRequestStore.write(
            root, PendingRequestStore.KIND_COPY, listOf(srcB.absolutePath), targetB.absolutePath
        )
        PendingRequestStore.holdAndRead(root, tokenB, "twiceB01")
        val scope1 = CoroutineScope(coroutineContext + Job())
        val interrupted = FileOpOrchestrator(
            scope1, root, hub, { ConflictPolicy.REPLACE }, NoopArchive, messages, { _, _ -> true },
            recoveryScan = {
                // Directory iteration order is filesystem-dependent, so make
                // the simulated interruption deterministic: always process
                // the lexicographically first recovered request.
                PendingRequestStore.recoverActive(root, hub.journal, 60L * 60 * 1000)
                    .let { scan ->
                        RecoveryScan(scan.recovered.sortedBy { it.first }.take(1), scan.discarded, scan.suspects)
                    }
            }
        )
        interrupted.start()
        advanceUntilIdle()
        assertTrue(File(targetA, "a.txt").isFile, "the first instance executed only the first recovered request")
        assertTrue(File(targetB, "b.txt").isFile.not(), "the second request was still pending after the interruption")
        scope1.cancel()
        val scope2 = CoroutineScope(coroutineContext + Job())
        val restarted = FileOpOrchestrator(scope2, root, hub, { ConflictPolicy.REPLACE }, NoopArchive, messages, { _, _ -> true })
        restarted.start()
        advanceUntilIdle()
        assertTrue(File(targetB, "b.txt").isFile, "the restart completes the remaining request")
        assertEquals(1, targetA.listFiles()!!.size, "request A executed exactly once across both instances")
        assertEquals(1, targetB.listFiles()!!.size, "request B executed exactly once")
        scope2.cancel()
    }

    @Test
    fun `repeated recovery attempts never execute an operation twice`() = runTest {
        val root = tempRoot()
        val src = File(root, "a.txt").apply { writeText("data") }
        val targetDir = File(root, "dst").apply { mkdirs() }
        val opId = "rep00001"
        val token = PendingRequestStore.write(
            root, PendingRequestStore.KIND_COPY, listOf(src.absolutePath), targetDir.absolutePath
        )
        PendingRequestStore.holdAndRead(root, token, opId)
        val hub = RecordingHub(root)
        val scope = CoroutineScope(coroutineContext + Job())
        val orchestrator = FileOpOrchestrator(scope, root, hub, { ConflictPolicy.REPLACE }, NoopArchive, messages, { _, _ -> true })
        orchestrator.start()
        advanceUntilIdle()
        assertEquals(1, targetDir.listFiles()!!.size)
        val scan = PendingRequestStore.recoverActive(root, hub.journal, 60L * 60 * 1000)
        assertEquals(0, scan.recovered.size, "settled operation is not recoverable again")
        assertTrue(File(root, "pending-backup/$opId").isFile.not())
        scope.cancel()
    }

    @Test
    fun `cleanup failure does not corrupt recovery`() = runTest {
        val root = tempRoot()
        val src = File(root, "a.txt").apply { writeText("data") }
        val targetDir = File(root, "dst").apply { mkdirs() }
        val token = PendingRequestStore.write(
            root, PendingRequestStore.KIND_COPY, listOf(src.absolutePath), targetDir.absolutePath
        )
        PendingRequestStore.holdAndRead(root, token, "cln00001")
        val pendingDir = File(root, "pending-ops")
        val staleToken = File(pendingDir, "stale-token-xyz").apply {
            writeText("x")
            setLastModified(System.currentTimeMillis() - 10L * 60 * 60 * 1000)
        }
        assertTrue(pendingDir.setWritable(false))
        val failures = try {
            PendingRequestStore.purgeOlderThan(root, 1000L)
        } finally {
            pendingDir.setWritable(true)
        }
        assertTrue(failures > 0, "a delete failure during cleanup is reported")
        assertTrue(staleToken.isFile, "the undeletable record itself is preserved")
        val scan = PendingRequestStore.recoverActive(root, FileOpJournal(java.nio.file.Paths.get(root.toString(), "ops")), 60L * 60 * 1000)
        assertEquals(1, scan.recovered.size, "recovery still works despite the cleanup failure")
    }

    @Test
    fun `expired historical request is dropped while an active interrupted op survives`() = runTest {
        val root = tempRoot()
        val journal = FileOpJournal(java.nio.file.Paths.get(root.toString(), "ops"))
        val staleOpId = "stale001"
        val freshOpId = "fresh001"
        val src = File(root, "s.txt").apply { writeText("d") }
        val targetDir = File(root, "dst").apply { mkdirs() }
        val staleToken = PendingRequestStore.write(
            root, PendingRequestStore.KIND_COPY, listOf(src.absolutePath), targetDir.absolutePath
        )
        val staleBackup = File(root, "pending-backup/$staleOpId")
        assertTrue(staleBackup.isFile.not())
        val stored = PendingRequestStore.holdAndRead(root, staleToken, staleOpId)
        assertNotNull(stored)
        assertTrue(staleBackup.isFile)
        assertTrue(staleBackup.setLastModified(System.currentTimeMillis() - 10L * 60 * 60 * 1000))
        val freshToken = PendingRequestStore.write(
            root, PendingRequestStore.KIND_COPY, listOf(src.absolutePath), targetDir.absolutePath
        )
        PendingRequestStore.holdAndRead(root, freshToken, freshOpId)
        journal.interruptedRecord(freshOpId)
        val scan = PendingRequestStore.recoverActive(root, journal, 60L * 60 * 1000)
        assertTrue(scan.recovered.none { it.first == staleOpId }, "the expired request is not recovered")
        assertTrue(scan.discarded.contains(staleOpId), "expired request is explicitly discarded")
        val recoverable = org.openfilemanager.core.OpRecovery.recoverableOps(journal.ops(), emptySet(), false)
        assertTrue(recoverable.any { it.id == freshOpId }, "the interrupted op stays recoverable from the journal")
    }

    @Test
    fun `a failed recovery never looks like a successful empty recovery`() = runTest {
        val root = tempRoot()
        val backupDir = File(root, "pending-backup").apply { mkdirs() }
        Files.write(backupDir.resolve("data0001").toPath(), byteArrayOf(9))
        val journal = FileOpJournal(java.nio.file.Paths.get(root.toString(), "ops"))
        val activeDir = File(root, "active-ops")
        assertTrue(activeDir.mkdirs())
        assertTrue(activeDir.delete())
        assertTrue(activeDir.createNewFile())
        var failed = false
        try {
            PendingRequestStore.recoverActive(root, journal, 60L * 60 * 1000)
        } catch (e: java.io.IOException) {
            failed = true
        }
        assertTrue(failed, "unreadable active-ops surfaces as an explicit failure, not as an empty list")
        assertTrue(backupDir.resolve("data0001").isFile, "data is preserved for retry")
    }

    @Test
    fun `journal read errors mark candidates as suspects instead of deleting them`() = runTest {
        val root = tempRoot()
        val realJournal = FileOpJournal(java.nio.file.Paths.get(root.toString(), "ops"))
        val failing = object : org.openfilemanager.core.OpJournal by realJournal {
            override fun op(id: String): org.openfilemanager.core.OpRecord? =
                throw java.io.IOException("journal read error")
        }
        val backupDir = File(root, "pending-backup").apply { mkdirs() }
        val markerDir = File(root, "active-ops").apply { mkdirs() }
        Files.write(backupDir.resolve("suspect1").toPath(), byteArrayOf(1))
        Files.write(markerDir.resolve("suspect1").toPath(), byteArrayOf(1))
        val scan = PendingRequestStore.recoverActive(root, failing, 60L * 60 * 1000)
        assertEquals(listOf("suspect1"), scan.suspects)
        assertTrue(backupDir.resolve("suspect1").isFile, "suspect data is preserved untouched")
        assertTrue(markerDir.resolve("suspect1").isFile, "suspect marker is preserved untouched")
    }

    private object NoopArchive : ArchiveOpRunner {
        override suspend fun runCompress(request: OpRequest.Compress) =
            ArchiveRunResult("noop", OpOutcome(request.opId, null, 0, 0, 0))

        override suspend fun runExtract(request: OpRequest.Extract, policy: ConflictPolicy) =
            ArchiveRunResult("noop", OpOutcome(request.opId, null, 0, 0, 0))
    }
}
