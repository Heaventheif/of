package org.openfilemanager.core

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Regression tests for REV-H1: copying (or cross-volume moving) a file into a
 * destination whose parent directory does not exist yet must create the parent
 * and succeed, while a parent that is an existing regular file must still fail
 * with DESTINATION_IS_FILE.
 */
class CopyMissingParentTest {

    @Test
    fun `copy into a non-existent destination directory creates parents and succeeds`() {
        val root = Files.createTempDirectory("ofm-cmp001")
        val src = root.resolve("a.txt")
        Files.write(src, "payload".toByteArray())
        // targetDir does not exist: engine.batch() only creates it, the
        // missing-parent fix under test is in copyOne's parent guard.
        val targetDir = root.resolve("fresh").resolve("nested").resolve("deeper")
        val journal = FileOpJournal(root.resolve("j"))
        val engine = FileOpEngine(journal = journal)
        val stats = kotlinx.coroutines.runBlocking {
            engine.copy(listOf(src), targetDir, ConflictPolicy.SKIP, opId = "opParent")
        }

        assertEquals(1, stats.ok, "copy must succeed: $stats")
        assertEquals(0, stats.failed)
        assertTrue(Files.isRegularFile(targetDir.resolve("a.txt")), "file must land under $targetDir")
        assertEquals("payload", Files.readAllBytes(targetDir.resolve("a.txt")).decodeToString())
    }

    @Test
    fun `move into a non-existent destination directory creates parents and succeeds`() {
        val root = Files.createTempDirectory("ofm-cmp002")
        val src = root.resolve("b.txt")
        Files.write(src, "payload".toByteArray())
        val targetDir = root.resolve("fresh")
        val journal = FileOpJournal(root.resolve("j"))
        val engine = FileOpEngine(journal = journal)
        val stats = kotlinx.coroutines.runBlocking {
            engine.move(listOf(src), targetDir, ConflictPolicy.SKIP, opId = "opMoveParent")
        }

        assertEquals(1, stats.ok, "move must succeed: $stats")
        assertTrue(Files.isRegularFile(targetDir.resolve("b.txt")), "file must land under $targetDir")
        assertFalse(Files.exists(src), "source must be gone after a move")
    }

    @Test
    fun `copy whose parent path is an existing regular file still fails with DestinationIsFile`() {
        val root = Files.createTempDirectory("ofm-cmp003")
        val src = root.resolve("c.txt")
        Files.write(src, "payload".toByteArray())
        // "blocker" is a regular file used as the target directory: batch()
        // refuses it early (FileAlreadyExistsException), so drive the executor
        // group directly to exercise the copyOne parent guard.
        val blocker = root.resolve("blocker")
        Files.write(blocker, "not a directory".toByteArray())
        val dst = blocker.resolve("c.txt")
        val journal = FileOpJournal(root.resolve("j"))
        val engine = FileOpEngine(journal = journal)
        val stats = kotlinx.coroutines.runBlocking {
            engine.copyGroupProbe(src, dst)
        }
        assertEquals(1, stats.failed, "copy must fail: $stats")
        assertTrue(Files.exists(src), "source must be untouched")
    }

    @Test
    fun `copy failure message for a regular-file parent is the DestinationIsFile code`() {
        val root = Files.createTempDirectory("ofm-cmp004")
        val src = root.resolve("d.txt")
        Files.write(src, "payload".toByteArray())
        val blocker = root.resolve("blocker2")
        Files.write(blocker, "x".toByteArray())
        val dst = blocker.resolve("d.txt")
        val rootJournal = root.resolve("j")
        val journal = FileOpJournal(rootJournal)
        val engine = FileOpEngine(journal = journal)
        kotlinx.coroutines.runBlocking {
            engine.copyGroupProbe(src, dst, opId = "opMsgCheck")
        }

        val journalText = Files.readAllLines(rootJournal.resolve("op-opMsgCheck.log"))
            .joinToString("\n")
        assertTrue(
            journalText.contains("DESTINATION_IS_FILE"),
            "journal must record the typed DestinationIsFile failure: $journalText"
        )
    }
}
