package org.openfilemanager.imageedit

internal class SessionSlot<S : Any>(
    private val create: () -> S,
    private val dispose: (S) -> Unit,
    private val later: (block: () -> Unit) -> Unit
) {
    private var id: Long? = null
    private var value: S? = null

    fun open(session: Long): S {
        val current = value
        if (current != null && id == session) return current
        if (current != null) later { dispose(current) }
        return create().also { value = it; id = session }
    }

    fun release(session: Long) = later {
        if (id == session) {
            value?.let(dispose)
            value = null
            id = null
        }
    }

    fun closeNow() {
        value?.let(dispose)
        value = null
        id = null
    }
}
