package org.openfilemanager.core

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpacePreflightMultiSourceTest {

    private fun item(index: Int, group: Int, size: Long) = OpItemRecord(
        opId = "op", index = index, group = group,
        itemKind = OpItemKind.FILE, state = ItemState.PENDING,
        src = "src$index", dst = "dst$index", size = size
    )

    @Test
    fun `saturatedSumOf detects Long overflow instead of wrapping`() {
        assertEquals(0L, FileOpEngine.saturatedSumOf(emptySequence()))
        assertEquals(7L, FileOpEngine.saturatedSumOf(sequenceOf(3L, 4L)))
        assertEquals(Long.MAX_VALUE, FileOpEngine.saturatedSumOf(sequenceOf(Long.MAX_VALUE)))
        assertNull(FileOpEngine.saturatedSumOf(sequenceOf(Long.MAX_VALUE, 1L)), "MAX + 1 must not wrap")
        assertNull(
            FileOpEngine.saturatedSumOf(sequenceOf(Long.MAX_VALUE - 1, 2L)),
            "MAX-1 + 2 must not wrap"
        )
        assertNull(FileOpEngine.saturatedSumOf(sequenceOf(-1L)), "negative size is unrepresentable")
        assertEquals(
            Long.MAX_VALUE,
            FileOpEngine.saturatedSumCapped(sequenceOf(Long.MAX_VALUE - 1, 2L, 5L)),
            "capped sum saturates for progress use"
        )
    }

    @Test
    fun `requiredBytes counts only cross-volume groups for MOVE, independent of order`() {
        val items = listOf(item(0, 0, 8L shl 20), item(1, 1, 1L shl 20))
        val crossOnlyGroup1: (Int) -> Boolean = { it == 1 }
        assertEquals(1L shl 20, FileOpEngine.requiredBytes(OpKind.MOVE, items, crossOnlyGroup1))
        val reversed = listOf(item(0, 1, 1L shl 20), item(1, 0, 8L shl 20))
        assertEquals(1L shl 20, FileOpEngine.requiredBytes(OpKind.MOVE, reversed, crossOnlyGroup1))
    }

    @Test
    fun `requiredBytes counts every group for COPY and none for DELETE`() {
        val items = listOf(item(0, 0, 8L shl 20), item(1, 1, 1L shl 20), item(2, 1, 2L shl 20))
        assertEquals(
            11L shl 20,
            FileOpEngine.requiredBytes(OpKind.COPY, items) { false },
            "COPY needs room for all sources even when a per-group predicate says no"
        )
        assertEquals(0L, FileOpEngine.requiredBytes(OpKind.DELETE, items) { true })
    }

    @Test
    fun `requiredBytes returns null when the total exceeds Long MAX_VALUE`() {
        val items = listOf(item(0, 0, Long.MAX_VALUE), item(1, 1, 1L))
        assertNull(FileOpEngine.requiredBytes(OpKind.COPY, items) { true })
        val mixed = listOf(
            item(0, 0, 9L shl 30),
            item(1, 1, Long.MAX_VALUE),
            item(2, 1, 1L)
        )
        assertNull(FileOpEngine.requiredBytes(OpKind.MOVE, mixed) { it == 1 })
    }

    private fun makeSrc(root: Path, dirName: String, bytes: Long): Path {
        val src = Files.createDirectories(root.resolve(dirName))
        java.io.RandomAccessFile(src.resolve("big.bin").toFile(), "rw").use { it.setLength(bytes) }
        return src
    }

    private fun mixedEngine(journal: FileOpJournal, avail: Long?) = FileOpEngine(
        journal = journal,
        sameVolume = { a, _ -> a.toString().contains("samevol-src") },
        usableSpaceOf = { avail }
    )

    @Test
    fun `move with first source same-volume and second cross-volume is still preflight-checked`() {
        val root = Files.createTempDirectory("ofm-fop7-a")
        val journal = FileOpJournal(root.resolve("j"))
        val same = makeSrc(root, "samevol-src", 8L * 1024 * 1024)
        val cross = makeSrc(root, "crossvol-src", 8L * 1024 * 1024)
        val dst = Files.createDirectories(root.resolve("dst"))
        val engine = mixedEngine(journal, avail = 1L * 1024 * 1024)
        val ex = assertFailsWith<java.io.IOException> {
            kotlinx.coroutines.runBlocking {
                engine.move(listOf(same, cross), dst, ConflictPolicy.SKIP, opId = "opMixA")
            }
        }
        assertTrue(ex.message!!.contains("insufficient space"), "must reject for space: ${ex.message}")
        assertNull(journal.op("opMixA"), "rejection precedes journal.startOp")
    }

    @Test
    fun `move with first source cross-volume and second same-volume is preflight-checked`() {
        val root = Files.createTempDirectory("ofm-fop7-b")
        val journal = FileOpJournal(root.resolve("j"))
        val same = makeSrc(root, "samevol-src", 8L * 1024 * 1024)
        val cross = makeSrc(root, "crossvol-src", 8L * 1024 * 1024)
        val dst = Files.createDirectories(root.resolve("dst"))
        val engine = mixedEngine(journal, avail = 1L * 1024 * 1024)
        val ex = assertFailsWith<java.io.IOException> {
            kotlinx.coroutines.runBlocking {
                engine.move(listOf(cross, same), dst, ConflictPolicy.SKIP, opId = "opMixB")
            }
        }
        assertTrue(ex.message!!.contains("insufficient space"), "must reject for space: ${ex.message}")
        assertNull(journal.op("opMixB"), "rejection precedes journal.startOp")
    }

    @Test
    fun `mixed move that only needs same-volume room for the large source passes`() {
        val root = Files.createTempDirectory("ofm-fop7-c")
        val journal = FileOpJournal(root.resolve("j"))
        val same = makeSrc(root, "samevol-src", 8L * 1024 * 1024)
        val cross = makeSrc(root, "crossvol-src", 1L * 1024 * 1024)
        val dst = Files.createDirectories(root.resolve("dst"))
        val engine = mixedEngine(journal, avail = 4L * 1024 * 1024)
        val stats = kotlinx.coroutines.runBlocking {
            engine.move(listOf(same, cross), dst, ConflictPolicy.SKIP, opId = "opMixC")
        }
        assertEquals(3, stats.ok, "both sources move: same-volume tree rename (1 item) + cross-volume copy (dir+file)")
        assertTrue(Files.exists(dst.resolve("samevol-src/big.bin")))
        assertTrue(Files.exists(dst.resolve("crossvol-src/big.bin")))
    }

    @Test
    fun `single cross-volume source move is preflight-checked`() {
        val root = Files.createTempDirectory("ofm-fop7-d")
        val journal = FileOpJournal(root.resolve("j"))
        val cross = makeSrc(root, "crossvol-src", 8L * 1024 * 1024)
        val dst = Files.createDirectories(root.resolve("dst"))
        val engine = mixedEngine(journal, avail = 1L * 1024 * 1024)
        assertFailsWith<java.io.IOException> {
            kotlinx.coroutines.runBlocking {
                engine.move(listOf(cross), dst, ConflictPolicy.SKIP, opId = "opMixD")
            }
        }
    }

    @Test
    fun `copy of multiple sources on the same volume sums every source`() {
        val root = Files.createTempDirectory("ofm-fop7-e")
        val journal = FileOpJournal(root.resolve("j"))
        val a = makeSrc(root, "a-src", 3L * 1024 * 1024)
        val b = makeSrc(root, "b-src", 3L * 1024 * 1024)
        val dst = Files.createDirectories(root.resolve("dst"))
        val engine = FileOpEngine(journal = journal, usableSpaceOf = { 5L * 1024 * 1024 })
        val ex = assertFailsWith<java.io.IOException> {
            kotlinx.coroutines.runBlocking {
                engine.copy(listOf(a, b), dst, ConflictPolicy.SKIP, opId = "opMixE")
            }
        }
        assertTrue(ex.message!!.contains("insufficient space"), "${ex.message}")
    }
}
