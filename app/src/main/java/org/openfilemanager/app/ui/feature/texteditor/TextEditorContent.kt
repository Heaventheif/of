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

internal fun buildLineNumberWindow(
    lineCount: Int,
    getLineTop: (Int) -> Float,
    getLineBottom: (Int) -> Float,
    getLineStart: (Int) -> Int,
    text: String,
    scrollPx: Int,
    viewportPx: Int
): LineNumberWindow {
    if (lineCount <= 0 || viewportPx <= 0) return LineNumberWindow("", 0)
    var first = 0
    while (first < lineCount && getLineBottom(first) <= scrollPx) first++
    if (first >= lineCount) first = lineCount - 1
    val firstTop = getLineTop(first).toInt()
    var n = 0
    val firstStart = getLineStart(first)
    for (i in 0 until firstStart) if (text[i] == '\n') n++
    val sb = StringBuilder()
    var i = first
    while (i < lineCount && getLineTop(i) < scrollPx + viewportPx) {
        val start = getLineStart(i)
        if (i == 0 || (start > 0 && text[start - 1] == '\n')) { n++; sb.append(n) }
        if (i < lineCount - 1) sb.append('\n')
        i++
    }
    return LineNumberWindow(sb.toString(), firstTop)
}
