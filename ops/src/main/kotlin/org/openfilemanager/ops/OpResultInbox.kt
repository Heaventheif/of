package org.openfilemanager.ops
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

data class PendingResult(
    val seq: Long,
    val opId: String?,
    val message: String,
    val outcome: OpOutcome?,
    val isError: Boolean = false
)

class OpResultInbox(
    private val fallbackScope: CoroutineScope,
    private val outcomeBufferCapacity: Int = 16,
    private val maxEntries: Int = 8
) {
    private val seq = AtomicLong(1)
    private val pendingOutcomes = LinkedHashMap<String, OpOutcome>()

    private val _entries = MutableStateFlow<List<PendingResult>>(emptyList())
    val entries: StateFlow<List<PendingResult>> = _entries.asStateFlow()

    private val _outcomes = MutableSharedFlow<OpOutcome>(extraBufferCapacity = outcomeBufferCapacity)
    val outcomes: SharedFlow<OpOutcome> = _outcomes.asSharedFlow()

    fun next(): PendingResult? = _entries.value.firstOrNull()

    fun peek(seq: Long): PendingResult? = synchronized(this) {
        _entries.value.firstOrNull { it.seq == seq }
    }

    fun opIdsInEntries(): Set<String> = synchronized(this) {
        _entries.value.mapNotNull { it.opId }.toHashSet()
    }

    fun hasCapacity(): Boolean = synchronized(this) {
        _entries.value.size < maxEntries
    }

    fun acknowledge(seq: Long): PendingResult? {
        return synchronized(this) {
            val current = _entries.value
            current.firstOrNull { it.seq == seq }?.also {
                _entries.value = current.filterNot { it.seq == seq }
            }
        }
    }

    fun publish(message: String, opId: String?, isError: Boolean): Boolean = synchronized(this) {
        if (_entries.value.any { it.opId == opId && it.message == message && it.isError == isError }) {
            return false
        }
        if (_entries.value.size >= maxEntries) return false
        val outcome = opId?.let { pendingOutcomes.remove(it) }
        _entries.value = _entries.value + PendingResult(seq.getAndIncrement(), opId, message, outcome, isError)
        true
    }

    fun publishOutcome(outcome: OpOutcome) {
        if (!_outcomes.tryEmit(outcome)) {
            fallbackScope.launch { _outcomes.emit(outcome) }
        }
        attach(outcome)
    }

    private fun attach(outcome: OpOutcome) = synchronized(this) {
        val cur = _entries.value
        // Strict opId match only: attaching to an unrelated entry would show
        // one operation's failure as another's result.
        val idx = cur.indexOfLast { it.outcome == null && it.opId == outcome.opId }
        if (idx >= 0) {
            val updated = cur[idx].copy(outcome = outcome)
            _entries.value = cur.toMutableList().also { it[idx] = updated }
            return@synchronized
        }
        // Outcome published before its result: keep it until the result arrives.
        // No cap/eviction (M4): a dropped outcome would make the later result
        // render as success (the snackbar kind is chosen from the outcome).
        // Every runOp path publishes the result right after its outcome, so
        // this map drains continuously; it is bounded by live op ids.
        val id = outcome.opId ?: return@synchronized
        pendingOutcomes[id] = outcome
    }
}
