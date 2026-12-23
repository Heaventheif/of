package org.openfilemanager.app.ui.feature.browser

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * JVM tests for the scroll-position snapshot rule: the remembered index must
 * always be the CURRENT one, including 0 (scroll-to-top), so stale offsets are
 * overwritten instead of being kept forever.
 */
class ScrollRestorePolicyTest {
    @Test
    fun `index zero overwrites a stale remembered offset`() {
        // The snapshot rule must ALWAYS answer the current index: 0 is a real
        // position, so returning to the top overwrites any stale non-zero
        // entry instead of keeping the old scroll offset forever.
        assertEquals(0, rememberedScrollIndex(listIndex = { 0 }, gridIndex = { 7 }, useGrid = false))
        assertEquals(0, rememberedScrollIndex(listIndex = { 9 }, gridIndex = { 0 }, useGrid = true))
    }

    @Test
    fun `non-zero indices still snapshot unchanged`() {
        assertEquals(41, rememberedScrollIndex(listIndex = { 41 }, gridIndex = { 3 }, useGrid = false))
        assertEquals(17, rememberedScrollIndex(listIndex = { 2 }, gridIndex = { 17 }, useGrid = true))
    }
}
