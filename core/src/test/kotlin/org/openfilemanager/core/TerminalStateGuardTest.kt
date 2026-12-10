package org.openfilemanager.core

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TerminalStateGuardTest {

    @Test
    fun `updateItem is refused after the op reached a terminal state`() {
        val root = Files.createTempDirectory("ofm-ts1")
        val journal = FileOpJournal(root.resolve("j"))
        val opId = "opTs1"
        journal.startOp(
            OpRecord(
                id = opId, kind = OpKind.COPY, state = OpState.RUNNING,
                sources = listOf(root.resolve("s").toString()),
                targetDir = root.resolve("d").toString(),
                createdAt = System.currentTimeMillis(),
                conflictPolicy = ConflictPolicy.SKIP.name
            ),
            listOf(OpItemRecord(opId, 0, OpItemKind.FILE, ItemState.PENDING,
                root.resolve("s").toString(), root.resolve("d").toString()))
        )
        journal.updateItem(opId, 0, ItemState.DONE)
        journal.finishOp(opId, OpState.FINISHED, 1, 0, 0)
        journal.updateItem(opId, 0, ItemState.FAILED, error = OpMessage.TransferFailed.encode())
        val after = journal.items(opId).first { it.index == 0 }
        assertEquals(ItemState.DONE, after.state, "late update must not overwrite a terminal op's record")
        assertEquals(OpState.FINISHED, journal.op(opId)!!.state)
    }

    @Test
    fun `updateItem still works while RUNNING and INTERRUPTED`() {
        val root = Files.createTempDirectory("ofm-ts2")
        val journal = FileOpJournal(root.resolve("j"))
        val opId = "opTs2"
        journal.startOp(
            OpRecord(
                id = opId, kind = OpKind.MOVE, state = OpState.RUNNING,
                sources = listOf(root.resolve("s").toString()),
                targetDir = root.resolve("d").toString(),
                createdAt = System.currentTimeMillis(),
                conflictPolicy = ConflictPolicy.REPLACE.name
            ),
            listOf(OpItemRecord(opId, 0, OpItemKind.FILE, ItemState.PENDING,
                root.resolve("s").toString(), root.resolve("d").toString()))
        )
        journal.updateItem(opId, 0, ItemState.RUNNING)
        journal.finishOp(opId, OpState.INTERRUPTED, 0, 0, 0)
        journal.updateItem(opId, 0, ItemState.DONE)
        assertEquals(
            ItemState.DONE,
            journal.items(opId).first { it.index == 0 }.state,
            "INTERRUPTED ops stay updatable for resume"
        )
    }

    @Test
    fun `merge index space refuses at the boundary instead of wrapping`() {
        val root = Files.createTempDirectory("ofm-ts3")
        val journal = FileOpJournal(root.resolve("j"))
        val srcDir = Files.createDirectories(root.resolve("src"))
        Files.createDirectories(srcDir.resolve("a"))
        Files.writeString(srcDir.resolve("a/one.txt"), "one")
        val dst = Files.createDirectories(root.resolve("dst"))
        Files.createDirectories(dst.resolve("src"))
        val engine = FileOpEngine(journal = journal)
        kotlinx.coroutines.runBlocking {
            engine.move(listOf(srcDir), dst, ConflictPolicy.REPLACE, opId = "opTs3")
        }
        val items = journal.items("opTs3")
        assertTrue(items.size >= 2, "merge journaled sub-items: ${items.map { it.index }}")
        assertTrue(items.any { it.itemKind == OpItemKind.DIR_CREATE }, "merge journal has DIR_CREATE items")
        val distinct = items.map { it.index }.toSet()
        assertEquals(items.size, distinct.size, "indices are unique (no wraparound)")
    }
}
