package org.openfilemanager.app.platform

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * JVM tests for the batch-level staging cap in [IncomingFiles]: the cap is
 * selected by user confirmation alone (never by the untrusted declared
 * size), and the shared [IncomingFiles.BatchBudget] never lets concurrent
 * readers overbook it while refunding only unread bytes.
 */
class IncomingFilesStreamingCapTest {

    private val threshold = IncomingFiles.CONFIRM_THRESHOLD_BYTES

    @Test
    fun `small file without confirmation streams under the threshold`() {
        assertEquals(threshold, IncomingFiles.streamingCapFor(declaredBytes = 1L))
        assertEquals(threshold, IncomingFiles.streamingCapFor(declaredBytes = threshold))
    }

    @Test
    fun `a lying declared size never widens an unconfirmed cap`() {
        assertEquals(threshold, IncomingFiles.streamingCapFor(declaredBytes = threshold + 1))
        assertEquals(threshold, IncomingFiles.streamingCapFor(declaredBytes = IncomingFiles.MAX_BYTES + 1))
    }

    @Test
    fun `file with unknown declared size stays capped at the threshold when unconfirmed`() {
        assertEquals(threshold, IncomingFiles.streamingCapFor(declaredBytes = 0L))
        assertEquals(threshold, IncomingFiles.streamingCapFor(declaredBytes = -5L))
    }

    @Test
    fun `a confirmed batch streams under the hard ceiling`() {
        assertEquals(IncomingFiles.MAX_BYTES, IncomingFiles.streamingCapFor(declaredBytes = 1L, confirmed = true))
        assertEquals(
            IncomingFiles.MAX_BYTES,
            IncomingFiles.streamingCapFor(declaredBytes = threshold + 1, confirmed = true),
        )
        assertEquals(
            IncomingFiles.MAX_BYTES,
            IncomingFiles.streamingCapFor(declaredBytes = 0L, confirmed = true),
        )
    }

    @Test
    fun `the streaming cap aborts exactly above the limit`() {
        val cap = IncomingFiles.streamingCapFor(0L)
        assertFalse(IncomingFiles.exceedsStreamingCap(cap, cap), "exactly at the cap is still acceptable")
        assertTrue(IncomingFiles.exceedsStreamingCap(cap + 1, cap), "one byte over the cap aborts")
    }

    @Test
    fun `a declared size below the threshold needs no confirmation and one above does`() {
        assertFalse(IncomingFiles.needsConfirmation(threshold))
        assertTrue(IncomingFiles.needsConfirmation(threshold + 1))
    }

    @Test
    fun `multi-file batches share one budget and never exceed the aggregate cap`() {
        // Two "files" streaming through one shared batch budget: the sum of
        // accepted bytes can never pass the cap even though each individual
        // stream alone would fit.
        val budget = IncomingFiles.BatchBudget(threshold)
        val accepted = AtomicLong(0L)
        val threads = (1..2).map { i ->
            Thread {
                val buf = IncomingFiles.CHUNK_BYTES.toLong()
                var mine = 0L
                while (budget.tryReserve(buf)) {
                    // Simulate a full chunk read; nothing refunded.
                    mine += buf
                }
                accepted.addAndGet(mine)
            }.also { it.name = "budget-$i" }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertTrue(accepted.get() <= threshold, "aggregate $accepted must not exceed the cap")
        assertEquals(0L, threshold - accepted.get(), "reservation must consume the whole cap (chunks divide evenly)")
    }

    @Test
    fun `a partial read refunds only the unread remainder`() {
        val budget = IncomingFiles.BatchBudget(1024L)
        assertTrue(budget.tryReserve(1024L))
        // Only 100 of the 1024 reserved bytes were actually read; the
        // unread 924 become available again, the read 100 never do.
        budget.refund(1024L - 100L)
        assertTrue(budget.tryReserve(924L), "the refunded unread part is reusable")
        assertFalse(budget.tryReserve(1L), "read bytes are never refunded")
    }

    @Test
    fun `a failed write does not refund the bytes already read`() {
        val budget = IncomingFiles.BatchBudget(1024L)
        assertTrue(budget.tryReserve(512L))
        budget.refund(0L) // A write failure after a full read refunds nothing.
        assertTrue(budget.tryReserve(512L))
        assertFalse(budget.tryReserve(1L))
    }

    @Test
    fun `concurrent reservation never overbooks the budget`() {
        val cap = 10L * IncomingFiles.CHUNK_BYTES
        val budget = IncomingFiles.BatchBudget(cap)
        val accepted = AtomicLong(0L)
        val ready = CountDownLatch(1)
        val threads = (1..4).map { i ->
            Thread {
                ready.await()
                while (budget.tryReserve(IncomingFiles.CHUNK_BYTES.toLong())) {
                    accepted.addAndGet(IncomingFiles.CHUNK_BYTES.toLong())
                }
            }.also { it.name = "race-$i" }
        }
        threads.forEach { it.start() }
        ready.countDown()
        threads.forEach { it.join() }
        assertEquals(cap, accepted.get(), "CAS reservation is exact under contention")
    }
}
