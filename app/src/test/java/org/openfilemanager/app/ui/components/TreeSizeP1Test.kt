package org.openfilemanager.app.ui.components

import java.nio.file.Files
import java.util.concurrent.CancellationException
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** P1-1 (round-3 hardened): cancellation, saturation, budget and completeness. */
class TreeSizeP1Test {

    private val tmp = Files.createTempDirectory("treesize-p1")

    @Test
    fun `already-cancelled context makes the walk throw immediately`() {
        val d = Files.createTempDirectory(tmp, "cancel")
        repeat(1000) { Files.write(d.resolve("f$it"), ByteArray(4)) }
        val ctx = TestContexts.cancelled()
        var thrown = false
        try {
            treeSizeOf(d.toFile(), 100_000, ctx)
        } catch (e: CancellationException) {
            thrown = true
        }
        assertTrue(thrown, "must throw CancellationException, not return a value")
    }

    @Test
    fun `cancellation mid-walk propagates as CancellationException`() {
        // Directory with >256 entries so the periodic checkpoint is reached.
        val d = Files.createTempDirectory(tmp, "midcancel")
        repeat(2_000) { Files.write(d.resolve("f$it"), ByteArray(2)) }
        // Cancels at the first 256-entry checkpoint (iteration 257-ish).
        val ctx = TestContexts.cancelAfterChecks(1)
        var thrown = false
        try {
            treeSizeOf(d.toFile(), 100_000, ctx)
        } catch (e: CancellationException) {
            thrown = true
        }
        assertTrue(thrown, "periodic check must fire and propagate CancellationException")
    }

    @Test
    fun `plain-file size is unaffected by a zero budget`() {
        val f = tmp.resolve("file.bin")
        Files.write(f, ByteArray(123))
        assertEquals(123L, treeSizeOf(f.toFile(), 0))
        assertEquals(123L, treeSizeOf(f.toFile(), -5))
        // A plain file is always complete, even with a zero budget.
        assertTrue(treeSizeResultOf(f.toFile(), 0).complete)
    }

    @Test
    fun `zero and negative budgets yield zero-and-incomplete for directories`() {
        val d = Files.createTempDirectory(tmp, "budget-zero")
        Files.write(d.resolve("x"), ByteArray(50))
        assertEquals(0L, treeSizeOf(d.toFile(), 0))
        assertEquals(0L, treeSizeOf(d.toFile(), -1))
        // Not measured: must be reported INCOMPLETE, never as exact zero.
        assertFalseK(treeSizeResultOf(d.toFile(), 0).complete)
        assertFalseK(treeSizeResultOf(d.toFile(), -1).complete)
    }

    @Test
    fun `default context argument keeps the pre-P1 call sites working`() {
        val d = Files.createTempDirectory(tmp, "defaultctx")
        Files.write(d.resolve("a"), ByteArray(10))
        // Same result with and without an explicit context.
        assertEquals(treeSizeOf(d.toFile(), 1_000), treeSizeOf(d.toFile(), 1_000, EmptyCoroutineContext))
    }

    @Test
    fun `saturating addition never wraps`() {
        assertEquals(Long.MAX_VALUE, saturatingAdd(Long.MAX_VALUE, 1))
        assertEquals(Long.MAX_VALUE, saturatingAdd(Long.MAX_VALUE, Long.MAX_VALUE))
        assertEquals(Long.MIN_VALUE, saturatingAdd(Long.MIN_VALUE, -1))
        assertEquals(0L, saturatingAdd(-2, 2))
        assertEquals(5L, saturatingAdd(2, 3))
    }

    @Test
    fun `accumulation stays exact for realistic sizes`() {
        val d = Files.createTempDirectory(tmp, "acc")
        repeat(300) { Files.write(d.resolve("f$it"), ByteArray(1_000)) }
        assertEquals(300_000L, treeSizeOf(d.toFile(), 1_000))
        // Fully measured: complete.
        assertTrue(treeSizeResultOf(d.toFile(), 1_000).complete)
    }

    @Test
    fun `budget exhaustion reports the partial total as incomplete`() {
        // 10 files, budget 3: the walk stops after 3 entries. The partial
        // total is a LOWER BOUND and must be flagged incomplete.
        val d = Files.createTempDirectory(tmp, "partial")
        repeat(10) { Files.write(d.resolve("f$it"), ByteArray(1_000)) }
        val r = treeSizeResultOf(d.toFile(), 3)
        assertEquals(3_000L, r.bytes)
        assertFalseK(r.complete)
    }

    @Test
    fun `missing root reports zero-and-incomplete not zero-complete`() {
        val r = treeSizeResultOf(tmp.resolve("no-such").toFile(), 1_000)
        assertEquals(0L, r.bytes)
        assertFalseK(r.complete)
    }

    private fun assertFalseK(v: Boolean) = assertEquals(false, v)
}

/** P1-2 (round-3 hardened): streaming child counting with injectable threshold. */
class ChildCountTest {

    private val tmp = Files.createTempDirectory("childcount")

    @Test
    fun `small directory is counted exactly`() {
        val d = Files.createTempDirectory(tmp, "small")
        repeat(7) { Files.write(d.resolve("f$it"), ByteArray(1)) }
        val r = countChildren(d.toFile())
        assertEquals(7, r?.count)
        assertEquals(ChildCount.Kind.EXACT, r?.kind)
    }

    @Test
    fun `boundary at the injected threshold - exactly max entries is EXACT`() {
        // The REAL boundary, tested at a small injectable threshold instead
        // of creating 50k physical files: exactly maxCount entries.
        val d = Files.createTempDirectory(tmp, "at-max")
        repeat(6) { Files.write(d.resolve("f$it"), ByteArray(1)) }
        val r = countChildren(d.toFile(), maxCount = 6)
        assertEquals(6, r?.count)
        assertEquals(ChildCount.Kind.EXACT, r?.kind, "exactly at the cap: no extra entry was seen, so no '+'")
    }

    @Test
    fun `boundary just past the threshold - max plus one is TRUNCATED`() {
        // One entry BEYOND the cap is actually observed: the '+' is a
        // confirmed lower bound, not a guess.
        val d = Files.createTempDirectory(tmp, "past-max")
        repeat(7) { Files.write(d.resolve("f$it"), ByteArray(1)) }
        val r = countChildren(d.toFile(), maxCount = 6)
        assertEquals(6, r?.count)
        assertEquals(ChildCount.Kind.TRUNCATED, r?.kind, "one confirmed extra entry past the cap")
    }

    @Test
    fun `default production threshold is 50_000`() {
        assertEquals(50_000, MAX_CHILDREN_COUNT)
    }

    @Test
    fun `inaccessible directory returns null so the UI hides the row`() {
        assertNull(countChildren(tmp.resolve("does-not-exist").toFile()))
    }

    @Test
    fun `empty directory counts zero exactly`() {
        val d = Files.createTempDirectory(tmp, "empty")
        val r = countChildren(d.toFile())
        assertEquals(0, r?.count)
        assertEquals(ChildCount.Kind.EXACT, r?.kind)
    }

    @Test
    fun `cancelled context throws rather than counting`() {
        val d = Files.createTempDirectory(tmp, "cancel")
        repeat(10) { Files.write(d.resolve("f$it"), ByteArray(1)) }
        var thrown = false
        try {
            countChildren(d.toFile(), TestContexts.cancelled())
        } catch (e: CancellationException) {
            thrown = true
        }
        assertTrue(thrown)
    }
}
