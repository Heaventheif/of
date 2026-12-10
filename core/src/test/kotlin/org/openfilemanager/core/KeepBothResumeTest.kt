package org.openfilemanager.core

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KeepBothResumeTest {

    private fun tempDir(): Path = Files.createTempDirectory("ofm-fop004")

    @Test
    fun `KEEP_BOTH root remap persists and resume places children under the remapped root`() {
        val root = tempDir()
        val journal = FileOpJournal(root.resolve("j"))
        val src = Files.createDirectories(root.resolve("srcdir"))
        val dst = Files.createDirectories(root.resolve("dstdir"))
        Files.writeString(src.resolve("child.txt"), "child-content")
        Files.writeString(dst.resolve("srcdir"), "conflicting file")

        val engine = FileOpEngine(
            journal = journal,
            resolveConflict = { ConflictDecision(ConflictPolicy.KEEP_BOTH, true) },
            isCancelled = { false }
        )

        runBlocking { engine.copy(listOf(src), dst, ConflictPolicy.KEEP_BOTH, opId = "opKB") }

        val items = journal.items("opKB")
        val rootItem = items.first { it.itemKind == OpItemKind.DIR_CREATE && it.extra.isEmpty() }
        val child = items.first { it.itemKind == OpItemKind.FILE }
        val remappedRoot = rootItem.dst
        assertTrue(remappedRoot != dst.resolve("srcdir").toString(),
            "KEEP_BOTH must remap the root away from the conflicting file")
        assertTrue(child.dst.startsWith(remappedRoot),
            "the child's journaled destination must live under the remapped root")
        assertTrue(Files.exists(Path.of(child.dst)))
        assertEquals("child-content", Files.readString(Path.of(child.dst)))
    }

    @Test
    fun `interrupted KEEP_BOTH resume uses the journaled remap for remaining children`() {
        val root = tempDir()
        val journal = FileOpJournal(root.resolve("j"))
        val src = Files.createDirectories(root.resolve("srcdir"))
        val dst = Files.createDirectories(root.resolve("dstdir"))
        Files.writeString(src.resolve("a.txt"), "A")
        Files.writeString(src.resolve("b.txt"), "B")
        Files.writeString(dst.resolve("srcdir"), "conflicting file")

        val remap = dst.resolve("srcdir (1)")
        Files.createDirectories(remap)
        journal.startOp(
            OpRecord(
                id = "opKB2", kind = OpKind.COPY, state = OpState.RUNNING,
                sources = listOf(src.toString()), targetDir = dst.toString(),
                createdAt = System.currentTimeMillis(),
                conflictPolicy = ConflictPolicy.KEEP_BOTH.name
            ),
            listOf(
                OpItemRecord("opKB2", 0, OpItemKind.DIR_CREATE, ItemState.DONE,
                    src.toString(), remap.toString(), extra = "", group = 0),
                OpItemRecord("opKB2", 1, OpItemKind.FILE, ItemState.PENDING,
                    src.resolve("a.txt").toString(), remap.resolve("a.txt").toString(), extra = "a.txt", group = 0),
                OpItemRecord("opKB2", 2, OpItemKind.FILE, ItemState.PENDING,
                    src.resolve("b.txt").toString(), remap.resolve("b.txt").toString(), extra = "b.txt", group = 0)
            )
        )
        journal.finishOp("opKB2", OpState.INTERRUPTED, 0, 0, 0)

        val engine = FileOpEngine(
            journal = journal,
            resolveConflict = { ConflictDecision(ConflictPolicy.KEEP_BOTH, true) }
        )
        runBlocking { engine.resume("opKB2", ConflictPolicy.KEEP_BOTH) }

        assertTrue(Files.exists(remap.resolve("a.txt")), "a.txt must be under the remapped root")
        assertTrue(Files.exists(remap.resolve("b.txt")), "b.txt must be under the remapped root")
        assertEquals("A", Files.readString(remap.resolve("a.txt")))
        assertEquals("B", Files.readString(remap.resolve("b.txt")))
        assertEquals(OpState.FINISHED, journal.op("opKB2")!!.state)
    }
}
