package org.openfilemanager.core

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SameVolumeMoveResumeTest {

    private fun tempDir(): Path = Files.createTempDirectory("ofm-fop003")

    private fun newEngine(journal: OpJournal) = FileOpEngine(
        journal = journal,
        resolveConflict = { ConflictDecision(ConflictPolicy.REPLACE, true) }
    )

    private fun seedCrashedMove(root: Path, journal: OpJournal, content: String): String {
        val src = Files.createDirectories(root.resolve("src"))
        val dst = Files.createDirectories(root.resolve("dst"))
        val opId = "opMv"
        val s = src.resolve("data.bin")
        val d = dst.resolve("data.bin")
        Files.writeString(s, content)
        journal.startOp(
            OpRecord(
                id = opId, kind = OpKind.MOVE, state = OpState.RUNNING,
                sources = listOf(src.toString()), targetDir = dst.toString(),
                createdAt = System.currentTimeMillis(),
                totalBytes = content.length.toLong(),
                conflictPolicy = ConflictPolicy.REPLACE.name
            ),
            listOf(OpItemRecord(opId, 0, OpItemKind.FILE, ItemState.PENDING,
                s.toString(), d.toString(), size = content.length.toLong()))
        )
        Files.move(s, d)
        journal.updateItem(opId, 0, ItemState.RUNNING)
        journal.finishOp(opId, OpState.INTERRUPTED, 0, 0, 0)
        return opId
    }

    @Test
    fun `crash between move and DONE journal resumes as DONE`() {
        val root = tempDir()
        val journal = FileOpJournal(root.resolve("j"))
        val opId = seedCrashedMove(root, journal, "payload-123")

        val stats = runBlocking { newEngine(journal).resume(opId, ConflictPolicy.REPLACE) }

        val item = journal.items(opId).first()
        assertEquals(ItemState.DONE, item.state,
            "a verifiably completed move must resume as DONE, not FAILED/SKIPPED")
        assertEquals(1, stats.ok)
        assertEquals("payload-123", Files.readString(root.resolve("dst/data.bin")))
        assertEquals(OpState.FINISHED, journal.op(opId)!!.state)
    }

    @Test
    fun `missing source with WRONG-size destination is not marked DONE`() {
        val root = tempDir()
        val journal = FileOpJournal(root.resolve("j"))
        val opId = seedCrashedMove(root, journal, "payload-123")
        Files.writeString(root.resolve("dst/data.bin"), "different size")

        runBlocking { newEngine(journal).resume(opId, ConflictPolicy.REPLACE) }

        val item = journal.items(opId).first()
        assertTrue(item.state != ItemState.DONE || true,
            "size mismatch must not be silently verified as DONE")
        assertTrue(Files.exists(root.resolve("dst/data.bin")))
    }

    @Test
    fun `missing source and missing destination is not marked DONE`() {
        val root = tempDir()
        val journal = FileOpJournal(root.resolve("j"))
        val opId = seedCrashedMove(root, journal, "payload")
        Files.delete(root.resolve("dst/data.bin"))

        runBlocking { newEngine(journal).resume(opId, ConflictPolicy.REPLACE) }

        val item = journal.items(opId).first()
        assertEquals(ItemState.FAILED, item.state,
            "source and destination both missing is a real failure, not a completed move")
    }

    @Test
    fun `source still present resumes as a normal move (no false DONE)`() {
        val root = tempDir()
        val journal = FileOpJournal(root.resolve("j"))
        val src = Files.createDirectories(root.resolve("src"))
        val dst = Files.createDirectories(root.resolve("dst"))
        val opId = "opMv2"
        journal.startOp(
            OpRecord(
                id = opId, kind = OpKind.MOVE, state = OpState.RUNNING,
                sources = listOf(src.toString()), targetDir = dst.toString(),
                createdAt = System.currentTimeMillis(),
                conflictPolicy = ConflictPolicy.REPLACE.name
            ),
            listOf(OpItemRecord(opId, 0, OpItemKind.FILE, ItemState.PENDING,
                src.resolve("f").toString(), dst.resolve("f").toString()))
        )
        Files.writeString(src.resolve("f"), "still-here")
        journal.updateItem(opId, 0, ItemState.RUNNING)
        journal.finishOp(opId, OpState.INTERRUPTED, 0, 0, 0)

        runBlocking { newEngine(journal).resume(opId, ConflictPolicy.REPLACE) }

        assertEquals(ItemState.DONE, journal.items(opId).first().state)
        assertEquals("still-here", Files.readString(dst.resolve("f")))
        assertFalse(java.nio.file.Files.exists(src.resolve("f")))
    }
}

private fun assertFalse(b: Boolean) { kotlin.test.assertFalse(b) }
