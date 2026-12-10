package org.openfilemanager.app.ui.shell

import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.app.platform.IncomingFiles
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
import kotlinx.coroutines.withContext
import org.openfilemanager.app.R
import org.openfilemanager.app.settings.LanguageManager
import org.openfilemanager.app.settings.AppSettings
import org.openfilemanager.app.settings.applyLanguage
import org.openfilemanager.ui.common.LocalActivityOwner
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.ThemeManager
import org.openfilemanager.ui.theme.isOfmDark

class OfmActivity : ComponentActivity() {
    private val nav: NavViewModel by viewModels { navViewModelFactory(appContainer) }
    private val browser: BrowserViewModel by viewModels { browserViewModelFactory(appContainer) }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(newBase.applyLanguage())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        org.openfilemanager.ui.theme.ThemeManager.load(this)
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
            // Ask before another app can fill a large chunk of the 2 GB cache budget.
            val declared = withContext(AppDispatchers.io) {
                runCatching { IncomingFiles.declaredTotalBytes(this@OfmActivity, uris) }.getOrDefault(0L)
            }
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

    private fun stageIncoming(uris: List<android.net.Uri>) {
        lifecycleScope.launch {
            val result = withContext(AppDispatchers.io) {
                runCatching { IncomingFiles.stage(this@OfmActivity, uris) }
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
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { nav.clearIncomingConfirmation() },
                    title = {
                        androidx.compose.material3.Text(
                            stringResource(R.string.incoming_confirm_title)
                        )
                    },
                    text = {
                        androidx.compose.material3.Text(
                            stringResource(R.string.incoming_confirm_message, pending.megabytes)
                        )
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            nav.clearIncomingConfirmation()
                            stageIncoming(pendingIncomingUris())
                        }) {
                            androidx.compose.material3.Text(
                                stringResource(R.string.incoming_confirm_accept)
                            )
                        }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(
                            onClick = { nav.clearIncomingConfirmation() }
                        ) {
                            androidx.compose.material3.Text(
                                stringResource(R.string.ui_cancel)
                            )
                        }
                    }
                )
            }
        }
}
