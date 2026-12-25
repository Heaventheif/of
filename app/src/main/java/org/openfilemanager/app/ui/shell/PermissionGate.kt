package org.openfilemanager.app.ui.shell

import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import android.content.Intent
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.app.R
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.ui.components.OfmButton
import org.openfilemanager.ui.components.OfmButtonVariant
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.OfmTextButton
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

@Composable
fun PermissionGate(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    // Environment.isExternalStorageManager() touches storage state; never read
    // it synchronously during composition. null = not yet determined.
    var granted by remember { mutableStateOf<Boolean?>(null) }
    var limitedChosen by remember { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        granted = withContext(AppDispatchers.io) { Environment.isExternalStorageManager() }
    }
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    granted = withContext(AppDispatchers.io) { Environment.isExternalStorageManager() }
                }
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    when (granted) {
        // Not yet determined: paint the canvas so launch does not flash blank.
        null -> Spacer(Modifier.fillMaxSize().background(OfmTheme.colors.canvas))
        else -> if (granted == true || limitedChosen) {
            content()
        } else {
        val c = OfmTheme.colors
        Column(
            Modifier.fillMaxSize().background(c.canvas)
                .statusBarsPadding().navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(Spacing.xl),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier.padding(Spacing.xs).background(c.surfaceHighest, OfmTheme.shapes.sm)
                    .border(1.dp, c.borderInteractive, OfmTheme.shapes.sm).padding(Spacing.lg),
                contentAlignment = Alignment.Center
            ) {
                OfmIcon(Icons.Outlined.Storage, null, tint = c.accent, size = 44.dp)
            }
            Spacer(Modifier.height(Spacing.lg))
            OfmText(stringResource(R.string.ui_perm_title), style = OfmTheme.typography.screenTitle, textAlign = TextAlign.Center)
            Spacer(Modifier.height(Spacing.sm))
            OfmText(
                stringResource(R.string.ui_perm_body), style = OfmTheme.typography.body,
                color = c.textSecondary, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(Spacing.xl))
            OfmButton(
                stringResource(R.string.ui_perm_grant),
                onClick = {
                    try {
                        ctx.startActivity(
                            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, "package:${ctx.packageName}".toUri())
                        )
                    } catch (e: android.content.ActivityNotFoundException) {
                        runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                    }
                }
            )
            Spacer(Modifier.height(Spacing.md))
            OfmText(
                stringResource(R.string.ui_perm_limited_hint), style = OfmTheme.typography.supporting,
                color = c.textSecondary, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(Spacing.sm))
            OfmTextButton(stringResource(R.string.ui_perm_limited), onClick = { limitedChosen = true })
        }
        }
    }
}
