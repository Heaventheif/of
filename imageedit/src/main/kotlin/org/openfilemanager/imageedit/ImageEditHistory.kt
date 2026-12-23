package org.openfilemanager.imageedit

internal class ImageEditHistory<T>(
    baseline: T,
    private val capacity: Int = DEFAULT_CAPACITY,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val onDropped: (T) -> Unit = {},
    /**
     * Memory cost of everything the history retains (called with the current
     * past+future state list after each record). Used with [maxCostBytes] to
     * bound bitmap retention: an entry-count cap alone lets 60 snapshots pin
     * 60 distinct ~16 MB overlay bitmaps in a heavy session.
     */
    private val retainedCostOf: (List<T>) -> Long = { 0L },
    private val maxCostBytes: Long = DEFAULT_MAX_COST_BYTES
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
        trimToMemoryBudget()
    }

    /**
     * Evicts the OLDEST undo states until the retained cost fits the memory
     * budget. At least one undo step always survives: a single expensive
     * snapshot must not wipe out undo entirely.
     */
    private fun trimToMemoryBudget() {
        while (past.size > 1 && retainedCostOf(past.toList() + future.toList()) > maxCostBytes) {
            onDropped(past.removeFirst())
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

        /**
         * Default retained-cost budget. Overlay bitmaps are decoded at
         * ≤2048 px (≤ ~16.7 MB ARGB_8888), so this keeps roughly a dozen
         * full-size overlay undo steps — more for smaller overlays — instead
         * of the unbounded hundreds of MB the count-only cap allowed.
         */
        const val DEFAULT_MAX_COST_BYTES = 192L * 1024 * 1024

        const val TEXT_COALESCE_MS = 800L
    }
}
