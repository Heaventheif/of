package org.openfilemanager.core

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The streaming in-flight-path check used by the provider write guard. */
class OpJournalTouchesTest {

    private fun tempDir() = Files.createTempDirectory("ofm-touches")

    @Test
    fun `touches matches item src, dst and paths inside item directories`() {
        val dir = tempDir()
        val journal = FileOpJournal(dir)
        journal.startOp(
            OpRecord("opT", OpKind.MOVE, OpState.RUNNING, listOf("/src"), "/dst", 1L),
            listOf(
                OpItemRecord("opT", 0, OpItemKind.FILE, ItemState.RUNNING, "/src/a.txt", "/dst/a.txt"),
                OpItemRecord("opT", 1, OpItemKind.TREE_MOVE, ItemState.RUNNING, "/src/dir", "/dst/dir")
            )
        )
        assertTrue(journal.touches("opT", "/src/a.txt"), "src match")
        assertTrue(journal.touches("opT", "/dst/a.txt"), "dst match")
        assertTrue(journal.touches("opT", "/src/dir/inner.txt"), "path inside a moved tree")
        assertFalse(journal.touches("opT", "/elsewhere.txt"), "unrelated file")
        assertFalse(journal.touches("opT", "/src/dirX/file.txt"), "same-prefix directory is not a match")
        assertFalse(journal.touches("missing-op", "/src/a.txt"), "missing op touches nothing")
    }

    @Test
    fun `default implementation agrees with the streaming one`() {
        val dir = tempDir()
        val journal = FileOpJournal(dir)
        journal.startOp(
            OpRecord("opD", OpKind.COPY, OpState.RUNNING, listOf("/s"), "/d", 1L),
            listOf(OpItemRecord("opD", 0, OpItemKind.FILE, ItemState.DONE, "/s/x", "/d/x"))
        )
        val expected = journal.items("opD").any {
            it.src == "/s/x" || it.dst == "/s/x" || "/s/x".startsWith(it.src + "/") || "/s/x".startsWith(it.dst + "/")
        }
        assertEquals(expected, journal.touches("opD", "/s/x"))
    }

    @Test
    fun `overlaps also matches an ancestor directory of in-flight items`() {
        val journal = FileOpJournal(tempDir())
        journal.startOp(
            OpRecord("opO", OpKind.MOVE, OpState.RUNNING, listOf("/a/b"), "/d", 1L),
            listOf(OpItemRecord("opO", 0, OpItemKind.FILE, ItemState.RUNNING, "/a/b/f.txt", "/d/f.txt"))
        )
        assertFalse(journal.touches("opO", "/a"), "touches ignores ancestors")
        assertTrue(journal.overlaps("opO", "/a"), "ancestor of src")
        assertTrue(journal.overlaps("opO", "/a/"), "ancestor with trailing slash")
        assertTrue(journal.overlaps("opO", "/d"), "ancestor of dst")
        assertTrue(journal.overlaps("opO", "/a/b/f.txt"), "exact src")
        assertTrue(journal.overlaps("opO", "/a/b/f.txt/inner"), "inside a moved tree")
        assertFalse(journal.overlaps("opO", "/a2"), "same-prefix sibling is not a match")
        assertFalse(journal.overlaps("opO", "/other"), "unrelated")
        assertFalse(journal.overlaps("missing", "/a"), "missing op")
    }

    @Test
    fun `tree delete item with empty dst does not match every path`() {
        val journal = FileOpJournal(tempDir())
        journal.startOp(
            OpRecord("opDel", OpKind.DELETE, OpState.RUNNING, listOf("/x"), "/", 1L),
            listOf(OpItemRecord("opDel", 0, OpItemKind.TREE_DELETE, ItemState.RUNNING, "/x/tree", ""))
        )
        assertTrue(journal.touches("opDel", "/x/tree/a.txt"), "path inside the deleted tree")
        assertFalse(journal.touches("opDel", "/unrelated/file.txt"), "empty dst must not match everything")
        assertFalse(journal.overlaps("opDel", "/unrelated"), "empty dst must not match everything")
        assertTrue(journal.overlaps("opDel", "/x"), "ancestor of the deleted tree")
    }

    @Test
    fun `RUNNING item update is flushed before returning`() {
        val dir = tempDir()
        val journal = FileOpJournal(dir)
        journal.startOp(
            OpRecord("opRun", OpKind.MOVE, OpState.RUNNING, listOf("/s"), "/d", 1L),
            listOf(OpItemRecord("opRun", 0, OpItemKind.FILE, ItemState.PENDING, "/s/a", "/d/a"))
        )

        journal.updateItem("opRun", 0, ItemState.RUNNING)

        val raw = Files.readString(dir.resolve("op-opRun.log"))
        assertTrue(raw.contains("FILE\tRUNNING\t"), "RUNNING must reach the journal file: $raw")
        assertTrue(journal.touches("opRun", "/s/a"))
    }
}
