package org.openfilemanager.app

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.core.FileOpJournal
import org.openfilemanager.app.archive.ArchiveService
import org.openfilemanager.app.media.MediaLibrary
import org.openfilemanager.app.media.PlayerBus
import org.openfilemanager.app.media.PlayerBusImpl
import org.openfilemanager.imageedit.engine.EditorFonts
import org.openfilemanager.app.platform.AppLog
import org.openfilemanager.ops.OpsCenter
import org.openfilemanager.ops.OpsTextProvider
import org.openfilemanager.ops.history.OperationHistoryStore
import org.openfilemanager.app.platform.LastOpenedRegistry
import org.openfilemanager.app.platform.StorageRepository
import org.openfilemanager.app.settings.AppSettings
import org.openfilemanager.app.data.PinnedFolders
import org.openfilemanager.reader.ReaderStore

class AppContainer(appContext: Context) {

    private val appContext: Context = appContext.applicationContext

    private val containerScope = CoroutineScope(SupervisorJob() + AppDispatchers.io)

    init {
        // Preload the small UI preference files off the main thread so their
        // first reads during composition hit the in-memory snapshot instead of
        // disk (StrictMode). "editor_style" also holds the text-editor font
        // size owned by EditorStyle; "ofm_ui_flags" holds library UI flags.
        containerScope.launch {
            runCatching {
                org.openfilemanager.app.ui.feature.texteditor.EditorStyle.warmUp(appContext)
                appContext.getSharedPreferences("ofm_ui_flags", Context.MODE_PRIVATE)
                    .getBoolean("__warm_up__", false)
            }
        }
    }

    val processScope: CoroutineScope get() = containerScope

    /**
     * Set by the started OfmActivity. File operations call it once, before their
     * first non-resume enqueue, so the Android 13+ notification prompt appears
     * when a file operation starts rather than at launch. Null while no
     * activity is started.
     */
    @Volatile
    var requestNotificationPermission: (() -> Unit)? = null

    val settings: AppSettings by lazy { AppSettings.get(appContext) }

    val opsCenter: OpsCenter by lazy {
        OpsCenter(
            opsDir = java.io.File(appContext.filesDir, "ops"),
            messages = object : OpsTextProvider {
                override fun resolveRecordMessage(raw: String): String =
                    CoreMessageResolver.resolve(appContext, raw)

                override fun recoveryFailed(detail: String): String =
                    appContext.getString(R.string.recovery_failed, detail)

                override fun replaceBackupRestored(): String =
                    appContext.getString(R.string.replace_backup_restored)

                override fun replaceBackupKept(): String =
                    appContext.getString(R.string.replace_backup_kept)
            },
            operationHistory = OperationHistoryStore(
                root = appContext.filesDir,
                log = { message, error -> AppLog.e("op-history", message, error) }
            ),
            log = { tag, message, error -> AppLog.e(tag, message, error) }
        )
    }

    val archiveService: ArchiveService by lazy { ArchiveService(appContext) }

    val lastOpened: LastOpenedRegistry by lazy { LastOpenedRegistry(appContext, containerScope) }

    val pinned: org.openfilemanager.app.data.PinnedFolders by lazy { org.openfilemanager.app.data.PinnedFolders(appContext) }

    val readerStore: org.openfilemanager.reader.ReaderStore by lazy { org.openfilemanager.reader.ReaderStore(appContext) }

    val journal: FileOpJournal get() = opsCenter.journal

    val storage: StorageRepository by lazy { StorageRepository(appContext) }

    val mediaLibrary: MediaLibrary by lazy { MediaLibrary(appContext) }

    val playerBus: PlayerBus by lazy { PlayerBusImpl() }

    val editorFonts: EditorFonts by lazy { EditorFonts(appContext.assets) }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as? App)?.container
        ?: error("AppContainer is not installed for $applicationContext; " +
            "Android components and the shell run after App.onCreate, so install it there")
