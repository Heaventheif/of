package org.openfilemanager.imageedit

internal class ImageEditHistory<T>(
    baseline: T,
    private val capacity: Int = DEFAULT_CAPACITY,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val onDropped: (T) -> Unit = {}
) {

    private val past = ArrayDeque<T>()
    private val future = ArrayDeque<T>()
    private var sessionBaseline: T = baseline
    private var gestureRecording = false
    private var sliderRecording = false
    private var oneShotRecorded = false
    private var lastTextRecordAt = 0L

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    fun anyRetained(predicate: (T) -> Boolean): Boolean =
        past.any(predicate) || future.any(predicate)

    fun record(state: T) {
        past.addLast(state)
        while (past.size > capacity) onDropped(past.removeFirst())
        if (future.isNotEmpty()) {
            for (stale in future) onDropped(stale)
            future.clear()
        }
    }

    fun undo(current: T): T? {
        val previous = past.removeLastOrNull() ?: return null
        future.addLast(current)
        return previous
    }

    fun redo(current: T): T? {
        val next = future.removeLastOrNull() ?: return null
        past.addLast(current)
        return next
    }

    fun clear() {
        for (dropped in past) onDropped(dropped)
        for (dropped in future) onDropped(dropped)
        past.clear()
        future.clear()
    }

    fun recordForMutation(state: T, record: Boolean) {
        if (record && !gestureRecording && !sliderRecording) record(state)
    }

    fun beginGesture(state: T) {
        if (!gestureRecording && !sliderRecording) record(state)
        gestureRecording = true
    }

    fun endGesture() {
        gestureRecording = false
    }

    fun beginSliderCommit(state: T) {
        if (!sliderRecording && !gestureRecording) record(state)
        sliderRecording = true
    }

    fun endSliderCommit() {
        sliderRecording = false
    }

    fun beginOneShot() {
        oneShotRecorded = false
    }

    fun recordOneShot(state: T) {
        if (!oneShotRecorded) {
            record(state)
            oneShotRecorded = true
        }
    }

    fun shouldRecordTextEdit(record: Boolean): Boolean {
        if (!record) return false
        val now = nowMs()
        if (now - lastTextRecordAt > TEXT_COALESCE_MS) {
            lastTextRecordAt = now
            return true
        }
        return false
    }

    fun resetSessionBaseline(baseline: T) {
        sessionBaseline = baseline
    }

    fun isDirty(current: T): Boolean = current != sessionBaseline

    companion object {
        const val DEFAULT_CAPACITY = 60

        const val TEXT_COALESCE_MS = 800L
    }
}
