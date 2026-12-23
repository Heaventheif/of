package org.openfilemanager.ops
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.openfilemanager.core.OpKind

enum class OpPhase { QUEUED, ACTIVE, FINISHED, FAILED, CANCELLED, INTERRUPTED, REJECTED }

val OpPhase.isTerminal: Boolean
    get() = this == OpPhase.FINISHED || this == OpPhase.FAILED || this == OpPhase.CANCELLED ||
        this == OpPhase.INTERRUPTED || this == OpPhase.REJECTED

data class OpExecutionState(
    val opId: String,
    val phase: OpPhase,
    val label: String = "",
    val progress: OpProgressInfo? = null,
    val kind: OpKind? = null,
    val outcome: OpOutcome? = null,
    val message: String = "",
    val timestampMs: Long = 0
)

class OpStateBoard(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val maxTerminalEntries: Int = 32
) {
    private val lock = Any()

    private val _states = MutableStateFlow<Map<String, OpExecutionState>>(emptyMap())
    val states: StateFlow<Map<String, OpExecutionState>> = _states.asStateFlow()

    fun state(opId: String): OpExecutionState? = _states.value[opId]

    fun setQueued(opId: String, kind: OpKind?, label: String = "") = synchronized(lock) {
        if (!OpLifecycle.canTransition(_states.value[opId]?.phase, OpPhase.QUEUED)) return@synchronized
        put(OpExecutionState(opId, OpPhase.QUEUED, label, kind = kind, timestampMs = nowMs()))
    }

    fun setActive(opId: String, label: String = "") = synchronized(lock) {
        val prev = _states.value[opId]
        if (!OpLifecycle.canTransition(prev?.phase, OpPhase.ACTIVE)) return@synchronized
        put(
            OpExecutionState(
                opId, OpPhase.ACTIVE, label.ifBlank { prev?.label ?: "" }, prev?.progress,
                prev?.kind, prev?.outcome, prev?.message ?: "", nowMs()
            )
        )
    }

    fun setLabel(opId: String, label: String) = synchronized(lock) {
        val prev = _states.value[opId] ?: OpExecutionState(opId, OpPhase.ACTIVE, label, timestampMs = nowMs())
        put(prev.copy(label = label, timestampMs = nowMs()))
    }

    fun setProgress(opId: String, progress: OpProgressInfo) = synchronized(lock) {
        val prev = _states.value[opId] ?: return
        if (prev.phase != OpPhase.ACTIVE) return
        put(prev.copy(progress = progress, timestampMs = nowMs()))
    }

    fun setTerminal(opId: String, phase: OpPhase, kind: OpKind?, outcome: OpOutcome?, message: String) = synchronized(lock) {
        val prev = _states.value[opId]
        if (!OpLifecycle.canTransition(prev?.phase, phase)) return@synchronized
        put(
            OpExecutionState(
                opId, phase, prev?.label ?: "", null, kind ?: prev?.kind, outcome,
                message.ifBlank { prev?.message ?: "" }, nowMs()
            )
        )
        evictTerminalLocked()
    }

    fun setRejected(opId: String, kind: OpKind?, message: String) {
        setTerminal(opId, OpPhase.REJECTED, kind, null, message)
    }

    fun onResultAcknowledged(opId: String): Boolean = synchronized(lock) {
        val cur = _states.value[opId] ?: return false
        if (!cur.phase.isTerminal) return false
        remove(opId)
        true
    }

    fun clear(opId: String) = synchronized(lock) { remove(opId) }

    fun clearNonTerminal() = synchronized(lock) {
        val stale = _states.value.values.filterNot { it.phase.isTerminal }.map { it.opId }
        if (stale.isNotEmpty()) {
            _states.value = LinkedHashMap(_states.value).apply { stale.forEach { remove(it) } }
        }
    }

    private fun put(state: OpExecutionState) {
        _states.value = LinkedHashMap(_states.value).apply { put(state.opId, state) }
    }

    private fun remove(opId: String) {
        if (opId in _states.value) {
            _states.value = LinkedHashMap(_states.value).apply { remove(opId) }
        }
    }

    private fun evictTerminalLocked() {
        val current = _states.value
        val terminalIds = current.values.filter { it.phase.isTerminal }.map { it.opId }
        if (terminalIds.size <= maxTerminalEntries) return
        val excess = terminalIds.size - maxTerminalEntries
        val evict = LinkedHashSet(terminalIds.sortedBy { current[it]?.timestampMs ?: 0L }.take(excess))
        _states.value = LinkedHashMap(current).apply { evict.forEach { remove(it) } }
    }
}
