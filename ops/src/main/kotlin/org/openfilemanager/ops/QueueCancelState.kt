package org.openfilemanager.ops
class QueueCancelState {

    private val lock = Any()

    @Volatile
    var cancelRequested: Boolean = false
        private set

    @Volatile
    var generation: Long = 0L
        private set

    fun requestCancel() {
        synchronized(lock) {
            cancelRequested = true
            generation++
        }
    }

    fun beginGeneration(): Long = synchronized(lock) { generation }

    fun cancelledSince(enqueuedAt: Long): Boolean = synchronized(lock) {
        cancelRequested && generation != enqueuedAt
    }

    fun reset() {
        synchronized(lock) {
            cancelRequested = false
            generation = 0L
        }
    }
}
