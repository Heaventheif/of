package org.openfilemanager.ops
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import org.openfilemanager.core.ConflictDecision
import org.openfilemanager.core.ConflictPolicy
import org.openfilemanager.core.ConflictRequest
import org.openfilemanager.core.FileOpEngine
import org.openfilemanager.core.FileOpProgress
import org.openfilemanager.core.FileOpStats
import org.openfilemanager.core.OpJournal
import org.openfilemanager.core.OpKind
import org.openfilemanager.core.OpMessage
import org.openfilemanager.core.OpState
import org.openfilemanager.core.OperationCancelledException
import org.openfilemanager.core.ReplaceBackupStore
import org.openfilemanager.core.TargetInsideSourceException
import java.io.File
import java.nio.file.Path

interface OrchestratorHub {
    val journal: OpJournal
    val replaceBackups: ReplaceBackupStore?
    val admissions: OpAdmissions
    val stateBoard: OpStateBoard

    /**
     * Runs [block] holding the single operation/recovery lock. Every executed
     * operation and every recovery pass (journal scan, replace-backup
     * reconcile, temp cleanup) must run through this so a recovery pass can
     * never observe - let alone "fix" - files while an operation is between
     * two of its own steps. Must never be re-entered from inside itself.
     */
    suspend fun <T> withOpLock(block: suspend () -> T): T

    fun publishProgress(info: OpProgressInfo?)
    fun publishResult(message: String, opId: String?, isError: Boolean = false)
    fun publishOutcome(outcome: OpOutcome)
    fun publishConflict(pending: PendingConflict?)
    fun cancelPendingConflictDecision()
    fun requestRecoveryCheck()
    fun markOpActive(opId: String)
    fun markOpFinished(opId: String)
    /** Frees a resume dispatch marker when the resume never reached runOp. */
    fun clearResumeDispatched(opId: String) {}
    fun isStopRequested(opId: String): Boolean
    fun clearStopRequest(opId: String)
    fun requestStopOp(opId: String?)
    fun requestCancelQueue()
    val queueCancelRequested: Boolean
    fun isQueueCancelledSince(generation: Long): Boolean
    fun pruneJournal() {
        runCatching { journal.prune() }
    }
    fun onRecoveryOutcome(outcome: RecoveryOutcome) {}
}

interface ArchiveOpRunner {
    suspend fun runCompress(request: OpRequest.Compress): ArchiveRunResult
    suspend fun runExtract(request: OpRequest.Extract, policy: ConflictPolicy): ArchiveRunResult
}

/**
 * Result of an archive operation, returned to [FileOpOrchestrator] which is
 * the single owner of result/outcome/terminal-state publishing. The optional
 * [followUpMessage] carries a secondary notice (e.g. a preserved replace
 * backup) that is published after the primary message.
 */
data class ArchiveRunResult(
    val message: String,
    val outcome: OpOutcome,
    val followUpMessage: String? = null
)

interface OpMessages {
    fun kindLabel(request: OpRequest): String
    fun summary(label: String, stats: FileOpStats): String
    fun cancelledResumable(): String
    fun timeout(): String
    fun notStartedAfterFatal(): String
    fun invalidRequest(): String
    fun stopped(cause: String): String
    fun fatalStopped(label: String): String
    fun targetInsideSource(cause: String?): String
    fun fatalJournal(label: String): String
    fun queueFull(limit: Int): String
    fun duplicateRejected(): String
}

interface OpExecutionHooks {
    fun onOpStarted(opId: String) {}
    fun onOpFinished(opId: String) {}
    /** Recovery path: reports which op was enqueued so a service can track it. */
    fun onEntryEnqueued(opId: String) { onEntryEnqueued() }
    fun onEntryEnqueued() {}
    fun onEntrySettled() {}
}

class OrchestratorEntry(
    val request: OpRequest,
    val queueGeneration: Long = -1L,
    val fromRecovery: Boolean = false
)

/**
 * Serial queue that settles [OpRequest]s one at a time.
 *
 * The `requests` channel capacity must stay coupled to the admission limit:
 * [recover] and [submit] only place entries that were first admitted, and
 * admissions are capped at the same number, so the buffer can never overflow
 * before the consumer loop starts. [recover] uses [Channel.trySend] with an
 * explicit rejection path so a mismatch degrades to "request deferred on
 * disk" instead of a deadlock.
 */
class FileOpOrchestrator(
    private val scope: CoroutineScope,
    private val filesRoot: File,
    private val hub: OrchestratorHub,
    private val conflictPolicy: suspend () -> ConflictPolicy,
    private val archive: ArchiveOpRunner,
    private val messages: OpMessages,
    private val sameVolume: (Path, Path) -> Boolean,
    private val hooks: OpExecutionHooks = object : OpExecutionHooks {},
    private val config: OpQueueConfig = OpQueueConfig(),
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val logError: (tag: String, message: String, error: Throwable?) -> Unit = { _, _, _ -> },
    private val recoveryScan: (() -> RecoveryScan)? = null
) {
    /**
     * Test seam: overrides the physical move used by replace flows (see
     * FileOpEngine.moveStep). Production leaves it null so AtomicIO runs.
     */
    @Volatile
    var moveStep: ((src: Path, dst: Path, replace: Boolean) -> Unit)? = null
    private val requests = Channel<OrchestratorEntry>(config.queueCapacity)

    private var currentLabel = ""

    @Volatile
    private var activeOpId: String? = null

    @Volatile
    var timedOut: Boolean = false
        private set

    @Volatile
    private var fatalStop = false

    private val inFlight = java.util.Collections.synchronizedSet(HashSet<String>())

    private val scanPending: () -> RecoveryScan =
        recoveryScan ?: { PendingRequestStore.recoverActive(filesRoot, hub.journal, config.stalePendingMs) }

    private val recoveryDone = CompletableDeferred<Unit>()

    /**
     * Completes once the recovery pass launched by [start] has finished
     * re-enqueueing (or discarding) stranded requests. Service-side stop
     * decisions must await this so a sticky restart cannot stop the service
     * while recovered items are still being scheduled.
     */
    suspend fun awaitRecovery() = recoveryDone.await()

    /**
     * Waits until no submitted entry is in flight (running or queued), or
     * until [timeoutMs] elapses. Used by the service data-sync timeout path
     * so a running operation can observe the timeout, persist its
     * INTERRUPTED journal state and settle before the scope is cancelled.
     * Returns true when idle was reached, false on timeout.
     */
    suspend fun awaitIdle(timeoutMs: Long): Boolean =
        kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
            while (inFlight.isNotEmpty()) kotlinx.coroutines.delay(IDLE_POLL_MS)
            true
        } ?: false

    fun start() {
        scope.launch {
            val purgeFailures = runCatching { PendingRequestStore.purgeOlderThan(filesRoot, config.stalePendingMs) }
                .getOrDefault(1)
            if (purgeFailures > 0) logError("ops", "pending request cleanup reported $purgeFailures failure(s)", null)
            try {
                recover()
            } finally {
                recoveryDone.complete(Unit)
            }
            for (entry in requests) {
                settle(entry)
                hooks.onEntrySettled()
            }
        }
    }

    fun submit(request: OpRequest, queueGeneration: Long): Boolean {
        val opId = opIdOf(request)
        // inFlight covers both queued and running entries, so it is race-free
        // even while the consumer has dequeued an entry but not yet set activeOpId.
        // REV-M10: flag reset and inFlight.add are ONE atomic step; splitting
        // them let an interleaving submission reset fatalStop while this
        // entry was being added (or vice versa).
        val added = synchronized(inFlight) {
            if (inFlight.isEmpty()) {
                // Idle queue: everything queued earlier has settled, so a
                // stale fatal-stop/timeout flag must not affect the new submission.
                timedOut = false
                fatalStop = false
            }
            inFlight.add(opId)
        }
        if (!added) {
            hub.publishResult(messages.duplicateRejected(), opId, isError = true)
            return false
        }
        val entry = OrchestratorEntry(request, queueGeneration)
        // Announce the queued state BEFORE the entry is visible to the consumer:
        // otherwise the op can already be ACTIVE or terminal when this line runs
        // and overwrite that newer state with QUEUED.
        hub.stateBoard.setQueued(opId, kindOf(request, hub.journal), messages.kindLabel(request))
        if (!requests.trySend(entry).isSuccess) {
            inFlight.remove(opId)
            rejectEntry(request, messages.queueFull(config.queueCapacity))
            return false
        }
        return true
    }

    fun setRunningLabel(label: String) {
        currentLabel = label
        activeOpId?.let { hub.stateBoard.setLabel(it, label) }
    }

    fun handleDataSyncTimeout() {
        timedOut = true
        hub.requestStopOp(activeOpId)
        hub.requestCancelQueue()
        hub.cancelPendingConflictDecision()
    }

    /**
     * Data-sync timeout fallback: an operation did not settle within the
     * service's bounded wait. Persist INTERRUPTED for the still-active op
     * ids so a scope cancellation cannot leave them RUNNING in the journal
     * (their recovery must be driven by the recovery flow, not by a lost
     * terminal state). Counts mirror the timedOut branch of runOp.
     */
    fun markUnsettledInterrupted(opIds: Collection<String>) {
        for (opId in opIds) {
            runCatching {
                val items = hub.journal.items(opId)
                val done = items.count { it.state == org.openfilemanager.core.ItemState.DONE }
                val failed = items.count { it.state == org.openfilemanager.core.ItemState.FAILED }
                val skipped = items.count { it.state == org.openfilemanager.core.ItemState.SKIPPED }
                hub.journal.finishOp(opId, OpState.INTERRUPTED, done, failed, skipped, OpMessage.Timeout.encode())
            }.onFailure { logError("ops", "timeout fallback journal write failed for $opId", it) }
        }
    }

    fun shutdown() {
        hub.requestCancelQueue()
        hub.cancelPendingConflictDecision()
        hub.stateBoard.clearNonTerminal()
    }

    private suspend fun recover() {
        val scan = try {
            scanPending()
        } catch (e: CancellationException) {
            hub.onRecoveryOutcome(RecoveryOutcome.Cancelled)
            throw e
        } catch (e: java.io.IOException) {
            hub.onRecoveryOutcome(RecoveryOutcome.Failed(e))
            logError("ops", "recovery scan failed; pending requests and journal data are preserved", e)
            return
        } catch (e: Exception) {
            hub.onRecoveryOutcome(RecoveryOutcome.Failed(e))
            logError("ops", "recovery scan failed unexpectedly; pending requests and journal data are preserved", e)
            return
        }
        for ((opId, stored) in scan.recovered) {
            val request = stored.toOpRequest(opId)
            if (request == null) {
                runCatching { PendingRequestStore.clearActive(filesRoot, opId) }
                runCatching { PendingRequestStore.removePending(filesRoot, opId) }
                continue
            }
            when (hub.admissions.reserve(opId)) {
                AdmissionDecision.Accepted -> {
                    inFlight.add(opId)
                    hub.stateBoard.setQueued(opId, kindOf(request, hub.journal), messages.kindLabel(request))
                    if (requests.trySend(OrchestratorEntry(request, fromRecovery = true)).isSuccess) {
                        hooks.onEntryEnqueued(opId)
                        logError("ops", "recovered pending request from a previous run ($opId)", null)
                    } else {
                        // The buffer is full (fresh intents already occupy it
                        // and the consumer loop has not drained them yet).
                        // trySend - unlike send - cannot deadlock before the
                        // consumer starts. Keep the request on disk for a
                        // later service start instead.
                        inFlight.remove(opId)
                        hub.admissions.release(opId)
                        hub.stateBoard.setRejected(
                            opId, kindOf(request, hub.journal), messages.queueFull(config.queueCapacity)
                        )
                        logError("ops", "recovered request deferred, queue buffer full ($opId)", null)
                    }
                }
                else -> logError("ops", "recovered request deferred, admission refused ($opId)", null)
            }
        }
        val outcome = when {
            scan.suspects.isNotEmpty() -> RecoveryOutcome.Partial(scan.recovered.size, scan.suspects.size)
            scan.recovered.isEmpty() -> RecoveryOutcome.NoPending
            else -> RecoveryOutcome.Recovered(scan.recovered.size)
        }
        hub.onRecoveryOutcome(outcome)
    }

    private suspend fun settle(entry: OrchestratorEntry) {
        try {
            settleInner(entry)
        } finally {
            inFlight.remove(opIdOf(entry.request))
        }
    }

    private suspend fun settleInner(entry: OrchestratorEntry) {
        val request = entry.request
        val opId = opIdOf(request)
        if (timedOut) {
            publishAbortOutcome(request, opId, failed = 0, skipped = 1)
            hub.publishResult(messages.notStartedAfterFatal(), opId)
            cleanupOpFiles(opId)
            hub.admissions.release(opId)
            hub.stateBoard.setRejected(opId, kindOf(request, hub.journal), messages.notStartedAfterFatal())
            return
        }
        val invalid = validate(request)
        if (invalid != null) {
            logError("ops", "rejected invalid request ($opId)", null)
            hub.publishResult(invalid, opId, isError = true)
            publishAbortOutcome(request, opId, failed = 1, skipped = 0)
            cleanupOpFiles(opId)
            hub.admissions.release(opId)
            hub.stateBoard.setRejected(opId, kindOf(request, hub.journal), invalid)
            return
        }
        if (fatalStop) {
            publishAbortOutcome(request, opId, failed = 0, skipped = 1)
            hub.publishResult(messages.notStartedAfterFatal(), opId)
            cleanupOpFiles(opId)
            hub.admissions.release(opId)
            hub.stateBoard.setRejected(opId, kindOf(request, hub.journal), messages.notStartedAfterFatal())
        } else if (!entry.fromRecovery && hub.isQueueCancelledSince(entry.queueGeneration)) {
            publishAbortOutcome(request, opId, failed = 0, skipped = 1)
            hub.publishResult(messages.cancelledResumable(), opId)
            cleanupOpFiles(opId)
            hub.admissions.release(opId)
            hub.stateBoard.setRejected(opId, kindOf(request, hub.journal), messages.cancelledResumable())
        } else {
            // The whole operation (markOpActive ... markOpFinished, admission
            // release, journal writes) runs under the hub lock so a concurrent
            // recovery pass can never reconcile replace backups or prune temps
            // against a half-finished step. requestRecoveryCheck() in runOp's
            // finally block only *launches* a pass, which then waits for the lock.
            hub.withOpLock { runOp(request) }
        }
    }

    /**
     * Single ownership point for archive terminal publishing: the archive
     * runner only reports what happened; result, outcome and OpStateBoard
     * updates for every operation type are issued here.
     */
    private fun publishArchiveResult(opId: String, kind: OpKind, result: ArchiveRunResult) {
        runCatching { hub.publishOutcome(result.outcome) }
        hub.publishResult(result.message, opId, isError = result.outcome.failed > 0)
        val phase = phaseFor(hub.journal, opId) ?: when {
            result.outcome.failed > 0 -> OpPhase.FAILED
            result.outcome.ok == 0 && result.outcome.skipped > 0 -> OpPhase.CANCELLED
            else -> OpPhase.FINISHED
        }
        hub.stateBoard.setTerminal(opId, phase, kind, result.outcome, result.message)
        // No opId: the board deduplicates by opId, which used to drop this notice.
        result.followUpMessage?.let { hub.publishResult(it, null, isError = (result.outcome.failed > 0)) }
    }

    private fun cleanupOpFiles(opId: String) {
        runCatching { PendingRequestStore.clearActive(filesRoot, opId) }
        runCatching { PendingRequestStore.removePending(filesRoot, opId) }
        hub.clearResumeDispatched(opId)
    }

    private fun publishAbortOutcome(request: OpRequest, opId: String, failed: Int, skipped: Int, ok: Int = 0) {
        runCatching {
            hub.publishOutcome(OpOutcome(opId, kindOf(request, hub.journal), ok, failed, skipped))
        }
    }

    private fun validate(request: OpRequest): String? {
        val opId = opIdOf(request)
        if (opId.isBlank() || !SAFE_OP_ID.matches(opId)) return messages.invalidRequest()
        when (request) {
            is OpRequest.Copy -> if (request.sources.isEmpty() || !request.targetDir.isAbsolute) return messages.invalidRequest()
            is OpRequest.Move -> if (request.sources.isEmpty() || !request.targetDir.isAbsolute) return messages.invalidRequest()
            is OpRequest.Delete -> if (request.sources.isEmpty()) return messages.invalidRequest()
            is OpRequest.Resume -> return null
            is OpRequest.Compress -> {
                if (request.sources.isEmpty() || !request.targetDir.isAbsolute || request.targetName.isBlank()) {
                    return messages.invalidRequest()
                }
            }
            is OpRequest.Extract -> {
                if (!request.archive.isAbsolute || !request.targetDir.isAbsolute) return messages.invalidRequest()
            }
        }
        return null
    }

    private suspend fun runOp(request: OpRequest) {
        val opId = opIdOf(request)
        val journal = hub.journal
        val engine = FileOpEngine(
            journal = journal,
            sameVolume = sameVolume,
            resolveConflict = ::askConflict,
            onProgress = ::onEngineProgress,
            isCancelled = { hub.isStopRequested(opId) || hub.queueCancelRequested || timedOut },
            replaceBackups = hub.replaceBackups,
            cancelledState = { if (timedOut) OpState.INTERRUPTED else OpState.CANCELLED }
        )
        engine.moveStep = moveStep
        try {
            runCatching { PendingRequestStore.markActive(filesRoot, opId) }
                .onFailure { logError("ops", "active marker write failed for $opId; journal remains the durable record", it) }
            hub.clearStopRequest(opId)
            hub.markOpActive(opId)
            activeOpId = opId
            currentLabel = messages.kindLabel(request)
            hub.stateBoard.setActive(opId, currentLabel)
            hooks.onOpStarted(opId)
            val policy = conflictPolicy()
            when (request) {
                is OpRequest.Compress -> {
                    publishArchiveResult(opId, OpKind.COMPRESS, archive.runCompress(request))
                    return
                }
                is OpRequest.Extract -> {
                    publishArchiveResult(opId, OpKind.EXTRACT, archive.runExtract(request, policy))
                    return
                }
                else -> {}
            }
            val stats: FileOpStats = when (request) {
                is OpRequest.Copy -> engine.copy(request.sources, request.targetDir, policy, opId)
                is OpRequest.Move -> engine.move(request.sources, request.targetDir, policy, opId)
                is OpRequest.Delete -> engine.delete(request.sources, opId)
                is OpRequest.Resume -> engine.resume(request.opId, policy)
                else -> throw IllegalStateException("unreachable")
            }
            val message = messages.summary(currentLabel, stats)
            val outcome = OpOutcome(opId, kindOf(request, journal), stats.ok, stats.failed, stats.skipped)
            hub.publishOutcome(outcome)
            hub.publishResult(message, opId, isError = stats.failed > 0)
            hub.stateBoard.setTerminal(
                opId, phaseFor(journal, opId) ?: OpPhase.FAILED,
                kindOf(request, journal), outcome, message
            )
        } catch (e: OperationCancelledException) {
            if (timedOut) {
                // Preserve the counts already journaled for this operation
                // instead of reporting 0/0/0 in the recovery UI.
                val items = runCatching { journal.items(opId) }.getOrDefault(emptyList())
                val done = items.count { it.state == org.openfilemanager.core.ItemState.DONE }
                val failed = items.count { it.state == org.openfilemanager.core.ItemState.FAILED }
                val skipped = items.count { it.state == org.openfilemanager.core.ItemState.SKIPPED }
                runCatching {
                    journal.finishOp(opId, OpState.INTERRUPTED, done, failed, skipped, OpMessage.Timeout.encode())
                }
                val message = messages.timeout()
                publishAbortOutcome(request, opId, failed = failed, skipped = skipped, ok = done)
                hub.publishResult(message, opId, isError = true)
                hub.stateBoard.setTerminal(opId, OpPhase.INTERRUPTED, kindOf(request, journal), null, message)
            } else {
                val message = messages.cancelledResumable()
                publishAbortOutcome(request, opId, failed = 0, skipped = 1)
                hub.publishResult(message, opId)
                hub.stateBoard.setTerminal(opId, OpPhase.CANCELLED, kindOf(request, journal), null, message)
            }
        } catch (e: TargetInsideSourceException) {
            runCatching { journal.finishOp(opId, OpState.FAILED, 0, 0, 0, e.message ?: "") }
            val message = messages.targetInsideSource(e.message)
            publishAbortOutcome(request, opId, failed = 1, skipped = 0)
            hub.publishResult(message, opId, isError = true)
            hub.stateBoard.setTerminal(opId, OpPhase.FAILED, kindOf(request, journal), null, message)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = messages.stopped(e.message ?: e.javaClass.simpleName)
            logError("ops", message, e)
            publishAbortOutcome(request, opId, failed = 1, skipped = 0)
            hub.publishResult(message, opId, isError = true)
            hub.stateBoard.setTerminal(opId, OpPhase.FAILED, kindOf(request, journal), null, message)
        } catch (t: Throwable) {
            fatalStop = true
            val label = t.javaClass.simpleName
            val items = runCatching { journal.items(opId) }.getOrDefault(emptyList())
            val done = items.count { it.state == org.openfilemanager.core.ItemState.DONE }
            val failed = items.count { it.state == org.openfilemanager.core.ItemState.FAILED }
            val skipped = items.count { it.state == org.openfilemanager.core.ItemState.SKIPPED }
            runCatching {
                journal.finishOp(opId, OpState.INTERRUPTED, done, failed, skipped, messages.fatalJournal(label))
            }
            val message = messages.fatalStopped(label)
            logError("ops", message, t)
            publishAbortOutcome(request, opId, failed = failed.coerceAtLeast(1), skipped = skipped, ok = done)
            hub.publishResult(message, opId, isError = true)
            hub.stateBoard.setTerminal(opId, OpPhase.INTERRUPTED, kindOf(request, journal), null, message)
        } finally {
            cleanupOpFiles(opId)
            hooks.onOpFinished(opId)
            hub.publishProgress(null)
            hub.publishConflict(null)
            hub.markOpFinished(opId)
            hub.admissions.release(opId)
            hub.pruneJournal()
            activeOpId = null
            currentLabel = ""
            hub.requestRecoveryCheck()
        }
    }

    suspend fun askConflict(request: ConflictRequest): ConflictDecision {
        val deferred = CompletableDeferred<ConflictDecision>()
        hub.publishConflict(PendingConflict(request, deferred))
        try {
            return awaitConflictDecision(
                deferred,
                timeoutMs = config.conflictTimeoutMs,
                refreshMs = config.conflictRefreshMs,
                now = nowMs
            )
        } finally {
            hub.publishConflict(null)
        }
    }

    fun onEngineProgress(p: FileOpProgress) {
        val info = OpProgressInfo(
            opId = activeOpId ?: "",
            label = currentLabel,
            itemIndex = p.itemIndex,
            itemCount = p.itemCount,
            bytesDone = p.bytesDone,
            bytesTotal = p.bytesTotal,
            currentFile = p.current
        )
        hub.publishProgress(info)
        activeOpId?.let { hub.stateBoard.setProgress(it, info) }
    }

    private fun rejectEntry(request: OpRequest, message: String) {
        val opId = opIdOf(request)
        runCatching {
            hub.publishOutcome(OpOutcome(opId, kindOf(request, hub.journal), 0, 0, 0))
        }
        hub.publishResult(message, opId, isError = true)
        cleanupOpFiles(opId)
        hub.admissions.release(opId)
        hub.stateBoard.setRejected(opId, kindOf(request, hub.journal), message)
    }

    private fun phaseFor(journal: OpJournal, opId: String): OpPhase? {
        val state = runCatching { journal.op(opId)?.state }.getOrNull()
        return when (state) {
            OpState.FINISHED -> OpPhase.FINISHED
            OpState.FAILED -> OpPhase.FAILED
            OpState.CANCELLED -> OpPhase.CANCELLED
            OpState.INTERRUPTED -> OpPhase.INTERRUPTED
            // No journal record: the caller decides from the operation result.
            else -> null
        }
    }

    companion object {
        private const val IDLE_POLL_MS = 50L
        private val SAFE_OP_ID = Regex("^[A-Za-z0-9-]{1,64}$")
    }
}
