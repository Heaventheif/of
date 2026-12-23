package org.openfilemanager.app.ui.feature.texteditor

import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import kotlinx.coroutines.flow.first
import androidx.compose.ui.graphics.drawscope.translate


internal fun Modifier.matchHighlights(
    layout: () -> TextLayoutResult?,
    scroll: ScrollState,
    matches: List<Int>,
    queryLength: Int,
    current: Int,
    matchColor: Color,
    currentColor: Color,
): Modifier = drawBehind {
    val l = layout() ?: return@drawBehind
    if (queryLength <= 0 || matches.isEmpty()) return@drawBehind
    val textLength = l.layoutInput.text.length
    if (textLength == 0) return@drawBehind
    val top = scroll.value.toFloat()
    val visibleStart = l.getLineStart(l.getLineForVerticalPosition(top))
    val visibleEnd = l.getLineEnd(l.getLineForVerticalPosition(top + size.height))
    var i = MatchWindow.firstVisibleMatch(matches, visibleStart, queryLength)
    translate(top = -top) {
        while (i < matches.size) {
            val at = matches[i]
            if (at >= visibleEnd) break
            val end = (at + queryLength).coerceAtMost(textLength)
            if (at < end) drawPath(l.getPathForRange(at, end), if (i == current) currentColor else matchColor)
            i++
        }
    }
}

internal data class LineNumberWindow(val text: String, val topPx: Int)

/**
 * Precomputed '\n' offsets for the editor text, so the per-scroll
 * [buildLineNumberWindow] does not rescan the document from the start on
 * every scroll pixel. Built once per layout pass.
 */
internal class LineNumberIndex private constructor(
    private val newlineOffsets: IntArray,
    val totalLines: Int
) {

    /** Number of '\n' characters located strictly before [offset]. O(log n). */
    fun countNewlinesBefore(offset: Int): Int {
        var lo = 0
        var hi = newlineOffsets.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (newlineOffsets[mid] < offset) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** True when the character at [offset] - 1 is a hard line break. */
    fun isNewlineBefore(offset: Int): Boolean {
        if (offset <= 0) return false
        val i = countNewlinesBefore(offset)
        return i > 0 && newlineOffsets[i - 1] == offset - 1
    }

    companion object {
        fun of(text: String): LineNumberIndex {
            var count = 0
            for (i in text.indices) if (text[i] == '\n') count++
            val offsets = IntArray(count)
            var j = 0
            for (i in text.indices) if (text[i] == '\n') offsets[j++] = i
            return LineNumberIndex(offsets, count + 1)
        }
    }
}

internal fun buildLineNumberWindow(
    lineCount: Int,
    getLineTop: (Int) -> Float,
    getLineBottom: (Int) -> Float,
    getLineStart: (Int) -> Int,
    index: LineNumberIndex,
    scrollPx: Int,
    viewportPx: Int
): LineNumberWindow {
    if (lineCount <= 0 || viewportPx <= 0) return LineNumberWindow("", 0)
    var first = 0
    while (first < lineCount && getLineBottom(first) <= scrollPx) first++
    if (first >= lineCount) first = lineCount - 1
    val firstTop = getLineTop(first).toInt()
    var n = index.countNewlinesBefore(getLineStart(first))
    val sb = StringBuilder()
    var i = first
    var renderedAny = false
    while (i < lineCount && getLineTop(i) < scrollPx + viewportPx) {
        // A separator only BETWEEN two rendered rows: the old
        // `i < lineCount - 1` key left a trailing '\n' whenever the viewport
        // cut off the document before its last line.
        if (renderedAny) sb.append('\n')
        renderedAny = true
        val start = getLineStart(i)
        if (i == 0 || (start > 0 && index.isNewlineBefore(start))) { n++; sb.append(n) }
        i++
    }
    return LineNumberWindow(sb.toString(), firstTop)
}
