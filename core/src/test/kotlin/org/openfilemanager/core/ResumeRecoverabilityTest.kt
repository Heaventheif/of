package org.openfilemanager.core

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ResumeRecoverabilityTest {

    private fun newEngine(
        journal: OpJournal,
        resolveConflict: suspend (ConflictRequest) -> ConflictDecision =
            { ConflictDecision(ConflictPolicy.REPLACE, true) },
        isCancelled: () -> Boolean = { false },
        maxEnumeratedItems: Int = FileOpEngine.DEFAULT_MAX_ENUMERATED_ITEMS
    ) = FileOpEngine(
        journal = journal,
        resolveConflict = resolveConflict,
        isCancelled = isCancelled,
        maxEnumeratedItems = maxEnumeratedItems
    )

    private fun tempDir(): Path = Files.createTempDirectory("ofm-resume-test")

    private fun seedInterruptedOp(root: Path, journal: OpJournal): String {
        val src = Files.createDirectories(root.resolve("src"))
        val dst = Files.createDirectories(root.resolve("dst"))
        val opId = "op1"
        val items = listOf(
            OpItemRecord(opId, 0, OpItemKind.FILE, ItemState.DONE,
                src.resolve("f0").toString(), dst.resolve("f0").toString(), size = 3, group = 0),
            OpItemRecord(opId, 1, OpItemKind.FILE, ItemState.PENDING,
                src.resolve("f1").toString(), dst.resolve("f1").toString(), size = 3, group = 1),
            OpItemRecord(opId, 2, OpItemKind.FILE, ItemState.PENDING,
                src.resolve("f2").toString(), dst.resolve("f2").toString(), size = 3, group = 2)
        )
        journal.startOp(
            OpRecord(
                id = opId, kind = OpKind.COPY, state = OpState.RUNNING,
                sources = listOf(src.toString()), targetDir = dst.toString(),
                createdAt = System.currentTimeMillis(), totalBytes = 9,
                conflictPolicy = ConflictPolicy.SKIP.name
            ),
            items
        )
        Files.writeString(src.resolve("f0"), "aa")
        Files.writeString(src.resolve("f1"), "bb")
        Files.writeString(src.resolve("f2"), "cc")
        Files.writeString(dst.resolve("f0"), "aa")
        journal.updateItem(opId, 0, ItemState.DONE)
        journal.finishOp(opId, OpState.INTERRUPTED, 0, 0, 0)
        return opId
    }

    private fun seedMergeCappedOp(root: Path, journal: OpJournal): String {
        val src = Files.createDirectories(root.resolve("srcdir"))
        val dst = Files.createDirectories(root.resolve("dstdir"))
        repeat(3) { Files.writeString(src.resolve("f$it"), "content$it") }
        Files.writeString(dst.resolve("existing"), "x")
        val opId = "op2"
        journal.startOp(
            OpRecord(
                id = opId, kind = OpKind.MOVE, state = OpState.RUNNING,
                sources = listOf(src.toString()), targetDir = dst.toString(),
                createdAt = System.currentTimeMillis(),
                conflictPolicy = ConflictPolicy.REPLACE.name
            ),
            listOf(
                OpItemRecord(opId, 0, OpItemKind.TREE_MOVE, ItemState.PENDING,
                    src.toString(), dst.toString(), group = 0)
            )
        )
        journal.finishOp(opId, OpState.INTERRUPTED, 0, 0, 0)
        return opId
    }

    @Test
    fun `transient op-level failure during resume keeps op INTERRUPTED and recoverable`() {
        val root = tempDir()
        val journal = FileOpJournal(root.resolve("journal"))
        val opId = seedMergeCappedOp(root, journal)

        val engine = newEngine(journal, maxEnumeratedItems = 2)
        val ex = assertFailsWith<java.io.IOException> {
            runBlocking { engine.resume(opId, ConflictPolicy.REPLACE) }
        }
        assertTrue(ex.message!!.contains("enumeration exceeded"),
            "expected the enumeration-cap abort, got: $ex")

        val record = journal.op(opId)!!
        assertEquals(OpState.INTERRUPTED, record.state,
            "FOP-001: transient resume failure must finish as INTERRUPTED, was ${record.state}")

        val recoverable = OpRecovery.recoverableOps(journal.ops(), emptySet(), serviceBusy = false)
        assertTrue(recoverable.any { it.id == opId },
            "op must remain in recoverableOps() after transient resume failure")

        assertFailsWith<java.io.IOException> {
            runBlocking { engine.resume(opId, ConflictPolicy.REPLACE) }
        }
        assertEquals(OpState.INTERRUPTED, journal.op(opId)!!.state,
            "second transient resume failure must also stay INTERRUPTED")

        assertTrue(Files.exists(root.resolve("srcdir/f0")), "source must be preserved")
        assertEquals(OpState.INTERRUPTED, journal.op(opId)!!.state)
    }

    @Test
    fun `batch with the same transient failure produces the same INTERRUPTED state`() {
        val root = tempDir()
        val journal = FileOpJournal(root.resolve("journal"))
        val src = Files.createDirectories(root.resolve("srcdir"))
        val target = Files.createDirectories(root.resolve("dstdir").resolve("srcdir"))
        repeat(3) { Files.writeString(src.resolve("f$it"), "content$it") }

        val engine = newEngine(journal, maxEnumeratedItems = 2)
        assertFailsWith<java.io.IOException> {
            runBlocking { engine.move(listOf(src), target.parent, ConflictPolicy.REPLACE, opId = "opB") }
        }
        assertEquals(OpState.INTERRUPTED, journal.op("opB")!!.state,
            "batch() keeps the op INTERRUPTED on transient failure")

        val recoverable = OpRecovery.recoverableOps(journal.ops(), emptySet(), serviceBusy = false)
        assertTrue(recoverable.any { it.id == "opB" },
            "batch-aborted op must remain in recoverableOps()")
        val resumed = runCatching {
            runBlocking { newEngine(journal).resume("opB", ConflictPolicy.REPLACE) }
        }
        val stateAfter = journal.op("opB")!!.state
        if (resumed.isSuccess) {
            assertEquals(OpState.FINISHED, stateAfter,
                "a successful resume finishes the op; user files must actually land")
            assertTrue(Files.exists(root.resolve("dstdir").resolve("srcdir").resolve("f0")) ||
                Files.exists(root.resolve("dstdir/srcdir/f0")),
                "content must be moved on the completed resume")
        } else {
            assertEquals(OpState.INTERRUPTED, stateAfter,
                "a further failed resume attempt must keep the op recoverable (INTERRUPTED), not FAILED")
        }
    }

    @Test
    fun `resume completes normally when sources are fine`() {
        val root = tempDir()
        val journal = FileOpJournal(root.resolve("journal"))
        val opId = seedInterruptedOp(root, journal)

        val engine = newEngine(journal)
        val stats = runBlocking { engine.resume(opId, ConflictPolicy.SKIP) }

        val record = journal.op(opId)!!
        assertEquals(OpState.FINISHED, record.state)
        assertEquals(3, stats.ok, "expected all 3 items ok (1 pre-DONE + 2 copied), got $stats")
        assertEquals("bb", Files.readString(root.resolve("dst/f1")))
        assertEquals("cc", Files.readString(root.resolve("dst/f2")))
    }

    @Test
    fun `cancel during resume still produces CANCELLED state`() {
        val root = tempDir()
        val journal = FileOpJournal(root.resolve("journal"))
        val opId = seedInterruptedOp(root, journal)

        val engine = newEngine(journal, isCancelled = { true })
        assertFailsWith<OperationCancelledException> {
            runBlocking { engine.resume(opId, ConflictPolicy.SKIP) }
        }
        assertEquals(OpState.CANCELLED, journal.op(opId)!!.state,
            "cancellation must keep producing CANCELLED, not INTERRUPTED")
        val recoverable = OpRecovery.recoverableOps(journal.ops(), emptySet(), serviceBusy = false)
        assertFalse(recoverable.any { it.id == opId })
    }

    @Test
    fun `journal entries stay consistent after failed resume attempt`() {
        val root = tempDir()
        val journal = FileOpJournal(root.resolve("journal"))
        val opId = seedMergeCappedOp(root, journal)

        runCatching {
            runBlocking { newEngine(journal, maxEnumeratedItems = 2).resume(opId, ConflictPolicy.REPLACE) }
        }

        val items = journal.items(opId)
        assertEquals(1, items.size, "the original item must still be journaled")
        assertEquals(ItemState.RUNNING, items.first().state,
            "item must remain in the in-flight state after the aborted resume")
        val record = journal.op(opId)
        assertTrue(record != null)
        assertEquals(OpState.INTERRUPTED, record!!.state)
    }
}
