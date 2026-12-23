package org.openfilemanager.ops
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.openfilemanager.core.ConflictDecision
import org.openfilemanager.core.ConflictPolicy
import org.openfilemanager.core.ConflictRequest
import org.openfilemanager.core.FileOpJournal
import org.openfilemanager.core.OpKind
import org.openfilemanager.core.OpRecovery
import org.openfilemanager.core.OpRecord
import org.openfilemanager.core.OpState
import org.openfilemanager.core.ReplaceBackupRecovery
import org.openfilemanager.core.ReplaceBackupStore
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.ops.history.OperationHistoryStore

data class OpProgressInfo(
    val opId: String,
    val label: String,
    val itemIndex: Int,
    val itemCount: Int,
    val bytesDone: Long,
    val bytesTotal: Long,
    val currentFile: String
)

class PendingConflict(val request: ConflictRequest, val deferred: CompletableDeferred<ConflictDecision>)

data class OpOutcome(
    val opId: String?,
    val kind: OpKind?,
    val ok: Int,
    val failed: Int,
    val skipped: Int
)

class OpsCenter(
    private val opsDir: File,
    private val messages: OpsTextProvider,
    val operationHistory: OperationHistoryStore,
    val config: OpQueueConfig = OpQueueConfig(),
    private val ioDispatcher: CoroutineDispatcher = AppDispatchers.io,
    private val log: (tag: String, message: String, error: Throwable?) -> Unit = { _, _, _ -> }
) : OrchestratorHub {

    override val journal: FileOpJournal by lazy {
        FileOpJournal(opsDir.toPath()) { message -> log("journal", message, null) }
    }

    override val replaceBackups: ReplaceBackupStore by lazy {
        ReplaceBackupStore(opsDir.resolve("replace-backups").toPath())
    }

    override val admissions: OpAdmissions by lazy {
        OpAdmissions(config.queueCapacity, journal)
    }

    override val stateBoard: OpStateBoard by lazy { OpStateBoard() }

    fun opState(opId: String): OpExecutionState? = stateBoard.state(opId)

    private val _progress = MutableStateFlow<OpProgressInfo?>(null)
    val progress: StateFlow<OpProgressInfo?> = _progress.asStateFlow()

    val outcomes: SharedFlow<OpOutcome> get() = resultBoard.outcomes

    private val resultBoard: ResultDeliveryBoard by lazy { ResultDeliveryBoard(
        journal = journal,
        acks = ResultAckStore(opsDir.resolve(RESULTS_ACK_FILE)),
        inbox = OpResultInbox(recoveryScope),
        messageOf = { record ->
            val raw = record.message.takeIf { it.isNotBlank() }
                ?: "${record.kind.name.lowercase()} finished: ok=${record.ok} failed=${record.failed} skipped=${record.skipped}"
            messages.resolveRecordMessage(raw)
        },
        isErrorOf = { it.state == OpState.FAILED || it.failed > 0 },
        legacySeenMarker = File(opsDir, LEGACY_RESULTS_SEEN_FILE),
        legacyTerminalBefore = { cutoff ->
            runCatching { journal.ops() }.getOrDefault(emptyList())
                .filter { it.isResult() && it.finishedAt in 1..cutoff }
                .map { it.id }
        },
        onIssue = { message, error -> log("results", message, error) },
        onSurfaced = { op, message ->
            val phase = when (op.state) {
                OpState.FINISHED -> OpPhase.FINISHED
                OpState.FAILED -> OpPhase.FAILED
                OpState.CANCELLED -> OpPhase.CANCELLED
                OpState.INTERRUPTED -> OpPhase.INTERRUPTED
                OpState.RUNNING -> OpPhase.ACTIVE
            }
            stateBoard.setTerminal(
                op.id, phase, op.kind,
                OpOutcome(op.id, op.kind, op.ok, op.failed, op.skipped), message
            )
        }
    ) }

    val pendingResults: StateFlow<List<PendingResult>> get() = resultBoard.entries

    fun nextUnacknowledged(): PendingResult? = resultBoard.next()

    suspend fun acknowledgeResult(seq: Long) {
        val entry = resultBoard.peek(seq) ?: return
        val opId = entry.opId
        val persisted = withContext(ioDispatcher) { resultBoard.acknowledge(seq) }
        if (persisted) {
            opId?.let { stateBoard.onResultAcknowledged(it) }
        } else {
            log("results", "acknowledgement not persisted; result stays pending: $opId", null)
        }
    }

    /**
     * Marks an operation whose result feedback was already delivered to the
     * user synchronously (for example a bulk rename that shows its snackbar
     * immediately) as acknowledged, so the restart result scan does not
     * replay it. Performs blocking file I/O; call from the IO dispatcher.
     */
    fun acknowledgeDeliveredResult(opId: String) {
        if (resultBoard.acknowledgeOpId(opId)) {
            stateBoard.onResultAcknowledged(opId)
        } else {
            log("results", "acknowledgement not persisted; result stays pending: $opId", null)
        }
    }

    private val _conflict = MutableStateFlow<PendingConflict?>(null)
    val conflict: StateFlow<PendingConflict?> = _conflict.asStateFlow()

    override fun publishProgress(info: OpProgressInfo?) {
        _progress.value = info
    }

    override fun publishConflict(pending: PendingConflict?) {
        _conflict.value = pending
    }

    override fun publishResult(message: String, opId: String?, isError: Boolean) {
        resultBoard.publish(message, opId, isError)
    }

    override fun publishOutcome(outcome: OpOutcome) {
        resultBoard.publishOutcome(outcome)
        runCatching {
            operationHistory.record(outcome.kind?.name, outcome.ok, outcome.failed, outcome.skipped)
        }
    }

    override fun pruneJournal() {
        runCatching { resultBoard.prune() }
            .onFailure { log("results", "journal prune failed", it) }
    }

    private val queueCancelState = QueueCancelState()

    override val queueCancelRequested: Boolean get() = queueCancelState.cancelRequested

    private val stopRequestedOps: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override fun requestCancelQueue() {
        queueCancelState.requestCancel()
    }

    override fun requestStopOp(opId: String?) {
        if (opId != null) stopRequestedOps += opId
    }

    override fun isStopRequested(opId: String): Boolean = opId in stopRequestedOps

    override fun clearStopRequest(opId: String) {
        stopRequestedOps -= opId
    }

    fun beginQueueGeneration(): Long = queueCancelState.beginGeneration()

    override fun isQueueCancelledSince(generation: Long): Boolean = queueCancelState.cancelledSince(generation)

    fun resetCancel() {
        queueCancelState.reset()
        stopRequestedOps.clear()
    }

    private val activeOpIds: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * The single operation/recovery lock. Held by the orchestrator for the
     * full duration of every executed operation and by [refreshRecoverable]
     * for the whole pass, so recovery can never reconcile (and thereby
     * "repair") files that a live operation is between two steps on.
     * Recovery passes must never be awaited from inside an operation.
     */
    private val opLock = Mutex()

    override suspend fun <T> withOpLock(block: suspend () -> T): T = opLock.withLock { block() }

    private val resumeDispatchedOps: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun markResumeDispatched(opId: String) {
        resumeDispatchedOps += opId
    }

    fun isResumeDispatched(opId: String): Boolean = opId in resumeDispatchedOps

    override fun clearResumeDispatched(opId: String) {
        resumeDispatchedOps -= opId
    }

    override fun markOpActive(opId: String) {
        activeOpIds += opId
    }

    override fun markOpFinished(opId: String) {
        activeOpIds -= opId
        resumeDispatchedOps -= opId
    }

    fun activeOps(): Set<String> = activeOpIds.toSet()

    fun hasActiveServiceWork(): Boolean = activeOpIds.isNotEmpty() || progress.value != null

    fun reserveAdmission(opId: String, resume: Boolean = false): AdmissionDecision =
        admissions.reserve(opId, resume)

    fun releaseAdmission(opId: String) = admissions.release(opId)

    /**
     * Releases only admissions orphaned by a dead service instance (see
     * [OpAdmissions.markAllOrphaned]). Called from the service's onCreate:
     * fresh reservations made by enqueue() that triggered this very creation
     * must survive, so a blind releaseAll() is wrong there.
     */
    fun releaseOrphanedAdmissions() = admissions.releaseOrphaned()

    /**
     * Tags only the admissions in [opIds] (the ops this service instance
     * consumed) as orphaned. Called from the service's onDestroy: a
     * replacement service may reserve concurrently, so a blanket tag or
     * ticket ceiling would reclaim fresh reservations.
     */
    fun markAdmissionsOrphaned(opIds: Collection<String>) = admissions.markOrphaned(opIds)

    override fun cancelPendingConflictDecision() {
        conflict.value?.deferred?.complete(ConflictDecision(ConflictPolicy.SKIP, false))
    }

    private val recoveryScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val _recoverable = MutableStateFlow<List<OpRecord>>(emptyList())
    val recoverable: StateFlow<List<OpRecord>> = _recoverable.asStateFlow()

    private val _recoveryStatus = MutableStateFlow<RecoveryOutcome?>(null)
    val recoveryStatus: StateFlow<RecoveryOutcome?> = _recoveryStatus.asStateFlow()

    override fun onRecoveryOutcome(outcome: RecoveryOutcome) {
        _recoveryStatus.value = outcome
        when (outcome) {
            is RecoveryOutcome.Failed -> {
                log("recovery", "recovery scan failed; pending data preserved", outcome.cause)
                publishResult(
                    messages.recoveryFailed(outcome.cause.message ?: outcome.cause.javaClass.simpleName),
                    opId = null,
                    isError = true
                )
            }
            is RecoveryOutcome.Partial ->
                log("recovery", "partial recovery: ${outcome.recovered} recovered, ${outcome.suspects} unreadable", null)
            else -> {}
        }
    }

    /**
     * Refreshes the recoverable-op view. The whole pass runs under the
     * operation/recovery lock so it can never overlap an executing
     * operation: replace-backup reconcile, temp cleanup and the
     * recoverable listing always observe a quiescent file state.
     */
    suspend fun refreshRecoverable() = opLock.withLock {
        withContext(ioDispatcher) { resultBoard.scanOnce() }
        if (hasActiveServiceWork()) {
            _recoverable.value = emptyList()
            return
        }
        val ops = withContext(ioDispatcher) { runCatching { journal.ops() } }
        val opsList = ops.getOrElse {
            _recoveryStatus.value = RecoveryOutcome.Failed(it)
            log("recovery", "journal listing failed; keeping the previous recoverable view", it)
            return
        }
        if (hasActiveServiceWork()) {
            _recoverable.value = emptyList()
            return
        }
        val active = activeOps()
        val busy = hasActiveServiceWork()
        runCatching {
            val outcome = withContext(ioDispatcher) {
                ReplaceBackupRecovery.reconcile(replaceBackups, journal, active)
            }
            if (outcome.restored.isNotEmpty()) {
                publishResult(messages.replaceBackupRestored(), opId = null)
            }
            if (outcome.kept.isNotEmpty()) {
                publishResult(messages.replaceBackupKept(), opId = null)
            }
            outcome.errors.forEach { log("recovery", "replace-backup: $it", null) }
        }.onFailure {
            log("recovery", "replace-backup reconcile failed; continuing with the journal listing", it)
        }
        runCatching {
            withContext(ioDispatcher) {
                OpRecovery.cleanupReplacedBackups(
                    journal, replaceBackups, ".fm-replaced-", active, serviceBusy = busy
                )
                OpRecovery.cleanupReplacedBackups(
                    journal, replaceBackups, ".fm-replace-backup-", active, serviceBusy = busy
                )
                OpRecovery.cleanupJournalTmpFiles(
                    opsDir.toPath(), minAgeMs = 60_000L
                )
            }
        }.onFailure {
            log("recovery", "recovery cleanup failed; it must not corrupt the journal", it)
        }
        runCatching { OpRecovery.abandonUnresumable(journal, opsList, active, serviceBusy = busy) }
            .onFailure { log("recovery", "abandon-unresumable failed", it) }
        val fresh = withContext(ioDispatcher) { runCatching { journal.ops() } }
        val freshList = fresh.getOrElse {
            _recoveryStatus.value = RecoveryOutcome.Failed(it)
            log("recovery", "journal listing failed; keeping the previous recoverable view", it)
            return
        }
        _recoverable.value = OpRecovery.recoverableOps(freshList, activeOps(), serviceBusy = hasActiveServiceWork())
            .filterNot { isResumeDispatched(it.id) }
    }

    override fun requestRecoveryCheck() {
        recoveryScope.launch { runCatching { refreshRecoverable() } }
    }

    fun dismissRecoverable(opId: String) {
        _recoverable.value = _recoverable.value.filterNot { it.id == opId }
    }

    private companion object {
        const val RESULTS_ACK_FILE = "results-acked"
        const val LEGACY_RESULTS_SEEN_FILE = "results-seen"
    }
}
