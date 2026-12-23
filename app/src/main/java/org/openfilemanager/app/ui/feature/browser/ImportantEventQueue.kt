package org.openfilemanager.app.ui.feature.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.openfilemanager.app.ui.common.UiEvent
import java.util.UUID

class QueuedEvent(val id: String, val event: UiEvent)

/**
 * Bounded, session-only queue of important UI events (rename undos, extracted
 * files to open). Events live until the user acknowledges them or the process
 * dies; nothing is persisted, and a full queue rejects new events instead of
 * evicting unacknowledged ones.
 */
internal class ImportantEventQueue(
    private val capacity: Int = 16
) {
    private val _events = MutableStateFlow<List<QueuedEvent>>(emptyList())
    val events: StateFlow<List<QueuedEvent>> = _events.asStateFlow()

    init {
        require(capacity > 0)
    }

    fun add(event: UiEvent, onOverflow: (Int) -> Unit = {}): Boolean = synchronized(this) {
        if (_events.value.size >= capacity) {
            onOverflow(1)
            return false
        }
        _events.value = _events.value + QueuedEvent(UUID.randomUUID().toString(), event)
        true
    }

    fun acknowledge(id: String): Boolean = synchronized(this) {
        val current = _events.value
        if (current.none { it.id == id }) return false
        _events.value = current.filterNot { it.id == id }
        true
    }

    fun dropped(): Int = 0

    fun size(): Int = synchronized(this) { _events.value.size }
}
