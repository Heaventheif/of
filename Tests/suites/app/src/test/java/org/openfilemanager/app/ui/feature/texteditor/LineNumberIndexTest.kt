package org.openfilemanager.app.ui.feature.texteditor

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LineNumberIndexTest {

    @Test
    fun `index counts newlines and total lines`() {
        val idx = LineNumberIndex.of("ab\ncd\nef")
        assertEquals(3, idx.totalLines)
        assertEquals(0, idx.countNewlinesBefore(0))
        assertEquals(1, idx.countNewlinesBefore(3))
        assertEquals(1, idx.countNewlinesBefore(4))
        assertEquals(2, idx.countNewlinesBefore(100))
        assertTrue(idx.isNewlineBefore(3), "offset 3 follows the first \\n")
        assertTrue(idx.isNewlineBefore(6))
        assertFalse(idx.isNewlineBefore(0))
        assertFalse(idx.isNewlineBefore(5))
    }

    @Test
    fun `empty and single line texts`() {
        assertEquals(1, LineNumberIndex.of("").totalLines)
        assertEquals(0, LineNumberIndex.of("").countNewlinesBefore(0))
        assertEquals(1, LineNumberIndex.of("abc").totalLines)
        assertFalse(LineNumberIndex.of("abc").isNewlineBefore(1))
    }

    @Test
    fun `window numbers hard lines and skips soft wrapped continuations`() {
        // Three hard lines; the second hard line is soft-wrapped into two
        // visual lines by the layout. A wrapped row starts at the next
        // character (4), NOT at the start of the hard line (3).
        val text = "aa\nbb\ncc"
        val idx = LineNumberIndex.of(text)
        // lineCount 4: 0:"aa" 1:"bb"(first row) 2:"bb"(wrapped row) 3:"cc"
        val lineStarts = listOf(0, 3, 4, 6)
        val lineTops = listOf(0f, 10f, 20f, 30f)
        val lineBottoms = listOf(10f, 20f, 30f, 40f)
        val w = buildLineNumberWindow(
            lineCount = 4,
            getLineTop = { lineTops[it] },
            getLineBottom = { lineBottoms[it] },
            getLineStart = { lineStarts[it] },
            index = idx,
            scrollPx = 0,
            viewportPx = 35
        )
        // Only hard-line starts get a number; the soft-wrapped row keeps a
        // blank gutter entry so every visual row still occupies one line.
        assertEquals("1\n2\n\n3", w.text)
        assertEquals(0, w.topPx)
    }

    @Test
    fun `window starting mid document numbers from the visible line`() {
        val lines = (1..50).map { "line$it" }
        val text = lines.joinToString("\n")
        val idx = LineNumberIndex.of(text)
        val starts = ArrayList<Int>()
        var p = 0
        for (l in lines) {
            starts.add(p)
            p += l.length + 1
        }
        val w = buildLineNumberWindow(
            lineCount = 50,
            getLineTop = { it * 10f },
            getLineBottom = { (it + 1) * 10f },
            getLineStart = { starts[it] },
            index = idx,
            scrollPx = 250, // first visible visual line is 25 (0-based) = hard line 26
            viewportPx = 25
        )
        assertEquals("26\n27\n28", w.text)
        assertEquals(250, w.topPx)
    }
}
