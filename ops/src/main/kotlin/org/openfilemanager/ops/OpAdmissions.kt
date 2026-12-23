package org.openfilemanager.ops
import org.openfilemanager.core.OpJournal
import org.openfilemanager.core.OpState

sealed interface AdmissionDecision {
    data object Accepted : AdmissionDecision
    data class QueueFull(val limit: Int) : AdmissionDecision
    data class Duplicate(val opId: String) : AdmissionDecision
}

class OpAdmissions(
    private val limit: Int,
    private val journal: OpJournal
) {
    private val lock = Any()

    // opId -> monotonic admission ticket. Tickets give markAllOrphaned a
    // stable ceiling: only admissions that existed at that point are orphans.
    private val admitted = LinkedHashMap<String, Long>()
    private var nextTicket = 0L

    /**
     * Op ids whose admission leaked from a dead service instance. A queued
     * entry whose orchestrator went away never runs its release path, so the
     * next service creation must reclaim exactly these - and nothing else.
     */
    private val orphaned = HashSet<String>()

    fun reserve(opId: String, resume: Boolean = false): AdmissionDecision = synchronized(lock) {
        if (opId in admitted) return AdmissionDecision.Duplicate(opId)
        if (!resume) {
            val state = runCatching { journal.op(opId)?.state }.getOrNull()
            if (state == OpState.RUNNING || state == OpState.INTERRUPTED) {
                return AdmissionDecision.Duplicate(opId)
            }
        }
        if (admitted.size >= limit) return AdmissionDecision.QueueFull(limit)
        admitted[opId] = ++nextTicket
        AdmissionDecision.Accepted
    }

    fun release(opId: String) {
        synchronized(lock) {
            admitted.remove(opId)
            orphaned.remove(opId)
        }
    }

    fun releaseAll() {
        synchronized(lock) {
            admitted.clear()
            orphaned.clear()
        }
    }

    /**
     * Tags only the admissions in [opIds] as leaked from a dead service
     * instance. A service must pass the ops it actually consumed, never a
     * blanket tag, so reservations made concurrently for a replacement
     * service survive.
     */
    fun markOrphaned(opIds: Collection<String>) {
        if (opIds.isEmpty()) return
        synchronized(lock) {
            for (id in opIds) if (id in admitted) orphaned.add(id)
        }
    }

    /**
     * Tags every admission up to [ceiling] as leaked from a service that is
     * being destroyed. Admissions issued after the ceiling are never tagged.
     * Callers that race with a replacement service must pass a snapshot of
     * their own tickets (see [markOrphaned]) or a saved [ticketCeiling], not
     * the default: Long.MAX_VALUE tags every later reservation too.
     */
    fun markAllOrphaned(ceiling: Long = Long.MAX_VALUE) {
        synchronized(lock) {
            val max = minOf(ceiling, nextTicket)
            for ((opId, ticket) in admitted) if (ticket <= max) orphaned.add(opId)
        }
    }

    /** Current ticket value; pass to [markAllOrphaned] as a stable ceiling. */
    fun ticketCeiling(): Long = synchronized(lock) { nextTicket }

    /** Releases only admissions marked by [markAllOrphaned]; returns how many were released. */
    fun releaseOrphaned(): Int = synchronized(lock) {
        var released = 0
        val it = orphaned.iterator()
        while (it.hasNext()) {
            val opId = it.next()
            it.remove()
            if (admitted.remove(opId) != null) released++
        }
        released
    }

    fun size(): Int = synchronized(lock) { admitted.size }

    fun admittedOpIds(): Set<String> = synchronized(lock) { admitted.keys.toSet() }

    companion object {
        const val DEFAULT_LIMIT = 16
    }
}
