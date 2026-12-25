package org.openfilemanager.app.ops
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.core.ConflictPolicy
import org.openfilemanager.core.FileOpEngine
import org.openfilemanager.core.FileOpStats
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.app.R
import org.openfilemanager.app.archive.ArchiveCoordinator
import org.openfilemanager.app.platform.AppLog
import org.openfilemanager.app.platform.NotificationChannels
import org.openfilemanager.app.platform.StorageRepository
import org.openfilemanager.app.settings.AppSettings
import org.openfilemanager.app.appContainer
import org.openfilemanager.app.settings.applyLanguage
import org.openfilemanager.ops.OpRequest
import org.openfilemanager.ops.AdmissionDecision
import org.openfilemanager.ops.ArchiveOpRunner
import org.openfilemanager.ops.FileOpOrchestrator
import org.openfilemanager.ops.OpExecutionHooks
import org.openfilemanager.ops.OpMessages
import org.openfilemanager.ops.PendingRequestStore
import org.openfilemanager.ops.opIdOf
import org.openfilemanager.ops.toOpRequest
import org.openfilemanager.ops.toStoredOpRequest

class FileOperationService : Service() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(newBase.applyLanguage())
    }

    private val scope = CoroutineScope(SupervisorJob() + AppDispatchers.io)

    private val opsCenter by lazy { appContainer.opsCenter }

    private val intents: Channel<Intent> by lazy { Channel(opsCenter.config.queueCapacity) }

    private val pendingCount = AtomicInteger(0)

    private val pendingLock = Any()

    @Volatile
    private var lastStartId = 0

    @Volatile
    private var wakeLock: android.os.PowerManager.WakeLock? = null

    /** Op ids this service instance received; only these can become orphans. */
    private val consumedOpIds: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private lateinit var orchestrator: FileOpOrchestrator

    private val opMessages = object : OpMessages {
        override fun kindLabel(request: OpRequest): String = when (request) {
            is OpRequest.Copy -> getString(R.string.op_kind_copy)
            is OpRequest.Move -> getString(R.string.op_kind_move)
            is OpRequest.Delete -> getString(R.string.op_kind_delete)
            is OpRequest.Resume -> getString(R.string.op_kind_resume)
            is OpRequest.Compress -> getString(R.string.op_kind_compress)
            is OpRequest.Extract -> getString(R.string.op_kind_extract)
        }

        override fun summary(label: String, stats: FileOpStats): String {
            val verdict = when {
                stats.failed == 0 && stats.skipped == 0 -> getString(R.string.op_result_completed)
                stats.failed == 0 -> getString(R.string.op_result_partial)
                else -> getString(R.string.op_result_incomplete)
            }
            return getString(R.string.op_result_summary, label, verdict, stats.ok, stats.failed, stats.skipped)
        }

        override fun cancelledResumable(): String = getString(R.string.op_cancelled_resumable)

        override fun timeout(): String = getString(R.string.op_timeout)

        override fun notStartedAfterFatal(): String = getString(R.string.op_not_started_after_fatal)

        override fun invalidRequest(): String = getString(R.string.op_decode_failed)

        override fun stopped(cause: String): String = getString(R.string.op_stopped, cause)

        override fun fatalStopped(label: String): String = getString(R.string.op_fatal_stopped, label)

        override fun targetInsideSource(cause: String?): String =
            getString(R.string.op_target_inside_source, cause ?: getString(R.string.op_target_inside_source_default))

        override fun fatalJournal(label: String): String = getString(R.string.op_fatal_journal, label)

        override fun queueFull(limit: Int): String = getString(R.string.op_queue_full, limit)

        override fun duplicateRejected(): String = getString(R.string.op_duplicate_rejected)
    }

    private val hooks = object : OpExecutionHooks {
        override fun onOpStarted(opId: String) {
            wakeLock = runCatching {
                (getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)
                    ?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "ofm:op:${opId}")
                    ?.also { it.setReferenceCounted(false) }
            }.getOrNull()
            runCatching { wakeLock?.acquire(opsCenter.config.wakeLockTimeoutMs) }
        }

        override fun onOpFinished(opId: String) {
            runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
            wakeLock = null
        }

        override fun onEntryEnqueued(opId: String) {
            consumedOpIds += opId
            onEntryEnqueued()
        }

        override fun onEntryEnqueued() {
            synchronized(pendingLock) { pendingCount.incrementAndGet() }
        }

        override fun onEntrySettled() {
            completeOne()
        }

    }

    private val archiveRunner = object : ArchiveOpRunner {
        private val coordinator by lazy {
            ArchiveCoordinator(
                opsCenter = opsCenter,
                relaxedLimits = { appContainer.settings.archiveRelaxedLimits },
                unreadableSpaceMessage = { getString(R.string.archive_space_unreadable) },
                timedOut = { orchestrator.timedOut },
                setLabel = { orchestrator.setRunningLabel(it) },
                onProgress = { orchestrator.onEngineProgress(it) },
                resolveConflict = { orchestrator.askConflict(it) },
                text = { res -> getString(res) },
                textArg = { res, arg -> getString(res, arg) },
                pluralArg = { res, count, arg1, arg2 -> resources.getQuantityString(res, count, arg1, arg2) }
            )
        }

        override suspend fun runCompress(request: OpRequest.Compress) =
            coordinator.runCompress(request)

        override suspend fun runExtract(request: OpRequest.Extract, policy: ConflictPolicy) =
            coordinator.runExtract(request, policy)
    }

    override fun onCreate() {
        super.onCreate()
        opsCenter.resetCancel()
        // Reclaim only admissions leaked by a previous service instance.
        // Fresh reservations made by enqueue() that triggered THIS creation
        // must survive, or duplicate protection and the queue limit break
        // for the first batch.
        opsCenter.releaseOrphanedAdmissions()
        createChannel()
        orchestrator = FileOpOrchestrator(
            scope = scope,
            filesRoot = filesDir,
            hub = opsCenter,
            conflictPolicy = {
                val settings = AppSettings.get(applicationContext)
                settings.ensureLoaded()
                settings.conflictPolicy()
            },
            archive = archiveRunner,
            messages = opMessages,
            sameVolume = { a, b -> StorageRepository.sameVolume(a, b) },
            hooks = hooks,
            config = opsCenter.config,
            logError = { tag, message, error -> AppLog.e(tag, message, error) }
        )
        orchestrator.start()
        scope.launch {
            for (intent in intents) {
                decodeIntent(intent)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra(EXTRA_OP_ID)?.let { consumedOpIds += it }
        try {
            val notification = foregroundNotification()
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } catch (t: Throwable) {
            AppLog.e("ops", "system rejected startForeground - stopping the service quietly", t)
            rejectUnstartedIntent(intent, getString(R.string.op_fatal_stopped, t.javaClass.simpleName))
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent == null) {
            synchronized(pendingLock) { lastStartId = startId }
            // A restart with a null intent can race the orchestrator's
            // recovery pass: pendingCount is still 0 while recover() is about
            // to re-enqueue stranded requests, and an immediate stopSelf
            // would drop them. Defer the stop decision until recovery has
            // finished; completeOne() handles the count-driven stop.
            scope.launch {
                orchestrator.awaitRecovery()
                synchronized(pendingLock) {
                    if (pendingCount.get() == 0) stopSelf(lastStartId)
                }
            }
            return START_NOT_STICKY
        }
        synchronized(pendingLock) {
            lastStartId = startId
            pendingCount.incrementAndGet()
        }
        // Hold the durable request BEFORE buffering the intent: if this
        // instance dies with the intent still queued, the token has already
        // moved to pending-backup/ where recoverActive() finds it, instead of
        // being stranded in pending-ops/ until the stale purge.
        // REV-M7: the hold (mkdirs + Files.move) runs on the IO lane, not on
        // the service's main thread (StrictMode disk-write / ANR risk).
        val token = intent.getStringExtra(EXTRA_TOKEN)
        val heldOpId = intent.getStringExtra(EXTRA_OP_ID)
        if (!intents.trySend(intent).isSuccess) {
            rejectUnstartedIntent(
                intent,
                getString(R.string.op_queue_full, opsCenter.config.queueCapacity)
            )
            completeOne()
            return START_NOT_STICKY
        }
        if (token != null && heldOpId != null) {
            // The intent is already buffered and submitted; hold() only moves
            // the pending token to a crash-safe name. It is best-effort and
            // does file IO, so it runs off Main; decode retries via holdAndRead.
            scope.launch {
                withContext(AppDispatchers.io) {
                    runCatching { PendingRequestStore.hold(filesDir, token, heldOpId) }
                        .onFailure { AppLog.e("ops", "pending-request hold failed for $heldOpId; decode will retry", it) }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        orchestrator.handleDataSyncTimeout()
        // Do NOT stopSelf immediately: cancelling the scope here would hit
        // runOp with a CancellationException that rethrows before the timedOut
        // branch can persist OpState.INTERRUPTED. Let the running operation
        // observe the timeout and settle first (bounded), then stop.
        scope.launch {
            val settled = orchestrator.awaitIdle(TIMEOUT_SETTLE_MS)
            if (!settled) {
                // The operation did not settle within the bounded wait: persist
                // INTERRUPTED explicitly so the scope cancellation that follows
                // stopSelf cannot leave a RUNNING record in the journal.
                orchestrator.markUnsettledInterrupted(opsCenter.activeOps())
            }
            stopSelf(startId)
        }
    }

    override fun onDestroy() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        // The scope below cancels running ops (their finally blocks release
        // their own admissions) but queued entries never settle. Tag only the
        // ops this instance consumed: fresh reservations made for a
        // replacement service must survive.
        opsCenter.markAdmissionsOrphaned(consumedOpIds)
        // onCreate can bail before the orchestrator is built (e.g. a failed
        // recovery scan or a crashed dependency): shutting down an
        // uninitialized lateinit would crash the service a second time.
        if (::orchestrator.isInitialized) orchestrator.shutdown()
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun decodeIntent(intent: Intent) {
        val request = runCatching { decode(intent, filesDir) }.getOrNull()
        val opId = intent.getStringExtra(EXTRA_OP_ID)
        if (request == null) {
            AppLog.e("ops", "failed to decode a pending request - dropping it from the queue")
            opsCenter.publishResult(getString(R.string.op_decode_failed), opId, isError = true)
            if (opId != null) {
                runCatching { PendingRequestStore.clearActive(filesDir, opId) }
                runCatching { PendingRequestStore.removePending(filesDir, opId) }
                opsCenter.releaseAdmission(opId)
                opsCenter.clearResumeDispatched(opId)
                opsCenter.stateBoard.setRejected(opId, null, getString(R.string.op_decode_failed))
            }
            completeOne()
            return
        }
        val generation = intent.getLongExtra(EXTRA_QUEUE_GEN, -1L)
        if (!orchestrator.submit(request, generation)) {
            // Rejected (duplicate or queue full): rejectEntry never fires onEntrySettled,
            // so balance the count taken in onStartCommand or the service never stops.
            // The resume never reaches runOp, so free its dispatch marker too.
            // The admission reserved by enqueue() must also be freed here, or it
            // leaks and later requests are wrongly refused as duplicates (M17).
            opId?.let {
                opsCenter.clearResumeDispatched(it)
                opsCenter.releaseAdmission(it)
            }
            completeOne()
        }
    }

    private fun rejectUnstartedIntent(intent: Intent?, message: String) {
        intent?.getStringExtra(EXTRA_TOKEN)?.let { runCatching { PendingRequestStore.remove(filesDir, it) } }
        intent?.getStringExtra(EXTRA_OP_ID)?.let { opId ->
            runCatching { PendingRequestStore.clearActive(filesDir, opId) }
            runCatching { PendingRequestStore.removePending(filesDir, opId) }
            opsCenter.releaseAdmission(opId)
            // The request was rejected before running: its resume dispatch
            // marker must not linger as a phantom "dispatched" resume.
            opsCenter.clearResumeDispatched(opId)
            opsCenter.stateBoard.setRejected(opId, null, message)
        }
        runCatching {
            opsCenter.publishResult(message, intent?.getStringExtra(EXTRA_OP_ID), isError = true)
        }
    }

    private fun completeOne() {
        synchronized(pendingLock) {
            if (pendingCount.decrementAndGet() == 0) {
                stopSelf(lastStartId)
            }
        }
    }

    private fun createChannel() {
        NotificationChannels.ensure(
            this, CHANNEL_ID, getString(R.string.file_ops_channel), getString(R.string.file_ops_channel_desc),
            NotificationManager.IMPORTANCE_LOW,
            // Channel v2: the old id was created with IMPORTANCE_MIN and Android
            // ignores importance changes on an existing channel, so it must be
            // replaced under a new id.
            OLD_CHANNEL_ID
        )
    }

    /**
     * The only notification the app ever shows for file operations: the static,
     * minimal object `startForeground` requires. The app DOES ask for the
     * POST_NOTIFICATIONS grant at the first user-started operation (see
     * [enqueue]; a denial is ignored and operations still run), while the
     * notification itself stays minimal: no progress UI here — in-app
     * progress and cancel live in the browser strip.
     */
    private fun foregroundNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.file_ops_channel))
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .build()

    companion object {
        const val CHANNEL_ID = "file_ops_v2"
        const val NOTIFICATION_ID = 42
        private const val OLD_CHANNEL_ID = "file_ops"
        private const val EXTRA_KIND = "kind"
        /** Upper bound for how long onTimeout() waits for the running op to settle. */
        private const val TIMEOUT_SETTLE_MS = 2_500L

        internal const val EXTRA_OP_ID = "op_id"
        internal const val EXTRA_TOKEN = "token"
        private const val EXTRA_QUEUE_GEN = "queue_gen"
        private const val KIND_RESUME = "RESUME"


        internal fun decode(intent: Intent, filesDir: File): OpRequest? {
            intent.getStringExtra(EXTRA_TOKEN)?.let { token ->
                val opId = intent.getStringExtra(EXTRA_OP_ID) ?: FileOpEngine.newOpId()
                val stored = PendingRequestStore.holdAndRead(filesDir, token, opId) ?: return null
                return stored.toOpRequest(opId)
            }
            val kind = intent.getStringExtra(EXTRA_KIND) ?: return null
            return when (kind) {
                KIND_RESUME -> OpRequest.Resume(intent.getStringExtra(EXTRA_OP_ID) ?: return null)
                else -> null
            }
        }

        suspend fun enqueueOnIo(context: Context, request: OpRequest): Boolean =
            withContext(AppDispatchers.io) { enqueue(context, request) }

        fun enqueue(context: Context, request: OpRequest): Boolean {
            // Ask for the progress-notification grant before the first
            // user-started operation. Resumes are not user actions. A denial is
            // ignored: admission and the service start below still run.
            if (request !is OpRequest.Resume) {
                context.appContainer.requestNotificationPermission?.invoke()
            }
            val ops = context.appContainer.opsCenter
            val opId = opIdOf(request)
            when (val decision = ops.reserveAdmission(opId, resume = request is OpRequest.Resume)) {
                is AdmissionDecision.QueueFull -> {
                    ops.publishResult(
                        context.getString(R.string.op_queue_full, decision.limit), opId, isError = true
                    )
                    return false
                }
                is AdmissionDecision.Duplicate -> {
                    ops.publishResult(
                        context.getString(R.string.op_duplicate_rejected), opId, isError = true
                    )
                    return false
                }
                AdmissionDecision.Accepted -> {}
            }
            var token: String? = null
            return try {
                val intent = Intent(context, FileOperationService::class.java)
                if (request is OpRequest.Resume) {
                    intent.putExtra(EXTRA_KIND, KIND_RESUME)
                } else {
                    token = writeStoredRequest(context.filesDir, request)
                    intent.putExtra(EXTRA_TOKEN, token)
                }
                intent.putExtra(EXTRA_OP_ID, opId)
                val generation = ops.beginQueueGeneration()
                intent.putExtra(EXTRA_QUEUE_GEN, generation)
                context.startForegroundService(intent)
                true
            } catch (e: Exception) {
                AppLog.e("ops", "enqueue failed for $opId", e)
                token?.let { PendingRequestStore.remove(context.filesDir, it) }
                ops.releaseAdmission(opId)
                false
            }
        }

        private fun writeStoredRequest(filesDir: File, request: OpRequest): String {
            val stored = requireNotNull(request.toStoredOpRequest()) {
                "unreachable: only Resume encodes to null and it is handled above"
            }
            return PendingRequestStore.write(
                filesDir, stored.kind, stored.paths, stored.target,
                extra = stored.extra, selected = stored.selected
            )
        }
    }
}
