package org.openfilemanager.app.platform

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Boundary behavior of the import caps — regression tests for the fixed
 * chunk reservation: the old loop always reserved a full 64 KiB chunk
 * before every read, so any batch whose aggregate size landed within
 * CHUNK_BYTES of the cap was wrongly rejected (a file of exactly the cap,
 * or even cap-1 bytes, failed with "size"). The reservation is now clamped
 * to the remaining budget with a one-byte EOF probe at exactly zero
 * remaining, and every read also reserves from the process-wide staging
 * pool so concurrent batches cannot jointly over-allocate.
 */
class IncomingFilesBudgetBoundaryTest {

    private val chunk = IncomingFiles.CHUNK_BYTES.toLong()
    private val bigPool = 1L shl 30

    private fun newBudget(cap: Long) = IncomingFiles.BatchBudget(cap)

    // -- Untrusted declared-size accounting ---------------------------------------------------

    @Test
    fun `declared sizes saturate before Long overflow`() {
        assertEquals(IncomingFiles.MAX_BYTES,
            IncomingFiles.saturatingDeclaredSizeTotal(1L, Long.MAX_VALUE))
        assertEquals(IncomingFiles.MAX_BYTES,
            IncomingFiles.saturatingDeclaredSizeTotal(Long.MAX_VALUE, 1L))
    }

    @Test
    fun `declared sizes clamp negative values and preserve ordinary sums`() {
        assertEquals(0L, IncomingFiles.saturatingDeclaredSizeTotal(-10L, -20L))
        assertEquals(150L, IncomingFiles.saturatingDeclaredSizeTotal(100L, 50L))
        assertEquals(IncomingFiles.MAX_BYTES,
            IncomingFiles.saturatingDeclaredSizeTotal(IncomingFiles.MAX_BYTES - 1L, 1L))
    }

    @Test
    fun `declared size aggregation saturates at the staging ceiling`() {
        val first = IncomingFiles.saturatingDeclaredSizeTotal(0L, IncomingFiles.MAX_BYTES - 10L)
        assertEquals(IncomingFiles.MAX_BYTES,
            IncomingFiles.saturatingDeclaredSizeTotal(first, 11L))
    }

    // -- BatchBudget primitives ---------------------------------------------------------------

    @Test
    fun `batch budget exposes the remaining bytes`() {
        val b = newBudget(1000L)
        assertEquals(1000L, b.remaining())
        assertTrue(b.tryReserve(400L))
        assertEquals(600L, b.remaining())
        b.refund(250L)
        assertEquals(850L, b.remaining())
    }

    @Test
    fun `zero and negative reservations never inflate the budget`() {
        val b = newBudget(1000L)
        assertTrue(b.tryReserve(0L), "zero reserves nothing")
        assertEquals(1000L, b.remaining())
        assertFalse(b.tryReserve(-5L), "negative requests are refused")
        assertEquals(1000L, b.remaining(), "a refused negative must not widen the budget")
    }

    // -- Single-stream boundary: the reported rejection bug ----------------------------------

    @Test
    fun `a stream exactly at the cap is accepted`() {
        val cap = 3 * chunk + 123 // cap not chunk-aligned on purpose
        assertEquals(cap, copy(ByteArray(cap.toInt()) { (it % 251).toByte() }, cap))
    }

    @Test
    fun `a stream one byte below the cap is accepted`() {
        val cap = 2 * chunk + 55
        assertEquals(cap - 1, copy(ByteArray((cap - 1).toInt()), cap))
    }

    @Test
    fun `a stream one byte over the cap is rejected`() {
        val cap = 2 * chunk + 55
        assertFailsWith<IOException> { copy(ByteArray((cap + 1).toInt()), cap) }
    }

    @Test
    fun `a cap-aligned stream is accepted exactly`() {
        val cap = 4 * chunk
        assertEquals(cap, copy(ByteArray(cap.toInt()), cap))
    }

    @Test
    fun `a stream just under one chunk is accepted with a tiny cap`() {
        // Cap smaller than one chunk: the reservation clamps to the cap.
        assertEquals(50L, copy(ByteArray(50), 60L))
        assertFailsWith<IOException> { copy(ByteArray(61), 60L) }
    }

    @Test
    fun `an empty stream is accepted and copies nothing`() {
        assertEquals(0L, copy(ByteArray(0), 1000L))
    }

    @Test
    fun `a zero-length read at the cap is retried as a probe, not treated as data or EOF`() {
        // A stream may legally return 0 before EOF. At exactly the cap the
        // probe must retry until a real byte or EOF decides the outcome.
        val data = ByteArray(10) { it.toByte() }
        val out = ByteArrayOutputStream()
        val b = newBudget(10L)
        val g = IncomingFiles.StagingGuard(bigPool)
        g.register("probe")
        var zeroOnce = true
        val probe = object : java.io.InputStream() {
            private val inner = ByteArrayInputStream(data)
            override fun read(): Int = inner.read()
            override fun read(buf: ByteArray, off: Int, len: Int): Int {
                if (zeroOnce) { zeroOnce = false; return 0 }
                return inner.read(buf, off, len)
            }
        }
        assertEquals(10L, IncomingFiles.copyStreamUnderBudget(probe, out, b, g, "probe"))
        assertEquals(10, out.size())
        // And with one byte more than the cap, the retried probe rejects.
        val out2 = ByteArrayOutputStream()
        val b2 = newBudget(10L)
        g.register("probe2")
        var zeroOnce2 = true
        val over = object : java.io.InputStream() {
            private val inner = ByteArrayInputStream(ByteArray(11))
            override fun read(): Int = inner.read()
            override fun read(buf: ByteArray, off: Int, len: Int): Int {
                if (zeroOnce2) { zeroOnce2 = false; return 0 }
                return inner.read(buf, off, len)
            }
        }
        assertFailsWith<IOException> { IncomingFiles.copyStreamUnderBudget(over, out2, b2, g, "probe2") }
    }

    // -- Multi-file aggregate boundaries ------------------------------------------------------

    @Test
    fun `multiple files whose aggregate exactly equals the cap are all accepted`() {
        val cap = 2 * chunk + 200
        val b = newBudget(cap)
        val g = IncomingFiles.StagingGuard(bigPool)
        g.register("agg")
        val first = copyShared(ByteArray((cap - 100).toInt()), b, g, "agg")
        val second = copyShared(ByteArray(100), b, g, "agg")
        assertEquals(cap - 100, first)
        assertEquals(100L, second)
        assertEquals(0L, b.remaining(), "the batch budget is exactly exhausted, not overdrawn")
    }

    @Test
    fun `a second file that pushes the aggregate over the cap is rejected`() {
        val cap = 2 * chunk + 200
        val b = newBudget(cap)
        val g = IncomingFiles.StagingGuard(bigPool)
        g.register("over")
        copyShared(ByteArray((cap - 100).toInt()), b, g, "over")
        assertFailsWith<IOException>("only 100 budget bytes remain for a 101-byte file") {
            copyShared(ByteArray(101), b, g, "over")
        }
        // The 100 bytes the second stream managed to read before the
        // over-cap probe stay debited: read bytes are never refunded.
        assertEquals(0L, b.remaining())
    }

    // -- Interrupted imports ------------------------------------------------------------------

    @Test
    fun `a read failure mid-stream never refunds already-read bytes`() {
        val cap = 4 * chunk
        val b = newBudget(cap)
        val g = IncomingFiles.StagingGuard(bigPool)
        g.register("broken")
        val failing = object : FilterInputStream(ByteArrayInputStream(ByteArray((3 * chunk).toInt()))) {
            var reads = 0
            override fun read(buf: ByteArray, off: Int, len: Int): Int {
                if (++reads > 2) throw IOException("sender died")
                return super.read(buf, off, len)
            }
        }
        assertFailsWith<IOException> {
            IncomingFiles.copyStreamUnderBudget(failing, ByteArrayOutputStream(), b, g, "broken")
        }
        val consumed = cap - b.remaining()
        assertTrue(consumed in 1..(2 * chunk), "read bytes stay debited (consumed=$consumed)")
        assertTrue(g.remainingBytes() <= bigPool - consumed, "the pool keeps the read bytes debited too")
    }

    // -- Concurrent imports ------------------------------------------------------------------

    @Test
    fun `concurrent batches cannot over-allocate the process-wide pool`() {
        // Two batches stream through one shared pool whose budget only fits
        // one of them entirely: aggregate accepted bytes must respect it.
        val poolBudget = 3 * chunk
        val g = IncomingFiles.StagingGuard(poolBudget)
        g.register("a")
        g.register("b")
        val accepted = AtomicLong(0L)
        val ready = CountDownLatch(1)
        val threads = listOf("a", "b").map { id ->
            Thread {
                ready.await()
                val b = newBudget(2 * chunk) // each batch ALONE would fit the pool
                try {
                    accepted.addAndGet(copyShared(ByteArray((2 * chunk).toInt()), b, g, id))
                } catch (expected: IOException) {
                    // over-allocation rejection is a valid outcome here
                }
            }
        }
        threads.forEach { it.start() }
        ready.countDown()
        threads.forEach { it.join() }
        assertTrue(accepted.get() <= poolBudget, "aggregate ${accepted.get()} must not exceed the pool budget $poolBudget")
    }

    // -- StagingGuard anchoring and liveness ---------------------------------------------------

    @Test
    fun `the pool re-anchors from disk usage counting live batches`() {
        val g = IncomingFiles.StagingGuard(1000L)
        g.register("live")
        assertTrue(g.tryReserve("live", 600L))
        // Fresh anchor from measured disk usage: 250 bytes on disk, the
        // live batch still holds 600 in flight.
        g.anchor(250L)
        assertEquals(150L, g.remainingBytes())
        assertTrue(g.tryReserve("live", 150L))
        assertFalse(g.tryReserve("live", 1L), "the re-anchored pool must not over-allocate")
    }

    @Test
    fun `a stuck batch keeps its in-flight bytes reserved`() {
        val g = IncomingFiles.StagingGuard(500L)
        g.register("stuck")
        assertTrue(g.tryReserve("stuck", 300L))
        g.anchor(100L) // 500 - 100 on disk - 300 in flight
        assertEquals(100L, g.remainingBytes())
        assertFalse(g.tryReserve("fresh", 101L))
        // Once its dir is gone (deleted/failed batch), the next anchor
        // recomputes from disk and drops it.
        g.release("stuck")
        g.anchor(100L)
        assertTrue(g.tryReserve("fresh", 400L))
    }

    @Test
    fun `liveness is answered per batch id`() {
        val g = IncomingFiles.StagingGuard(1000L)
        g.register("one")
        assertTrue(g.isLive("one"))
        assertFalse(g.isLive("two"))
        g.release("one")
        assertFalse(g.isLive("one"))
    }

    // -- Helpers ------------------------------------------------------------------------------

    private fun copy(data: ByteArray, cap: Long): Long {
        val b = newBudget(cap)
        val g = IncomingFiles.StagingGuard(bigPool)
        g.register("t")
        return copyShared(data, b, g, "t")
    }

    private fun copyShared(
        data: ByteArray,
        b: IncomingFiles.BatchBudget,
        g: IncomingFiles.StagingGuard,
        id: String
    ): Long {
        val out = ByteArrayOutputStream()
        val n = IncomingFiles.copyStreamUnderBudget(ByteArrayInputStream(data), out, b, g, id)
        assertEquals(data.size.toLong(), out.size().toLong(), "every accepted byte must land in the output")
        return n
    }
}
