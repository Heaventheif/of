package org.openfilemanager.app.ui.feature.texteditor

internal object MatchWindow {

    fun firstIndexAtOrAfter(sorted: List<Int>, key: Int): Int {
        var lo = 0
        var hi = sorted.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (sorted[mid] < key) lo = mid + 1 else hi = mid
        }
        return lo
    }

    fun firstVisibleMatch(sorted: List<Int>, visibleStart: Int, queryLength: Int): Int =
        firstIndexAtOrAfter(sorted, visibleStart - queryLength + 1)
}
