package org.openfilemanager.app.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BoundedListingTest {

    @Test
    fun `unordered selection stops reading after cap plus one`() {
        var pulled = 0
        val source = generateSequence(0) { it + 1 }.take(1_000_000).onEach { pulled++ }
        val (kept, truncated) = StorageRepository.selectBounded(source, 10, null)
        assertEquals((0 until 10).toList(), kept)
        assertTrue(truncated)
        assertEquals(11, pulled, "must not drain the whole stream")
    }

    @Test
    fun `unordered selection reports not truncated when exactly cap items`() {
        val (kept, truncated) = StorageRepository.selectBounded(sequenceOf(1, 2, 3), 3, null)
        assertEquals(listOf(1, 2, 3), kept)
        assertFalse(truncated)
    }

    @Test
    fun `ordered selection keeps deterministic top n regardless of source order`() {
        val data = (0 until 5_000).shuffled(java.util.Random(7))
        val (kept, truncated) = StorageRepository.selectBounded(data.asSequence(), 25, compareBy<Int> { it })
        assertEquals((0 until 25).toList(), kept)
        assertTrue(truncated)
    }

    @Test
    fun `huge cap does not overflow the heap capacity`() {
        val (kept, truncated) = StorageRepository.selectBounded(sequenceOf(3, 1, 2), Int.MAX_VALUE, compareBy<Int> { it })
        assertEquals(listOf(1, 2, 3), kept)
        assertFalse(truncated)
    }
}
