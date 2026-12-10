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
    private val journal: OpJournal,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {
    private val lock = Any()

    private val admitted = LinkedHashMap<String, Long>()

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
        admitted[opId] = nowMs()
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

    /** Tags every live admission as leaked from a service that is being destroyed. */
    fun markAllOrphaned() {
        synchronized(lock) { orphaned.addAll(admitted.keys) }
    }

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
