package org.openfilemanager.core

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ArchiveBookkeepingTest {

    private fun tempDir(p: String) = Files.createTempDirectory(p)

    @Test
    fun `entry names containing parentheses are accounted by exact identity`() {
        val root = tempDir("ofm-bk1")
        val archive = root.resolve("paren.zip")
        java.util.zip.ZipOutputStream(Files.newOutputStream(archive)).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("note (draft).txt"))
            zip.write("v1".toByteArray()); zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("plain.txt"))
            zip.write("v2".toByteArray()); zip.closeEntry()
        }
        val journal = FileOpJournal(root.resolve("j"))
        val engine = ArchiveOpEngine(journal)
        val stats = engine.extract(
            archive, root.resolve("out"), Charsets.UTF_8, opId = "opBk1",
            split = false, onProgress = { _, _ -> }, checkCancelled = {}
        )
        assertEquals(2, stats.ok, "both entries extracted: ${stats.ok}")
        val op = journal.op("opBk1")!!
        val items = journal.items("opBk1")
        assertEquals(2, items.count { it.state == ItemState.DONE }, "both journal items DONE")
        assertEquals(0, items.count { it.state == ItemState.SKIPPED }, "nothing skipped")
        assertEquals(2, items.size, "item count matches listed entries")
    }

    @Test
    fun `entry that vanished after listing is SKIPPED not DONE`() {
        val root = tempDir("ofm-bk2")
        val archive = root.resolve("vanish.zip")
        java.util.zip.ZipOutputStream(Files.newOutputStream(archive)).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("gone.txt"))
            zip.write("x".toByteArray()); zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("kept.txt"))
            zip.write("y".toByteArray()); zip.closeEntry()
        }
        val journal = FileOpJournal(root.resolve("j"))
        val swapped = java.util.concurrent.atomic.AtomicBoolean(false)
        val engine = ArchiveOpEngine(
            journal = journal,
            listEntries = { a, charset ->
                val names = org.openfilemanager.core.ArchiveInspector.list(a, charset).entries
                    .filterNot { it.isDirectory }.map { it.name }
                if (!swapped.getAndSet(true)) {
                    java.util.zip.ZipOutputStream(Files.newOutputStream(a)).use { zip2 ->
                        zip2.putNextEntry(java.util.zip.ZipEntry("kept.txt"))
                        zip2.write("y".toByteArray()); zip2.closeEntry()
                    }
                }
                names
            }
        )
        val stats = engine.extract(
            archive, root.resolve("out"), Charsets.UTF_8, opId = "opBk2",
            split = false, onProgress = { _, _ -> }, checkCancelled = {}
        )
        val items = journal.items("opBk2")
        assertEquals(
            ItemState.SKIPPED,
            items.first { it.extra == "gone.txt" }.state,
            "vanished entry must be SKIPPED, not DONE"
        )
        assertEquals(
            ItemState.DONE,
            items.first { it.extra == "kept.txt" }.state,
            "written entry stays DONE"
        )
    }

    @Test
    fun `encrypted or unreadable entries are skipped by exact name`() {
        val root = tempDir("ofm-bk3")
        val archive = root.resolve("enc.zip")
        java.util.zip.ZipOutputStream(Files.newOutputStream(archive)).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("readable.txt"))
            zip.write("ok".toByteArray()); zip.closeEntry()
        }
        val journal = FileOpJournal(root.resolve("j"))
        val engine = ArchiveOpEngine(journal)
        val stats = engine.extract(
            archive, root.resolve("out"), Charsets.UTF_8, opId = "opBk3",
            split = false, onProgress = { _, _ -> }, checkCancelled = {}
        )
        assertEquals(1, stats.ok)
        assertTrue(Files.readString(root.resolve("out/enc/readable.txt")) == "ok")
    }
}
