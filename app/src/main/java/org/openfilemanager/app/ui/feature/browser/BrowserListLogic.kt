package org.openfilemanager.app.ui.feature.browser

import org.openfilemanager.app.platform.FileEntry
import org.openfilemanager.app.ui.common.FileItem
import org.openfilemanager.core.FolderSort
import org.openfilemanager.core.NameRules
import org.openfilemanager.core.SortDirectionCore
import org.openfilemanager.core.SortFieldCore

internal fun sortedFileItems(items: List<FileItem>, sort: FolderSort, foldersFirst: Boolean): List<FileItem> {
    val base: Comparator<FileItem> = when (sort.field) {
        SortFieldCore.NAME -> Comparator { a, b -> naturalCompare(a.name, b.name) }
        SortFieldCore.SIZE -> compareBy { it.size }
        SortFieldCore.MODIFIED -> compareBy { it.modified }
        SortFieldCore.TYPE -> Comparator { a, b ->
            val ea = NameRules.extensionOf(a.name).lowercase(java.util.Locale.ROOT)
            val eb = NameRules.extensionOf(b.name).lowercase(java.util.Locale.ROOT)
            ea.compareTo(eb).takeIf { it != 0 } ?: naturalCompare(a.name, b.name)
        }
    }
    val ordered = if (sort.direction == SortDirectionCore.DESCENDING) base.reversed() else base
    return if (foldersFirst) items.sortedWith(compareByDescending<FileItem> { it.isDir }.then(ordered))
    else items.sortedWith(ordered)
}

/**
 * Same ordering as [sortedFileItems] but for raw [FileEntry]s, so a streaming
 * listing can keep a bounded top-N by the active sort order.
 *
 * P0-B determinism: every mode ends with a stable secondary key — the entry's
 * absolute path (string order). Without it, ties on the primary value (equal
 * sizes, equal timestamps) made the bounded top-N depend on directory
 * iteration order. The tie-breaker is applied AFTER the direction, so it is
 * always ascending-by-path regardless of ASC/DESC: both the bounded heap
 * comparator and the final output order derive from this one comparator,
 * hence they stay consistent.
 */
internal fun entryComparator(sort: FolderSort, foldersFirst: Boolean): Comparator<FileEntry> {
    val base: Comparator<FileEntry> = when (sort.field) {
        SortFieldCore.NAME -> Comparator { a, b -> naturalCompare(a.name, b.name) }
        SortFieldCore.SIZE -> compareBy { it.size }
        SortFieldCore.MODIFIED -> compareBy { it.modified }
        SortFieldCore.TYPE -> Comparator { a, b ->
            val ea = NameRules.extensionOf(a.name).lowercase(java.util.Locale.ROOT)
            val eb = NameRules.extensionOf(b.name).lowercase(java.util.Locale.ROOT)
            ea.compareTo(eb).takeIf { it != 0 } ?: naturalCompare(a.name, b.name)
        }
    }
    val tieBreaker = compareBy<FileEntry> { it.path.toString() }
    val ordered = (if (sort.direction == SortDirectionCore.DESCENDING) base.reversed() else base).then(tieBreaker)
    return if (foldersFirst) compareByDescending<FileEntry> { it.isDirectory }.then(ordered) else ordered
}

/**
 * Keeps the first [cap] elements of a stream in [order], independent of the
 * stream's own order, using a bounded max-heap of size cap. Returns the kept
 * elements (already sorted) and whether anything was dropped, so a listing
 * truncated at 50k entries shows a deterministic subset: exactly the first
 * cap entries of the fully sorted stream.
 */
internal object BoundedSelection {
    fun <T> topN(values: Sequence<T>, cap: Int, order: Comparator<T>): Pair<List<T>, Boolean> {
        require(cap > 0) { "cap must be positive" }
        // Max-heap by the reversed order: peek() is the worst kept element.
        val heap = java.util.PriorityQueue(minOf(cap, 1024) + 1, order.reversed())
        var seen = 0L
        for (v in values) {
            seen++
            if (heap.size < cap) {
                heap.add(v)
            } else if (order.compare(v, heap.peek()) < 0) {
                heap.poll()
                heap.add(v)
            }
        }
        val kept = heap.toMutableList()
        kept.sortWith(order)
        return kept to (seen > cap)
    }
}

internal fun naturalCompare(a: String, b: String): Int {
    var i = 0; var j = 0
    while (i < a.length && j < b.length) {
        val ca = a[i]; val cb = b[j]
        if (ca.isDigit() && cb.isDigit()) {
            var ie = i; while (ie < a.length && a[ie].isDigit()) ie++
            var je = j; while (je < b.length && b[je].isDigit()) je++
            val na = a.substring(i, ie).trimStart('0'); val nb = b.substring(j, je).trimStart('0')
            if (na.length != nb.length) return na.length - nb.length
            val c = na.compareTo(nb)
            if (c != 0) return c
            i = ie; j = je
        } else {
            val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
            if (c != 0) return c
            i++; j++
        }
    }
    return (a.length - i) - (b.length - j)
}
