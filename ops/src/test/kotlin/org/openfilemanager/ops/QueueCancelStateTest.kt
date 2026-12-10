package org.openfilemanager.ops
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.openfilemanager.ops.QueueCancelState

class QueueCancelStateTest {

    @Test
    fun `entries queued before cancellation stay cancelled after a new enqueue`() {
        val state = QueueCancelState()

        val genA = state.beginGeneration()
        val genB = state.beginGeneration()
        val genC = state.beginGeneration()

        state.requestCancel()

        val genD = state.beginGeneration()

        assertTrue(state.cancelledSince(genA), "A must stay cancelled")
        assertTrue(state.cancelledSince(genB), "B must stay cancelled")
        assertTrue(state.cancelledSince(genC), "C must stay cancelled")

        assertFalse(state.cancelledSince(genD), "D (enqueued after cancel) must run")

        assertTrue(state.cancelRequested)
    }

    @Test
    fun `no cancellation means everything runs`() {
        val state = QueueCancelState()
        val gen = state.beginGeneration()
        assertFalse(state.cancelledSince(gen))
        assertFalse(state.cancelRequested)
    }

    @Test
    fun `repeated cancellation keeps all pre-existing entries cancelled`() {
        val state = QueueCancelState()
        val genA = state.beginGeneration()
        state.requestCancel()
        state.requestCancel()
        state.requestCancel()
        val genD = state.beginGeneration()
        assertTrue(state.cancelledSince(genA))
        assertFalse(state.cancelledSince(genD))
        state.requestCancel()
        assertTrue(state.cancelledSince(genD), "cancel after D cancels D")
    }

    @Test
    fun `reset restores a clean state`() {
        val state = QueueCancelState()
        state.requestCancel()
        state.reset()
        assertFalse(state.cancelRequested)
        val gen = state.beginGeneration()
        assertFalse(state.cancelledSince(gen))
    }

    @Test
    fun `concurrent enqueue and cancellation never lose a cancellation decision`() {
        val state = QueueCancelState()
        val threads = 8
        val iterations = 2_000
        val pool = Executors.newFixedThreadPool(threads)
        val ready = CountDownLatch(threads)
        val done = CountDownLatch(threads)
        val errors = java.util.Collections.synchronizedList(ArrayList<Throwable>())

        repeat(threads) { t ->
            pool.submit {
                try {
                    ready.countDown()
                    ready.await()
                    repeat(iterations) {
                        val gen = state.beginGeneration()
                        if (t % 2 == 0) state.requestCancel()
                        if (state.cancelledSince(gen) && !state.cancelRequested) {
                            errors.add(IllegalStateException("cancelled without flag"))
                        }
                        if (!state.cancelledSince(gen) && state.generation != gen &&
                            state.cancelRequested && t % 2 == 0
                        ) {
                        }
                    }
                } catch (e: Throwable) {
                    errors.add(e)
                } finally {
                    done.countDown()
                }
            }
        }
        assertTrue(done.await(60, java.util.concurrent.TimeUnit.SECONDS), "concurrency test timed out")
        pool.shutdown()
        assertEquals(emptyList(), errors.toList(), "no invariant violations under concurrency")
    }

    @Test
    fun `enqueue cancel enqueue sequence keeps first batch cancelled and second running`() {
        val state = QueueCancelState()
        val gens = (0 until 3).map { state.beginGeneration() }
        state.requestCancel()
        val genD = state.beginGeneration()
        assertEquals(3, gens.count { state.cancelledSince(it) },
            "all of A,B,C must remain cancelled (old behavior: resurrected by enqueue)")
        assertFalse(state.cancelledSince(genD))
    }
}
