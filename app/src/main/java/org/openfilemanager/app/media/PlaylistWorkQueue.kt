package org.openfilemanager.app.media
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class PlaylistWorkQueue(
    capacity: Int = DEFAULT_CAPACITY,
    threadName: String = DEFAULT_THREAD_NAME
) {
    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val executor: ThreadPoolExecutor = newExecutor(capacity, threadName)

    val queueCapacity: Int = capacity

    fun submit(task: () -> Unit): Boolean = try {
        executor.execute { task() }
        true
    } catch (_: RejectedExecutionException) {
        false
    }

    fun pendingCount(): Int = executor.queue.size

    fun isShutdown(): Boolean = executor.isShutdown

    fun shutdownNow() {
        executor.shutdownNow()
    }

    fun awaitTermination(timeoutMs: Long): Boolean =
        executor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS)

    companion object {
        const val DEFAULT_CAPACITY = 4
        const val DEFAULT_THREAD_NAME = "music-big-playlist"

        internal fun newExecutor(capacity: Int, threadName: String): ThreadPoolExecutor {
            require(capacity > 0) { "capacity must be positive" }
            val daemonFactory = ThreadFactory { r ->
                Thread(r, threadName).apply { isDaemon = true }
            }
            return ThreadPoolExecutor(
                1, 1,
                0L, TimeUnit.MILLISECONDS,
                ArrayBlockingQueue(capacity),
                daemonFactory,
                ThreadPoolExecutor.AbortPolicy()
            ).apply { prestartCoreThread() }
        }
    }
}
