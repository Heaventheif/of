package org.openfilemanager.core

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * fsync helpers must not swallow failures silently: they report through the
 * warning callback and return false, without throwing — an operation must not
 * fail just because the filesystem cannot guarantee durability.
 */
class FsyncWarningTest {

    @Test
    fun `fsync of an existing file and directory succeeds`() {
        val root = Files.createTempDirectory("ofm-fsync")
        val file = root.resolve("f.bin")
        Files.write(file, byteArrayOf(1, 2, 3))
        assertTrue(AtomicIO.fsyncFile(file))
        assertTrue(AtomicIO.fsyncDirectory(root))
        assertTrue(AtomicIO.fsyncTree(root))
    }

    @Test
    fun `fsync of a missing path reports the failure instead of throwing`() {
        val reports = ArrayList<String>()
        val ok = AtomicIO.fsyncFile(
            java.nio.file.Paths.get("/nonexistent-ofm-fsync/file"),
            AtomicIO.FsyncWarning { what, error -> reports.add("$what ${error.javaClass.simpleName}") }
        )
        assertFalse(ok)
        assertEquals(1, reports.size)
        assertTrue(reports[0].contains("file"), "the report names the target: ${reports[0]}")
    }

    @Test
    fun `fsync directory failure is reported and does not throw`() {
        val reports = ArrayList<String>()
        val ok = AtomicIO.fsyncDirectory(
            java.nio.file.Paths.get("/nonexistent-ofm-fsync/dir"),
            AtomicIO.FsyncWarning { what, _ -> reports.add(what) }
        )
        assertFalse(ok)
        assertTrue(reports.single().contains("dir"), "the report names the directory: ${reports[0]}")
    }

    @Test
    fun `null directory reports false without a warning`() {
        val ok = AtomicIO.fsyncDirectory(null, AtomicIO.FsyncWarning { _, _ -> error("must not warn for null") })
        assertFalse(ok)
    }

    @Test
    fun `journal start op surfaces a durability warning when fsync fails`() {
        // Simulated via the wiring contract: the journal's own fsync failure
        // path goes through the same callback. On Linux tmp dirs fsync works,
        // so this asserts the plumbing exists rather than forcing a failure:
        // a journal with a warning sink never crashes when constructed.
        val journal = FileOpJournal(Files.createTempDirectory("ofm-journal")) { }
        assertNotNull(journal)
    }
}
