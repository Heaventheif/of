package org.openfilemanager.app.platform

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** JVM test for the WU-F L3 fix: a failed drop-summary offer must restore the count. */
class AppLogDropCountTest {

    private fun field(name: String) =
        AppLog::class.java.getDeclaredField(name).apply { isAccessible = true }

    @Suppress("UNCHECKED_CAST")
    private val queue: ArrayBlockingQueue<String> get() = field("queue").get(AppLog) as ArrayBlockingQueue<String>
    private val dropped: AtomicLong get() = field("dropped").get(AppLog) as AtomicLong

    @Test
    fun `drop count survives a failed summary offer and clears when the summary is queued`() {
        val q = queue
        val d = dropped
        q.clear()
        d.set(0L)
        try {
            repeat(q.remainingCapacity()) { AppLog.i("test", "fill-$it") }
            assertEquals(q.remainingCapacity(), 0)

            AppLog.i("test", "overflow")
            assertEquals(1L, d.get(), "an overflowed entry is counted as dropped")

            // Free one slot: the new entry takes it, the summary offer fails and
            // must put the drop count back instead of losing it.
            q.poll()
            AppLog.i("test", "after-one-free")
            assertEquals(1L, d.get(), "failed summary offer must restore the drop count")

            // Free two slots: the entry takes one, the summary takes the other.
            q.poll()
            q.poll()
            AppLog.i("test", "after-two-free")
            assertEquals(0L, d.get(), "successful summary offer clears the drop count")
            assertTrue(
                q.any { it.contains("1 log entries dropped (queue overflow)") },
                "the summary line must be in the queue"
            )
        } finally {
            q.clear()
            d.set(0L)
        }
    }
}
