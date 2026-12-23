package org.openfilemanager.ops
import org.openfilemanager.core.OpJournal
import org.openfilemanager.core.OpRecord
import org.openfilemanager.core.OpState
import java.io.File
import java.util.concurrent.atomic.AtomicReference

internal data class BacklogEntry(val opId: String, val message: String, val isError: Boolean)

data class ScanReport(
    val journalError: Boolean = false,
    val ackStoreError: Boolean = false,
    val skippedInProgress: Boolean = false,
    val alreadyCompleted: Boolean = false,
    val overflowRetained: Int = 0,
    val legacyMigrated: Int = 0
)

class ResultDeliveryBoard(
    private val journal: OpJournal,
    private val acks: ResultAckStore,
    private val inbox: OpResultInbox,
    private val messageOf: (OpRecord) -> String,
    private val isErrorOf: (OpRecord) -> Boolean,
    private val legacySeenMarker: File? = null,
    private val legacyTerminalBefore: (Long) -> List<String> = { emptyList() },
    private val maxDurableUnacknowledged: Int = 64,
    private val pruneKeep: Int = 20,
    private val onIssue: (String, Throwable?) -> Unit = { _, _ -> },
    private val onSurfaced: (OpRecord, String) -> Unit = { _, _ -> }
) {
    private val lock = Any()

    /** Overflow-lane cap for opId-less notices (see [noticeBacklog]). */
    private companion object {
        const val MAX_NOTICE_BACKLOG = 16
    }

    private val backlog = ArrayDeque<BacklogEntry>()

    /**
     * Small bounded buffer for `opId == null` notices (follow-up /
     * recovery messages): a full inbox used to drop them silently, so
     * they get their own overflow lane with a strict cap.
     */
    private val noticeBacklog = ArrayDeque<BacklogEntry>()
    private val maxNoticeBacklog: Int = MAX_NOTICE_BACKLOG
    private val ackedLocal = HashSet<String>()

    private enum class ScanPhase { NotStarted, Scanning, Completed, Failed }
    private val scanPhase = AtomicReference(ScanPhase.NotStarted)

    val entries get() = inbox.entries
    val outcomes get() = inbox.outcomes
    fun next(): PendingResult? = inbox.next()
    fun peek(seq: Long): PendingResult? = inbox.peek(seq)

    fun scanOnce(): ScanReport {
        while (true) {
            when (val phase = scanPhase.get()) {
                ScanPhase.Completed -> return ScanReport(alreadyCompleted = true)
                ScanPhase.Scanning -> return ScanReport(skippedInProgress = true)
                ScanPhase.NotStarted, ScanPhase.Failed -> {
                    if (!scanPhase.compareAndSet(phase, ScanPhase.Scanning)) continue
                    return runScan()
                }
            }
        }
    }

    private fun runScan(): ScanReport {
        var report = ScanReport()
        val marker = legacySeenMarker
        if (marker != null) {
            runCatching { acks.migrateFromSeenMarker(marker, legacyTerminalBefore) }
                .onSuccess { migrated -> if (migrated) report = report.copy(legacyMigrated = acks.size()) }
                .onFailure { report = report.copy(ackStoreError = true) }
        }
        val acked = when (val snapshot = acks.idsSnapshot()) {
            is AckSnapshot.ReadFailure -> {
                report = report.copy(ackStoreError = true)
                onIssue("acknowledgement store is unreadable during the result scan", snapshot.cause)
                null
            }
            is AckSnapshot.Available -> snapshot.ids
        }
        if (acked == null) {
            scanPhase.set(ScanPhase.Failed)
            return report
        }
        val ops = try {
            journal.ops()
        } catch (t: Throwable) {
            report = report.copy(journalError = true)
            onIssue("journal listing failed during unacknowledged result scan", t)
            scanPhase.set(ScanPhase.Failed)
            return report
        }

        val surfaced = ArrayList<OpRecord>()
        synchronized(lock) {
            ackedLocal.addAll(acked)
            val candidates = ops.asSequence()
                .filter { it.isResult() && it.id !in ackedLocal }
                .sortedWith(compareBy<OpRecord>({ it.finishedAt }, { it.id }))
            var overflow = 0
            candidates.forEach { record ->
                if (!containsLocked(record.id)) {
                    if (inbox.hasCapacity()) {
                        if (publishLocked(messageOf(record), record.id, isErrorOf(record))) surfaced.add(record)
                    } else if (backlog.size < maxDurableUnacknowledged) {
                        backlog.add(BacklogEntry(record.id, messageOf(record), isErrorOf(record)))
                        surfaced.add(record)
                    } else {
                        overflow++
                    }
                }
            }
            if (overflow > 0) report = report.copy(overflowRetained = overflow)
        }
        surfaced.forEach { notifySurfaced(it) }
        scanPhase.set(ScanPhase.Completed)
        return report
    }

    fun publish(message: String, opId: String?, isError: Boolean): Boolean {
        if (opId != null && isDurablyAcknowledged(opId)) return false
        val accepted = synchronized(lock) {
            if (opId != null && containsLocked(opId)) return@synchronized false
            if (inbox.hasCapacity()) publishLocked(message, opId, isError)
            else if (opId != null && backlog.size < maxDurableUnacknowledged) {
                backlog.add(BacklogEntry(opId, message, isError))
                true
            } else if (opId == null && noticeBacklog.size < maxNoticeBacklog) {
                // opId-less notices (follow-up/recovery messages) get a small
                // bounded overflow lane instead of being silently dropped.
                noticeBacklog.add(BacklogEntry("", message, isError))
                true
            } else false
        }
        return accepted
    }

    fun publishOutcome(outcome: OpOutcome) = inbox.publishOutcome(outcome)

    fun acknowledge(seq: Long): Boolean {
        val entry = inbox.peek(seq) ?: return false
        val opId = entry.opId
        if (opId != null) return acknowledgeOpId(opId)
        val removed = synchronized(lock) {
            val result = inbox.acknowledge(seq) != null
            if (result) refillLocked()
            result
        }
        if (removed) refillFromJournalIfNeeded()
        return removed
    }

    fun acknowledgeOpId(opId: String): Boolean {
        if (!acks.acknowledge(opId)) {
            onIssue("failed to persist acknowledgement for $opId; kept unacknowledged", null)
            return false
        }
        synchronized(lock) {
            ackedLocal.add(opId)
            removeIdFromInboxLocked(opId)
            backlog.removeAll { it.opId == opId }
            refillLocked()
        }
        refillFromJournalIfNeeded()
        return true
    }

    fun unacknowledgedBacklogSize(): Int = synchronized(lock) { backlog.size }

    fun prune() {
        val scanReport = scanOnce()
        if (scanReport.journalError || scanReport.ackStoreError) {
            onIssue("journal prune skipped: the unacknowledged result scan is not verified", null)
            return
        }
        if (scanReport.skippedInProgress) {
            onIssue("journal prune skipped: a result scan is currently running", null)
            return
        }
        pruneVerified()
    }

    private fun pruneVerified() {
        val ops = try {
            journal.ops()
        } catch (t: Throwable) {
            onIssue("journal prune skipped: journal listing failed", t)
            return
        }
        val acked = when (val snapshot = acks.idsSnapshot()) {
            is AckSnapshot.ReadFailure -> {
                onIssue("journal prune skipped: the acknowledgement store is unreadable", snapshot.cause)
                return
            }
            is AckSnapshot.Available -> snapshot.ids
        }
        val protect = ops.asSequence()
            .filter { it.isResult() && it.id !in acked }
            .map { it.id }
            .toMutableSet()
        synchronized(lock) {
            protect.addAll(inbox.opIdsInEntries().filterNot { it in acked })
            backlog.forEach { if (it.opId !in acked) protect.add(it.opId) }
        }
        try {
            journal.prune(keep = pruneKeep, protectIds = protect)
        } catch (t: Throwable) {
            onIssue("journal prune failed", t)
            return
        }
        val remaining = try {
            journal.ops().asSequence().filter { it.isResult() }.map { it.id }.toSet()
        } catch (t: Throwable) {
            onIssue("acknowledgement compaction skipped: post-prune journal listing failed", t)
            return
        }
        if (!acks.retainOnly(remaining)) {
            onIssue("acknowledgement compaction failed; retained the previous acknowledgement store", null)
        }
    }

    private fun isDurablyAcknowledged(opId: String): Boolean {
        synchronized(lock) { if (opId in ackedLocal) return true }
        return when (val snapshot = acks.idsSnapshot()) {
            is AckSnapshot.ReadFailure -> {
                onIssue("cannot publish result while acknowledgement state is unreadable", snapshot.cause)
                scanPhase.compareAndSet(ScanPhase.Completed, ScanPhase.Failed)
                true
            }
            is AckSnapshot.Available -> {
                if (opId in snapshot.ids) synchronized(lock) { ackedLocal.add(opId) }
                opId in snapshot.ids
            }
        }
    }

    private fun containsLocked(opId: String): Boolean =
        opId in ackedLocal || opId in inbox.opIdsInEntries() || backlog.any { it.opId == opId }

    private fun publishLocked(message: String, opId: String?, isError: Boolean): Boolean {
        if (opId != null && opId in ackedLocal) return false
        if (opId != null && containsLocked(opId)) return false
        return inbox.publish(message, opId, isError)
    }

    private fun refillLocked() {
        // Notices first (FIFO): they carry user-visible follow-up messages.
        while (inbox.hasCapacity() && noticeBacklog.isNotEmpty()) {
            val entry = noticeBacklog.removeFirst()
            inbox.publish(entry.message, null, entry.isError)
        }
        while (inbox.hasCapacity() && backlog.isNotEmpty()) {
            val entry = backlog.removeFirst()
            if (entry.opId !in ackedLocal) {
                inbox.publish(entry.message, entry.opId, entry.isError)
            }
        }
    }

    private fun refillFromJournalIfNeeded() {
        val shouldFetch = synchronized(lock) { inbox.hasCapacity() && backlog.isEmpty() }
        if (!shouldFetch) return
        val acked = when (val snapshot = acks.idsSnapshot()) {
            is AckSnapshot.ReadFailure -> {
                onIssue("result refill skipped: acknowledgement store is unreadable", snapshot.cause)
                return
            }
            is AckSnapshot.Available -> snapshot.ids
        }
        val ops = try {
            journal.ops()
        } catch (t: Throwable) {
            onIssue("result refill skipped: journal listing failed", t)
            return
        }
        val surfaced = ArrayList<OpRecord>()
        synchronized(lock) {
            ackedLocal.addAll(acked)
            if (!inbox.hasCapacity() || backlog.isNotEmpty()) return
            val candidates = ops.asSequence()
                .filter { it.isResult() && it.id !in ackedLocal && !containsLocked(it.id) }
                .sortedWith(compareBy<OpRecord>({ it.finishedAt }, { it.id }))
            candidates.forEach { record ->
                if (inbox.hasCapacity()) {
                    if (inbox.publish(messageOf(record), record.id, isErrorOf(record))) surfaced.add(record)
                } else if (backlog.size < maxDurableUnacknowledged) {
                    backlog.add(BacklogEntry(record.id, messageOf(record), isErrorOf(record)))
                    surfaced.add(record)
                } else {
                    return@forEach
                }
            }
        }
        surfaced.forEach { notifySurfaced(it) }
    }

    private fun notifySurfaced(record: OpRecord) {
        runCatching { onSurfaced(record, messageOf(record)) }
            .onFailure { onIssue("surfaced-result callback failed for ${record.id}", it) }
    }

    private fun removeIdFromInboxLocked(opId: String) {
        inbox.entries.value.filter { it.opId == opId }.forEach { inbox.acknowledge(it.seq) }
    }
}

fun OpRecord.isResult(): Boolean =
    state == OpState.FINISHED || state == OpState.FAILED || state == OpState.CANCELLED
