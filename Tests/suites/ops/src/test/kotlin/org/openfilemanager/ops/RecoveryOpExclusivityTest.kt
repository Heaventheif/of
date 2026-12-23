package org.openfilemanager.ops

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import org.openfilemanager.core.ConflictPolicy
import org.openfilemanager.core.FileOpStats
import org.openfilemanager.core.OpState
import org.openfilemanager.ops.history.OperationHistoryStore
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Recovery passes and operation execution must be mutually exclusive: a
 * REPLACE move first relocates the original to a backup and only then moves
 * the new item in. If a recovery pass with a stale active-ops snapshot
 * reconciles in that window it restores the backup over the target and the
 * live operation fails with a misleading "original content kept at ..."
 * message. [org.openfilemanager.ops.OpsCenter.withOpLock] is the lock that
 * makes the interleaving impossible.
 */
class RecoveryOpExclusivityTest {

    private val plainMessages = object : OpMessages {
        override fun kindLabel(request: OpRequest): String = "move"
        override fun summary(label: String, stats: FileOpStats): String = "summary ok=${stats.ok}"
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

    private val plainText = object : OpsTextProvider {
        override fun resolveRecordMessage(raw: String): String = raw
        override fun recoveryFailed(detail: String): String = "recovery failed: $detail"
        override fun replaceBackupRestored(): String = "replace backup restored"
        override fun replaceBackupKept(): String = "replace backup kept"
    }

    /**
     * Runs every dispatched block inline, but defers the block with number
     * [gateIndex] until [gate] opens, so a recovery pass can be frozen at an
     * exact point. Block numbering: 1 = result scan, 2 = journal listing,
     * 3 = replace-backup reconcile (see OpsCenter.refreshRecoverableLocked).
     */
    private class GatedDispatcher(val gateIndex: Int, val gate: CountDownLatch) : CoroutineDispatcher() {
        val dispatchCount = AtomicInteger()
        val gateArmed = CountDownLatch(1)

        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            val n = dispatchCount.incrementAndGet()
            if (n == gateIndex) {
                Thread({
                    gateArmed.countDown()
                    assertTrue(gate.await(60, TimeUnit.SECONDS), "gate must be released by the test")
                    block.run()
                }, "gated-block-$n").apply { isDaemon = true }.start()
            } else {
                block.run()
            }
        }
    }

    private fun tempRoot(): java.io.File =
        Files.createTempDirectory("ofm-recovery-race").toFile().also { it.deleteOnExit() }

    private fun newCenter(
        root: java.io.File,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): OpsCenter = OpsCenter(
        opsDir = java.io.File(root, "ops"),
        messages = plainText,
        operationHistory = OperationHistoryStore(root),
        ioDispatcher = ioDispatcher,
        log = { _, _, _ -> }
    )

    /**
     * A move hook that pauses the REPLACE exactly between "original moved to
     * the backup" (first move) and "new item moved in" (second move).
     */
    private class PausingMove(
        val firstDone: CountDownLatch,
        val releaseSecond: CountDownLatch
    ) : (Path, Path, Boolean) -> Unit {
        val invocations = AtomicInteger()

        override fun invoke(src: Path, dst: Path, replace: Boolean) {
            if (invocations.incrementAndGet() == 1) {
                Files.move(src, dst)
                firstDone.countDown()
            } else {
                assertTrue(releaseSecond.await(60, TimeUnit.SECONDS), "op must be released by the test")
                Files.move(src, dst)
            }
        }
    }

    private fun startOrchestrator(
        root: java.io.File,
        center: OpsCenter,
        moveStep: ((Path, Path, Boolean) -> Unit)?
    ): Pair<FileOpOrchestrator, CoroutineScope> {
        val scope = CoroutineScope(Dispatchers.IO + Job())
        val orchestrator = FileOpOrchestrator(
            scope = scope,
            filesRoot = root,
            hub = center,
            conflictPolicy = { ConflictPolicy.REPLACE },
            archive = object : ArchiveOpRunner {
                override suspend fun runCompress(request: OpRequest.Compress) =
                    error("archive path not exercised by this suite")

                override suspend fun runExtract(request: OpRequest.Extract, policy: ConflictPolicy) =
                    error("archive path not exercised by this suite")
            },
            messages = plainMessages,
            sameVolume = { a, b -> a.fileSystem == b.fileSystem }
        )
        orchestrator.moveStep = moveStep
        orchestrator.start()
        return orchestrator to scope
    }

    /** Replaces the existing file dst/x with the directory work/x via REPLACE. */
    private fun replaceFixture(root: java.io.File): Triple<java.io.File, java.io.File, String> {
        val srcDir = root.resolve("work/x").apply { mkdirs() }
        srcDir.resolve("inner.txt").writeText("new content")
        val dstDir = root.resolve("dst").apply { mkdirs() }
        dstDir.resolve("x").writeText("original content")
        return Triple(srcDir, dstDir, "original content")
    }

    /**
     * Deterministically waits for the op to reach any terminal phase by
     * observing the state board's StateFlow (no polling, no sleeps; the
     * timeout is a failure guard only).
     */
    private fun awaitTerminal(center: OpsCenter, opId: String, timeoutMs: Long = 30_000) {
        runBlocking {
            withTimeout(timeoutMs) {
                center.stateBoard.states.first { it[opId]?.phase?.isTerminal == true }
            }
        }
    }

    private fun publishedMessages(center: OpsCenter): List<String> =
        center.pendingResults.value.map { it.message }

    private fun backupFilesIn(dstDir: java.io.File): List<java.io.File> =
        dstDir.listFiles { f -> f.name.startsWith(".fm-replaced-") }.orEmpty().toList()

    @Test
    fun `recovery pass cannot run while an operation is paused mid-replace`() {
        val root = tempRoot()
        val center = newCenter(root)
        val (srcDir, dstDir, _) = replaceFixture(root)
        val opRelease = CountDownLatch(1)
        val move = PausingMove(firstDone = CountDownLatch(1), releaseSecond = opRelease)
        val (orchestrator, scope) = startOrchestrator(root, center, moveStep = move)

        assertTrue(
            orchestrator.submit(OpRequest.Move(listOf(srcDir.toPath()), dstDir.toPath(), "race1"), 0L)
        )
        assertTrue(move.firstDone.await(30, TimeUnit.SECONDS), "op must reach the mid-replace pause")
        val backup = backupFilesIn(dstDir).singleOrNull()
        assertTrue(backup != null && backup.isFile, "original must already sit in the backup")
        assertFalse(dstDir.resolve("x").exists(), "target must not exist between the two moves")

        // The operation holds the op lock for its whole run, so a concurrent
        // recovery pass must not be able to complete (let alone reconcile)
        // while the original is parked in the backup.
        val refreshJob = scope.launch(start = CoroutineStart.UNDISPATCHED) { center.refreshRecoverable() }
        val completedEarly = runBlocking {
            withTimeoutOrNull(500) {
                refreshJob.join()
                true
            }
        }
        assertNull(completedEarly, "recovery pass must not complete while an operation is mid-replace")
        assertTrue(backup.isFile, "recovery must not have consumed the backup")
        assertFalse(dstDir.resolve("x").exists(), "recovery must not have restored the backup early")

        opRelease.countDown()
        awaitTerminal(center, "race1")
        runBlocking { withTimeoutOrNull(30_000) { refreshJob.join(); true } }

        assertEquals(OpState.FINISHED, center.journal.op("race1")?.state)
        assertTrue(dstDir.resolve("x").isDirectory, "the new directory must be in place")
        assertEquals("new content", dstDir.resolve("x/inner.txt").readText())
        assertTrue(
            publishedMessages(center).none { it.contains("kept at") },
            "no misleading rollback-failure message: ${publishedMessages(center)}"
        )
        assertTrue(backupFilesIn(dstDir).isEmpty(), "the consumed backup must be cleaned up")
        scope.cancel()
    }

    @Test
    fun `operation cannot start mid-recovery-pass with a stale active snapshot`() {
        val root = tempRoot()
        val gate = CountDownLatch(1)
        val gated = GatedDispatcher(gateIndex = 3, gate = gate)
        val center = newCenter(root, ioDispatcher = gated)
        val (srcDir, dstDir, _) = replaceFixture(root)
        val midReplace = CountDownLatch(1)
        val moveStep = { src: Path, dst: Path, replace: Boolean ->
            Files.move(src, dst)
            midReplace.countDown()
        }
        val (orchestrator, scope) = startOrchestrator(root, center, moveStep = moveStep)

        // Freeze the recovery pass after the active-ops snapshot but before
        // the replace-backup reconcile: the snapshot is stale the moment any
        // operation starts.
        val refreshJob = scope.launch(start = CoroutineStart.UNDISPATCHED) { center.refreshRecoverable() }
        assertTrue(gated.gateArmed.await(30, TimeUnit.SECONDS), "recovery pass must reach the reconcile")

        assertTrue(
            orchestrator.submit(OpRequest.Move(listOf(srcDir.toPath()), dstDir.toPath(), "race2"), 0L),
            "submission is accepted; it must simply wait for the lock"
        )
        val startedDuringPass = midReplace.await(500, TimeUnit.MILLISECONDS)
        assertFalse(startedDuringPass, "operation must not run while the recovery pass holds the lock")
        assertNull(center.journal.op("race2"), "operation must not touch the journal during the pass")

        gate.countDown()
        awaitTerminal(center, "race2")
        runBlocking { withTimeoutOrNull(30_000) { refreshJob.join(); true } }

        assertEquals(OpState.FINISHED, center.journal.op("race2")?.state)
        assertTrue(dstDir.resolve("x").isDirectory, "the new directory must be in place")
        assertEquals("new content", dstDir.resolve("x/inner.txt").readText())
        assertTrue(
            publishedMessages(center).none { it.contains("kept at") },
            "no misleading rollback-failure message: ${publishedMessages(center)}"
        )
        assertTrue(backupFilesIn(dstDir).isEmpty(), "no leftover backups")
        scope.cancel()
    }
}
