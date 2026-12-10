package org.openfilemanager.ops
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.openfilemanager.core.ConflictDecision
import org.openfilemanager.core.ConflictPolicy

internal suspend fun awaitConflictDecision(
    deferred: CompletableDeferred<ConflictDecision>,
    timeoutMs: Long,
    refreshMs: Long,
    onElapsedMinutes: (Int) -> Unit,
    now: () -> Long = { System.nanoTime() / 1_000_000L }
): ConflictDecision {
    val start = now()
    while (true) {
        val elapsed = now() - start
        val remaining = timeoutMs - elapsed
        if (remaining <= 0L) {
            return if (deferred.isCompleted) deferred.await()
            else ConflictDecision(ConflictPolicy.SKIP, false)
        }
        val slice = minOf(refreshMs, remaining)
        val decision = withTimeoutOrNull(slice) { deferred.await() }
        if (decision != null) return decision
        onElapsedMinutes(((now() - start) / 60_000L).toInt())
    }
}
