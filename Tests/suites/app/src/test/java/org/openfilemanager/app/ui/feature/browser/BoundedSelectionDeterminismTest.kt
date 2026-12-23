package org.openfilemanager.app.ui.feature.browser

import org.openfilemanager.app.platform.FileEntry
import org.openfilemanager.core.FolderSort
import org.openfilemanager.core.SortDirectionCore
import org.openfilemanager.core.SortFieldCore
import java.nio.file.Paths
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * P0-B: ties on the primary sort value must not leak directory iteration
 * order into the bounded top-N. The path tie-breaker makes the selection
 * deterministic for identical sizes / timestamps / names-across-directories.
 */
class BoundedSelectionDeterminismTest {

    private fun entry(name: String, dir: Boolean = false, size: Long = 0, modified: Long = 0, path: String = "/x/$name") =
        FileEntry(name, dir, size, modified, Paths.get(path))

    @Test
    fun `identical sizes break ties by path regardless of stream order`() {
        // All same size: without the tie-breaker, topN would keep whichever
        // 3 entries the iterator happened to yield first.
        val a = entry("a", size = 5, path = "/x/a")
        val b = entry("b", size = 5, path = "/x/b")
        val c = entry("c", size = 5, path = "/x/c")
        val d = entry("d", size = 5, path = "/x/d")
        val order = entryComparator(FolderSort(SortFieldCore.SIZE, SortDirectionCore.ASCENDING), foldersFirst = false)
        for (perm in listOf(listOf(a, b, c, d), listOf(d, c, b, a), listOf(b, d, a, c), listOf(c, a, d, b))) {
            val (kept, truncated) = BoundedSelection.topN(perm.asSequence(), 3, order)
            assertTrue(truncated)
            assertEquals(listOf("/x/a", "/x/b", "/x/c"), kept.map { it.path.toString() },
                "kept set must be the 3 lowest paths, got ${kept.map { it.path }}")
        }
    }

    @Test
    fun `identical timestamps break ties by path in both directions`() {
        val entries = (1..6).map { entry("f$it", modified = 1000L, path = "/x/f$it") }
        val asc = entryComparator(FolderSort(SortFieldCore.MODIFIED, SortDirectionCore.ASCENDING), false)
        val desc = entryComparator(FolderSort(SortFieldCore.MODIFIED, SortDirectionCore.DESCENDING), false)
        for (seed in 0..3) {
            val shuffled = entries.shuffled(Random(seed))
            val (keptAsc, _) = BoundedSelection.topN(shuffled.asSequence(), 2, asc)
            val (keptDesc, _) = BoundedSelection.topN(shuffled.asSequence(), 2, desc)
            assertEquals(listOf("/x/f1", "/x/f2"), keptAsc.map { it.path.toString() })
            // DESC on the primary value with all-equal values: path ascending still applies
            assertEquals(listOf("/x/f1", "/x/f2"), keptDesc.map { it.path.toString() })
        }
    }

    @Test
    fun `identical names in different directories are ordered by full path`() {
        // Same NAME from two parents: name comparison ties, path decides.
        val left = entry("report.pdf", path = "/a/report.pdf")
        val right = entry("report.pdf", path = "/b/report.pdf")
        val order = entryComparator(FolderSort(SortFieldCore.NAME, SortDirectionCore.ASCENDING), foldersFirst = false)
        assertTrue(order.compare(left, right) < 0, "/a sorts before /b for the same name")
        val (kept, _) = BoundedSelection.topN(listOf(right, left).asSequence(), 1, order)
        assertEquals("/a/report.pdf", kept.single().path.toString())
    }

    @Test
    fun `descending semantics are preserved for the primary value`() {
        val big = entry("big", size = 9)
        val small = entry("small", size = 1)
        val desc = entryComparator(FolderSort(SortFieldCore.SIZE, SortDirectionCore.DESCENDING), false)
        assertTrue(desc.compare(big, small) < 0, "bigger first in DESC")
        val asc = entryComparator(FolderSort(SortFieldCore.SIZE, SortDirectionCore.ASCENDING), false)
        assertTrue(asc.compare(big, small) > 0, "smaller first in ASC")
    }

    @Test
    fun `randomized iteration orders converge to one selection`() {
        val entries = (1..500).map { i -> entry("e%03d".format(i), size = (i % 7).toLong(), modified = (i % 11).toLong(), path = "/x/e%03d".format(i)) }
        val order = entryComparator(FolderSort(SortFieldCore.SIZE, SortDirectionCore.DESCENDING), foldersFirst = true)
        val reference = BoundedSelection.topN(entries.asSequence(), 40, order).first.map { it.path.toString() }
        repeat(8) { seed ->
            val shuffled = entries.shuffled(Random(seed))
            val (kept, truncated) = BoundedSelection.topN(shuffled.asSequence(), 40, order)
            assertTrue(truncated)
            assertEquals(reference, kept.map { it.path.toString() }, "seed $seed diverged")
        }
    }

    @Test
    fun `selection limits - empty input and exact-cap`() {
        val order = entryComparator(FolderSort(SortFieldCore.MODIFIED, SortDirectionCore.ASCENDING), false)
        val (keptEmpty, truncatedEmpty) = BoundedSelection.topN(emptySequence<FileEntry>(), 5, order)
        assertTrue(keptEmpty.isEmpty() && !truncatedEmpty)
        val two = listOf(entry("a"), entry("b"))
        val (keptExact, truncatedExact) = BoundedSelection.topN(two.asSequence(), 2, order)
        assertFalse(truncatedExact, "exactly cap items means not truncated")
        assertEquals(2, keptExact.size)
    }

    @Test
    fun `selection limit of one keeps the single best entry`() {
        val entries = listOf(entry("z", size = 1), entry("a", size = 9), entry("m", size = 5))
        val order = entryComparator(FolderSort(SortFieldCore.SIZE, SortDirectionCore.ASCENDING), false)
        val (kept, truncated) = BoundedSelection.topN(entries.shuffled(Random(3)).asSequence(), 1, order)
        assertTrue(truncated)
        assertEquals("/x/z", kept.single().path.toString(), "smallest size, then lowest path")
    }

    @Test
    fun `cap of zero is rejected as before`() {
        val order = entryComparator(FolderSort(SortFieldCore.NAME, SortDirectionCore.ASCENDING), false)
        assertFailsWith<IllegalArgumentException> { BoundedSelection.topN(emptySequence(), 0, order) }
    }
}
