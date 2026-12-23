package org.openfilemanager.core

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpacePreflightTest {

    @Test
    fun `insufficient arithmetic is overflow safe`() {
        assertTrue(FileOpEngine.insufficient(avail = Long.MAX_VALUE, needed = Long.MAX_VALUE - 1),
            "need MAX-1 + 1 MiB overflows to a tiny number if unsaturated — must still be insufficient even at MAX avail")
        assertFalse(FileOpEngine.insufficient(avail = Long.MAX_VALUE, needed = 0L), "0 needed always fits")
        assertFalse(FileOpEngine.insufficient(avail = 10L shl 20, needed = 5L shl 20), "plenty of room passes")
        assertTrue(FileOpEngine.insufficient(avail = 5L shl 20, needed = 5L shl 20),
            "need == avail fails once 1 MiB headroom is added")
        assertTrue(FileOpEngine.insufficient(avail = 0L, needed = 1L), "zero avail with any need fails")
    }

    private fun engineWith(
        journal: FileOpJournal,
        avail: Long?,
        volumeOf: (java.nio.file.Path, java.nio.file.Path) -> Boolean = { a, b -> a.fileSystem == b.fileSystem }
    ) = FileOpEngine(
        journal = journal,
        sameVolume = volumeOf,
        usableSpaceOf = { avail }
    )

    private fun makeSrc(root: java.nio.file.Path, bytes: Long): java.nio.file.Path {
        val src = Files.createDirectories(root.resolve("src"))
        val f = src.resolve("big.bin")
        java.io.RandomAccessFile(f.toFile(), "rw").use { it.setLength(bytes) }
        return src
    }

    @Test
    fun `sufficient space allows the operation`() {
        val root = Files.createTempDirectory("ofm-sp1")
        val journal = FileOpJournal(root.resolve("j"))
        val src = makeSrc(root, 1L shl 20)
        val dst = Files.createDirectories(root.resolve("dst"))
        val engine = engineWith(journal, avail = 1L shl 30)
        val stats = kotlinx.coroutines.runBlocking {
            engine.copy(listOf(src), dst, ConflictPolicy.SKIP, opId = "opA")
        }
        assertEquals(2, stats.ok, "copy proceeds (dir + file items) when space is sufficient")
        assertTrue(Files.exists(dst.resolve("src/big.bin")))
    }

    @Test
    fun `insufficient space rejects the operation with a propagating exception`() {
        val root = Files.createTempDirectory("ofm-sp2")
        val journal = FileOpJournal(root.resolve("j"))
        val src = makeSrc(root, 8L * 1024 * 1024)
        val dst = Files.createDirectories(root.resolve("dst"))
        val engine = engineWith(journal, avail = 1L * 1024 * 1024)
        val ex = assertFailsWith<java.io.IOException>("decision must escape the preflight") {
            kotlinx.coroutines.runBlocking {
                engine.copy(listOf(src), dst, ConflictPolicy.SKIP, opId = "opB")
            }
        }
        assertTrue(ex.message!!.contains("insufficient space"), "diagnostic message preserved: ${ex.message}")
    }

    @Test
    fun `unknown space query skips preflight and allows the operation`() {
        val root = Files.createTempDirectory("ofm-sp3")
        val journal = FileOpJournal(root.resolve("j"))
        val src = makeSrc(root, 4L * 1024 * 1024)
        val dst = Files.createDirectories(root.resolve("dst"))
        val engine = engineWith(journal, avail = null)
        val stats = kotlinx.coroutines.runBlocking {
            engine.copy(listOf(src), dst, ConflictPolicy.SKIP, opId = "opC")
        }
        assertEquals(2, stats.ok, "null probe must not reject; per-item handling stays in charge")
    }

    @Test
    fun `same-volume move is not preflight-checked on the destination`() {
        val root = Files.createTempDirectory("ofm-sp4")
        val journal = FileOpJournal(root.resolve("j"))
        val src = makeSrc(root, 8L * 1024 * 1024)
        val dst = Files.createDirectories(root.resolve("dst"))
        var probeCalled = false
        val engine = FileOpEngine(
            journal = journal,
            sameVolume = { _, _ -> true },
            usableSpaceOf = { probeCalled = true; 1L * 1024 * 1024 }
        )
        kotlinx.coroutines.runBlocking {
            engine.move(listOf(src), dst, ConflictPolicy.SKIP, opId = "opD")
        }
        assertFalse(probeCalled, "same-volume move must not consult destination free space")
        assertTrue(Files.exists(dst.resolve("src/big.bin")), "move completes")
    }

    @Test
    fun `cross-volume move is preflight-checked`() {
        val root = Files.createTempDirectory("ofm-sp5")
        val journal = FileOpJournal(root.resolve("j"))
        val src = makeSrc(root, 8L * 1024 * 1024)
        val dst = Files.createDirectories(root.resolve("dst"))
        var probeCalled = false
        val engine = FileOpEngine(
            journal = journal,
            sameVolume = { _, _ -> false },
            usableSpaceOf = { probeCalled = true; 1L * 1024 * 1024 }
        )
        assertFailsWith<java.io.IOException> {
            kotlinx.coroutines.runBlocking {
                engine.move(listOf(src), dst, ConflictPolicy.SKIP, opId = "opE")
            }
        }
        assertTrue(probeCalled, "cross-volume move must consult the preflight")
    }

    @Test
    fun `rejected operation leaves no journal record`() {
        val root = Files.createTempDirectory("ofm-sp6")
        val journal = FileOpJournal(root.resolve("j"))
        val src = makeSrc(root, 8L * 1024 * 1024)
        val dst = Files.createDirectories(root.resolve("dst"))
        val engine = engineWith(journal, avail = 1L * 1024 * 1024)
        assertFailsWith<java.io.IOException> {
            kotlinx.coroutines.runBlocking {
                engine.copy(listOf(src), dst, ConflictPolicy.SKIP, opId = "opF")
            }
        }
        val rec = journal.op("opF")
        assertNull(rec, "preflight rejection happens before journal.startOp: no record expected, got $rec")
        val ops = journal.ops()
        assertTrue(ops.none { it.id == "opF" }, "recoverable list must not contain the rejected op: $ops")
    }
}
