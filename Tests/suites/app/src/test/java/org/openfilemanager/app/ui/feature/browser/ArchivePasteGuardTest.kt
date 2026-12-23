package org.openfilemanager.app.ui.feature.browser

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * REV-H4 regression tests for the pre-deletion guard of the archive
 * extract-move flow: while the extraction runs, the archive session may be
 * edited (dirty) or replaced (generation bump / another archive opened).
 * mayDeleteMovedEntries() decides BEFORE the disk mutation whether entries
 * may leave the archive; the controller calls it on Main before
 * deleteMovedEntries and again before reloading the session.
 */
class ArchivePasteGuardTest {

    private fun identity(
        generation: Long,
        archivePath: String?,
        dirty: Boolean = false
    ) = ArchiveBrowserController.ZipSessionIdentity(
        generation = generation,
        openArchivePath = archivePath,
        dirty = dirty,
        charsetUsed = Charsets.UTF_8
    )

    @Test
    fun `clean unchanged session allows deletion`() {
        val a = File("/tmp/a.zip").absolutePath
        val captured = identity(1L, a)
        val live = identity(1L, a)
        assertTrue(
            ArchiveBrowserController.mayDeleteMovedEntries(captured, live),
            "same generation, same archive, not dirty: entries may be deleted"
        )
    }

    @Test
    fun `dirty live session blocks deletion`() {
        val a = File("/tmp/a.zip").absolutePath
        val captured = identity(1L, a)
        val live = identity(1L, a, dirty = true)
        assertFalse(
            ArchiveBrowserController.mayDeleteMovedEntries(captured, live),
            "unsaved edits must never be clobbered by the background deletion"
        )
    }

    @Test
    fun `generation change blocks deletion`() {
        val a = File("/tmp/a.zip").absolutePath
        val captured = identity(1L, a)
        val live = identity(2L, a)
        assertFalse(
            ArchiveBrowserController.mayDeleteMovedEntries(captured, live),
            "a closed/reopened session must not be mutated by the old flow"
        )
    }

    @Test
    fun `another archive open blocks deletion`() {
        val a = File("/tmp/a.zip").absolutePath
        val b = File("/tmp/b.zip").absolutePath
        val captured = identity(1L, a)
        val live = identity(1L, b)
        assertFalse(
            ArchiveBrowserController.mayDeleteMovedEntries(captured, live),
            "deleting entries of archive A while B is open would mutate the wrong archive"
        )
    }

    @Test
    fun `closed archive session blocks deletion`() {
        val a = File("/tmp/a.zip").absolutePath
        val captured = identity(1L, a)
        val live = identity(2L, null)
        assertFalse(ArchiveBrowserController.mayDeleteMovedEntries(captured, live))
    }

    // -- Move-out proof (M5) -----------------------------------------------------------------

    private val archive = setOf(
        "docs/", "docs/a.txt", "docs/sub/", "docs/sub/b.txt", "docs/sub/c.txt", "top.txt"
    )

    @Test
    fun `proven file is deleted and unproven file stays`() {
        val plan = ArchiveBrowserController.planMoveOut(
            wanted = listOf("top.txt", "docs/a.txt"),
            doneNames = setOf("top.txt"),
            archiveEntries = archive
        )
        assertEquals(listOf("top.txt"), plan.deleteEntries)
        assertEquals(listOf("docs/a.txt"), plan.unproven)
    }

    @Test
    fun `fully proven directory deletes the directory entry only`() {
        val plan = ArchiveBrowserController.planMoveOut(
            wanted = listOf("docs/"),
            doneNames = setOf("docs/a.txt", "docs/sub/b.txt", "docs/sub/c.txt"),
            archiveEntries = archive
        )
        assertEquals(listOf("docs/"), plan.deleteEntries,
            "a fully proven directory is deleted as one trailing-slash entry")
        assertTrue(plan.unproven.isEmpty())
    }

    @Test
    fun `partially proven directory deletes proven files only`() {
        val plan = ArchiveBrowserController.planMoveOut(
            wanted = listOf("docs/"),
            doneNames = setOf("docs/a.txt", "docs/sub/b.txt"),
            archiveEntries = archive
        )
        assertEquals(setOf("docs/a.txt", "docs/sub/b.txt"), plan.deleteEntries.toSet())
        assertFalse("docs/" in plan.deleteEntries, "dir/ must not be deleted while c.txt is unproven")
        assertFalse("docs/sub/" in plan.deleteEntries, "nested dir/ must not be deleted while c.txt is unproven")
        assertEquals(setOf("docs/", "docs/sub/", "docs/sub/c.txt"), plan.unproven.toSet())
    }

    @Test
    fun `nested fully proven subtree is deleted while sibling stays`() {
        val plan = ArchiveBrowserController.planMoveOut(
            wanted = listOf("docs/"),
            doneNames = setOf("docs/sub/b.txt", "docs/sub/c.txt"),
            archiveEntries = archive
        )
        assertEquals(listOf("docs/sub/"), plan.deleteEntries)
        assertEquals(setOf("docs/", "docs/a.txt"), plan.unproven.toSet())
    }

    @Test
    fun `unknown directory selection never deletes anything`() {
        val plan = ArchiveBrowserController.planMoveOut(
            wanted = listOf("ghost/"),
            doneNames = emptySet(),
            archiveEntries = archive
        )
        assertTrue(plan.deleteEntries.isEmpty())
        assertEquals(listOf("ghost/"), plan.unproven)
    }
}
