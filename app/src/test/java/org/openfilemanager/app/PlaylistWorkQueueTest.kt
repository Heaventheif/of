package org.openfilemanager.app

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.openfilemanager.app.media.PlaylistWorkQueue

class PlaylistWorkQueueTest {

    private fun awaitTrue(deadlineMs: Long = 5_000, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + deadlineMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return true
            Thread.sleep(5)
        }
        return cond()
    }

    @Test
    fun `executor uses a bounded blocking queue with the configured capacity`() {
        val executor = PlaylistWorkQueue.newExecutor(capacity = 3, threadName = "test-playlist")
        try {
            assertTrue(executor.queue is ArrayBlockingQueue, "queue must be bounded, was ${executor.queue.javaClass}")
            assertEquals(3, executor.queue.remainingCapacity(), "capacity is enforced by ArrayBlockingQueue(3)")
            assertEquals(1, executor.maximumPoolSize, "single worker preserves submission order")
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `normal playlist submissions run in order on a daemon worker`() {
        val queue = PlaylistWorkQueue(capacity = 4, threadName = "test-playlist-order")
        try {
            val order = mutableListOf<String>()
            val lock = Any()
            val workerInfo = mutableListOf<Pair<String, Boolean>>()
            repeat(3) { i ->
                assertTrue(queue.submit({
                    synchronized(lock) {
                        workerInfo += Thread.currentThread().name to Thread.currentThread().isDaemon
                        order += "task$i"
                    }
                }), "task$i accepted")
            }
            assertTrue(awaitTrue { synchronized(lock) { order.size == 3 } }, "all tasks complete")
            assertEquals(listOf("task0", "task1", "task2"), synchronized(lock) { order.toList() })
            assertTrue(
                synchronized(lock) { workerInfo.all { it.first == "test-playlist-order" && it.second } },
                "dedicated daemon worker: $workerInfo"
            )
        } finally {
            queue.shutdownNow()
            queue.awaitTermination(5_000)
        }
    }

    @Test
    fun `queue capacity is enforced and overflow is rejected observably`() {
        val queue = PlaylistWorkQueue(capacity = 2, threadName = "test-playlist-full")
        val release = CountDownLatch(1)
        val running = CountDownLatch(1)
        try {
            assertTrue(queue.submit { running.countDown(); release.await(5, TimeUnit.SECONDS) }, "blocking task accepted")
            assertTrue(running.await(5, TimeUnit.SECONDS), "worker dequeued the blocking task")
            assertTrue(queue.submit { }, "waiting task 1 accepted")
            assertTrue(queue.submit { }, "waiting task 2 accepted")
            assertEquals(2, queue.pendingCount(), "queue holds exactly its capacity")
            assertFalse(queue.submit { }, "saturated queue must reject instead of growing")
            assertEquals(2, queue.pendingCount(), "rejected task is not retained")
        } finally {
            release.countDown()
        }
        assertTrue(awaitTrue { queue.pendingCount() == 0 }, "completed tasks release their queue slots")
        queue.shutdownNow()
        assertTrue(queue.awaitTermination(5_000))
    }

    @Test
    fun `raw executor throws RejectedExecutionException past capacity`() {
        val executor = PlaylistWorkQueue.newExecutor(capacity = 1, threadName = "test-playlist-raw")
        val release = CountDownLatch(1)
        val running = CountDownLatch(1)
        try {
            executor.execute { running.countDown(); release.await(5, TimeUnit.SECONDS) }
            assertTrue(running.await(5, TimeUnit.SECONDS), "worker dequeued the blocking task")
            executor.execute { }
            assertFailsWith<RejectedExecutionException> {
                executor.execute { }
            }
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `repeated submissions cannot grow the queue without bound`() {
        val queue = PlaylistWorkQueue(capacity = 2, threadName = "test-playlist-storm")
        val release = CountDownLatch(1)
        val running = CountDownLatch(1)
        try {
            assertTrue(queue.submit { running.countDown(); release.await(5, TimeUnit.SECONDS) })
            assertTrue(running.await(5, TimeUnit.SECONDS), "worker dequeued the blocking task")
            var accepted = 0
            repeat(50) { if (queue.submit { }) accepted++ }
            assertEquals(2, accepted, "of 50 extra submissions only the queue capacity is accepted")
            assertEquals(2, queue.pendingCount())
        } finally {
            release.countDown()
        }
        assertTrue(awaitTrue { queue.pendingCount() == 0 })
        queue.shutdownNow()
        assertTrue(queue.awaitTermination(5_000))
    }

    @Test
    fun `submit after shutdown is refused and leaves no orphaned worker`() {
        val queue = PlaylistWorkQueue(capacity = 2, threadName = "test-playlist-stop")
        assertTrue(queue.submit { })
        queue.shutdownNow()
        assertTrue(queue.isShutdown())
        assertTrue(queue.awaitTermination(5_000), "worker terminates after shutdownNow")
        assertFalse(queue.submit { }, "post-shutdown submission is rejected observably")
    }
}
