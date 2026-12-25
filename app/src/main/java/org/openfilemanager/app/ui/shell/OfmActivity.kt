package org.openfilemanager.app.ui.shell

import org.openfilemanager.app.platform.IncomingFiles
import org.openfilemanager.app.platform.openUriWithSystem
import org.openfilemanager.app.appContainer
import org.openfilemanager.app.ui.feature.browser.BrowserViewModel
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.openfilemanager.app.R
import org.openfilemanager.app.settings.LanguageManager
import org.openfilemanager.app.settings.AppSettings
import org.openfilemanager.app.settings.applyLanguage
import org.openfilemanager.core.FileKind
import org.openfilemanager.core.FileKinds
import org.openfilemanager.ui.common.LocalActivityOwner
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.ThemeManager
import org.openfilemanager.ui.theme.isOfmDark

class OfmActivity : ComponentActivity() {
    private val nav: NavViewModel by viewModels { navViewModelFactory(appContainer) }
    private val browser: BrowserViewModel by viewModels { browserViewModelFactory(appContainer) }

    // A denied result is ignored on purpose: file operations keep running and
    // still report progress in the in-app strip.
    private val notificationPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { }

    private var notificationPromptAttempted = false

    /**
     * Android 13+ needs a runtime grant before file-operation progress is
     * visible. File operations call this before their first enqueue; a denial
     * is ignored and the operation keeps running. Registered only while this
     * activity is started, so the prompt never comes from a stopped window.
     */
    private val notificationPrompt: () -> Unit = {
        val needsPrompt = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            !notificationPromptAttempted &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (needsPrompt) {
            notificationPromptAttempted = true
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    runCatching { notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
                }
            }
        }
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        // The language tag must be known before the first view inflation, so
        // this read cannot be deferred. It is exactly one SharedPreferences
        // read (cached afterwards by LanguageManager), performed under a
        // narrowly scoped StrictMode disk-read exemption that is restored
        // immediately; nothing else runs inside it.
        val oldPolicy = android.os.StrictMode.allowThreadDiskReads()
        try {
            super.attachBaseContext(newBase.applyLanguage())
        } finally {
            android.os.StrictMode.setThreadPolicy(oldPolicy)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The theme mode must be resolved before setContent so the first
        // frame (and the system bar style below) is correct; like the language
        // tag this is a one-shot SharedPreferences read, exempted from the
        // disk-read policy in the narrowest possible scope and restored
        // right away.
        val oldPolicy = android.os.StrictMode.allowThreadDiskReads()
        try {
            org.openfilemanager.ui.theme.ThemeManager.load(this)
        } finally {
            android.os.StrictMode.setThreadPolicy(oldPolicy)
        }
        applyBarStyle()
        setContent {
            val layoutDir = when (LanguageManager.current(this)) {
                LanguageManager.ENGLISH -> androidx.compose.ui.unit.LayoutDirection.Ltr
                else -> {
                    val locale = resources.configuration.locales[0]
                    if (locale.language in setOf("ar", "fa", "he", "ur")) androidx.compose.ui.unit.LayoutDirection.Rtl
                    else androidx.compose.ui.unit.LayoutDirection.Ltr
                }
            }
            CompositionLocalProvider(
                LocalActivityOwner provides this,
                androidx.compose.ui.platform.LocalLayoutDirection provides layoutDir
            ) {
                val dark = org.openfilemanager.ui.theme.isOfmDark()
                androidx.compose.runtime.LaunchedEffect(dark) { applyBarStyle(dark) }
                OfmTheme {
                    PermissionGate { OfmApp() }
                    // Large-import confirmation; state lives in NavViewModel
                    // so it survives rotation and process death.
                    incomingImportConfirmDialog()
                }
            }
        }
        appContainer.requestNotificationPermission = notificationPrompt
        val pickIntent = intent?.action == Intent.ACTION_GET_CONTENT || intent?.action == Intent.ACTION_OPEN_DOCUMENT
        if (savedInstanceState == null || (pickIntent && nav.pickMultiple == null)) handle(intent)
    }

    private fun applyBarStyle(dark: Boolean = when (org.openfilemanager.ui.theme.ThemeManager.mode) {
        org.openfilemanager.ui.theme.ThemeManager.DARK -> true
        org.openfilemanager.ui.theme.ThemeManager.LIGHT -> false
        else -> (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
    }) {
        val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }

    override fun onStop() {
        super.onStop()
        // A recreated activity may already own the slot; clear only our own.
        if (appContainer.requestNotificationPermission === notificationPrompt) {
            appContainer.requestNotificationPermission = null
        }
        // Flush pending settings writes on the app-scoped background scope.
        // A raw thread per stop (the old approach) risked thread churn and a
        // runBlocking stall; the process may still die before the flush
        // finishes, but that risk is identical for a daemon thread.
        runCatching { AppSettings.get(this).flushAsync() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    fun finishPick(paths: List<String>) {
        val uris = paths.mapNotNull { p ->
            runCatching { androidx.core.content.FileProvider.getUriForFile(this, "$packageName.fileprovider", java.io.File(p)) }.getOrNull()
        }
        if (uris.isEmpty()) { browser.notify(getString(R.string.ui_err_open_failed)); return }
        val res = Intent().setData(uris[0]).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        res.clipData = android.content.ClipData.newUri(contentResolver, "files", uris[0]).also { c ->
            uris.drop(1).forEach { c.addItem(android.content.ClipData.Item(it)) }
        }
        setResult(RESULT_OK, res)
        finish()
    }

    fun cancelPick() { setResult(RESULT_CANCELED); finish() }

    private fun handle(incoming: Intent?) {
        if (incoming?.action == Intent.ACTION_GET_CONTENT || incoming?.action == Intent.ACTION_OPEN_DOCUMENT) {
            nav.pickMultiple = incoming.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
            nav.route = Route.Files
            return
        }
        val uris = incoming?.let(IncomingFiles::uris).orEmpty()
        if (uris.isEmpty()) return
        lifecycleScope.launch {
            // Persistable SAF grants survive process death; temporary share
            // grants are deliberately left temporary.
            val intentFlags = incoming?.flags ?: 0
            uris.forEach { IncomingFiles.retainPersistableGrant(this@OfmActivity, it, intentFlags) }

            // Batches made only of images or only of audio also stay
            // URI-backed: the viewer pages them and the player queues them.
            if (uris.size > 1) {
                val kinds = uris.map { uri ->
                    runCatching { IncomingFiles.describe(this@OfmActivity, uri) }.getOrNull()
                        ?.let { FileKinds.of(it.displayName, it.mimeType) }
                }
                if (kinds.all { it == FileKind.IMAGE }) {
                    nav.openIncomingImages(uris.map { it.toString() })
                    return@launch
                }
                if (kinds.all { it == FileKind.AUDIO }) {
                    nav.openIncomingAudio(this@OfmActivity, uris.map { it.toString() })
                    return@launch
                }
            }

            // Single files that our own viewer/player can consume directly
            // stay URI-backed: no staging copy and no cache-size prompt.
            val single = uris.singleOrNull()?.let { uri ->
                runCatching { IncomingFiles.describe(this@OfmActivity, uri) }.getOrNull()?.let { uri to it }
            }
            if (single != null) {
                val (uri, received) = single
                if (IncomingFiles.canOpenDirectly(received.displayName, received.mimeType)) {
                    nav.openIncomingUri(this@OfmActivity, uri.toString(), received.displayName, received.mimeType)
                    return@launch
                }
                // Kinds our internal workflow cannot consume yet still go to
                // an external app directly when possible.
                if (!IncomingFiles.requiresStaging(received.displayName, received.mimeType) &&
                    openUriWithSystem(this@OfmActivity, uri, received.mimeType)
                ) return@launch
            }

            // Ask before another app can fill a large chunk of the 2 GB cache budget.
            // declaredTotalBytes dispatches itself onto the untrusted-I/O lane.
            val declared = runCatching { IncomingFiles.declaredTotalBytes(this@OfmActivity, uris) }
                .getOrDefault(0L)
            if (IncomingFiles.needsConfirmation(declared)) {
                // Confirmation state lives in NavViewModel (survives rotation);
                // the Compose dialog in setContent renders it.
                nav.requestIncomingConfirmation(
                    uris.map { it.toString() },
                    IncomingFiles.toMegabytes(declared)
                )
            } else {
                stageIncoming(uris)
            }
        }
    }

    private fun stageIncoming(uris: List<android.net.Uri>, confirmed: Boolean = false) {
        lifecycleScope.launch {
            // IncomingFiles.stage dispatches itself onto the untrusted-I/O lane.
            // confirmed=true only from the user's explicit accept action; every
            // unconfirmed import stays under the CONFIRM_THRESHOLD_BYTES cap.
            val result = runCatching {
                IncomingFiles.stage(this@OfmActivity, uris, confirmed = confirmed)
            }
            result.onSuccess { if (it.isNotEmpty()) nav.openIncoming(this@OfmActivity, it, browser) }
                .onFailure { browser.notify(getString(R.string.ui_err_incoming)) }
        }
    }

    /** Parses the URIs staged in [NavViewModel.incomingImport] back to real URIs. */
    private fun pendingIncomingUris(): List<android.net.Uri> =
        nav.incomingImport?.uris.orEmpty()
            .mapNotNull { runCatching { android.net.Uri.parse(it) }.getOrNull() }

    /**
     * Composable property (not a function, so it stays out of the Compose
     * naming rule's way): the large-import confirmation dialog, rendered from
     * [onCreate]'s composition above.
     */
    private val incomingImportConfirmDialog: @androidx.compose.runtime.Composable () -> Unit
        get() = {
            nav.incomingImport?.let { pending ->
                org.openfilemanager.ui.components.OfmDialog(
                    title = stringResource(R.string.incoming_confirm_title),
                    onDismiss = { nav.clearIncomingConfirmation() },
                    text = {
                        org.openfilemanager.ui.components.DialogMessage(
                            stringResource(R.string.incoming_confirm_message, pending.megabytes)
                        )
                    },
                    confirm = org.openfilemanager.ui.components.DialogAction(stringResource(R.string.incoming_confirm_accept), {
                        // Parse the pending URIs BEFORE clearing the
                        // confirmation state: pendingIncomingUris reads
                        // nav.incomingImport, which the clear nulls out.
                        val uris = pendingIncomingUris()
                        nav.clearIncomingConfirmation()
                        if (uris.isNotEmpty()) stageIncoming(uris, confirmed = true)
                    }),
                    dismiss = org.openfilemanager.ui.components.cancelAction { nav.clearIncomingConfirmation() }
                )
            }
        }
}
