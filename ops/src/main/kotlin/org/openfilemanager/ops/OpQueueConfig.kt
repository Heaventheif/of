package org.openfilemanager.ops

/**
 * Single configuration object for operation-queue limits (admission capacity,
 * wake-lock timeout, and related defaults).
 */
data class OpQueueConfig(
    val queueCapacity: Int = OpAdmissions.DEFAULT_LIMIT,
    val wakeLockTimeoutMs: Long = 5L * 60 * 60 * 1000,
    val stalePendingMs: Long = 60L * 60 * 1000,
    val conflictTimeoutMs: Long = 10L * 60 * 1000,
    val conflictRefreshMs: Long = 60L * 1000
)
