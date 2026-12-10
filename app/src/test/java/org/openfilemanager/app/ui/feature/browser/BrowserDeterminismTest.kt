package org.openfilemanager.app.ui.feature.browser

import org.openfilemanager.app.platform.FileEntry
import org.openfilemanager.app.platform.StorageRootsCache
import org.openfilemanager.core.FolderSort
import org.openfilemanager.core.SortDirectionCore
import org.openfilemanager.core.SortFieldCore
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BrowserDeterminismTest {

    private fun entry(name: String, dir: Boolean = false, size: Long = 0, modified: Long = 0) =
        FileEntry(name, dir, size, modified, java.nio.file.Paths.get("/x/$name"))

    @Test
    fun `bounded selection keeps the first cap entries of the full sort order regardless of stream order`() {
        val all = (1..1000).map { entry("f%04d".format(it), size = it.toLong()) }
        val order = entryComparator(FolderSort(SortFieldCore.NAME, SortDirectionCore.ASCENDING), foldersFirst = false)
        for (seed in listOf(0, 1, 7)) {
            val stream = all.drop(seed) + all.take(seed)
            val (kept, truncated) = BoundedSelection.topN(stream.asSequence(), 50, order)
            assertTrue(truncated, "must report truncation when more than cap entries exist")
            assertEquals(all.take(50).map { it.name }, kept.map { it.name },
                "kept subset must equal the first cap of the sorted stream (seed $seed)")
        }
    }

    @Test
    fun `bounded selection reports no truncation under the cap`() {
        val order = entryComparator(FolderSort(SortFieldCore.NAME, SortDirectionCore.ASCENDING), false)
        val (kept, truncated) = BoundedSelection.topN(
            listOf(entry("b"), entry("a")).asSequence(), 10, order
        )
        assertFalse(truncated)
        assertEquals(listOf("a", "b"), kept.map { it.name })
    }

    @Test
    fun `entry comparator mirrors the display sort including folders first`() {
        val sort = FolderSort(SortFieldCore.NAME, SortDirectionCore.ASCENDING)
        val cmp = entryComparator(sort, foldersFirst = true)
        val dir = entry("zzz", dir = true)
        val file = entry("aaa")
        assertTrue(cmp.compare(dir, file) < 0, "folders come first")
        val cmpFlat = entryComparator(sort, foldersFirst = false)
        assertTrue(cmpFlat.compare(dir, file) > 0, "without folders-first, plain name order applies")

        val bySize = entryComparator(FolderSort(SortFieldCore.SIZE, SortDirectionCore.DESCENDING), false)
        assertTrue(bySize.compare(entry("big", size = 9), entry("small", size = 1)) < 0,
            "descending size puts bigger first")
    }

    @Test
    fun `roots cache loads once and reloads after invalidation`() {
        var loads = 0
        val cache = StorageRootsCache { loads++; listOf(File("/a")) }
        assertEquals(listOf(File("/a")), cache.get())
        cache.get()
        assertEquals(1, loads, "roots are loaded once while valid")
        cache.invalidate()
        assertEquals(listOf(File("/a")), cache.get())
        assertEquals(2, loads, "invalidation forces a reload")
    }
}
