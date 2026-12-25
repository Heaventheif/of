package org.openfilemanager.app.ui.feature.recent

import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import org.openfilemanager.app.platform.shareFiles
import org.openfilemanager.app.ui.components.FileDetailsDialog
import org.openfilemanager.ui.components.OfmCircularProgress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.app.R
import org.openfilemanager.app.ui.common.FileItem
import org.openfilemanager.app.ui.common.toFileItem
import org.openfilemanager.app.ui.components.EmptyState
import org.openfilemanager.app.ui.components.FileRow
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.common.LocalOpenDrawer
import org.openfilemanager.ui.common.LocalSnack
import org.openfilemanager.ui.components.ActionSheet
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.SheetAction
import org.openfilemanager.ui.components.SnackKind
import org.openfilemanager.ui.layout.OfmScaffold
import org.openfilemanager.ui.layout.OfmTopBar as UiOfmTopBar
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import java.io.File

@Composable
fun RecentScreen(
    registry: org.openfilemanager.app.platform.LastOpenedRegistry,
    onOpenFile: (File) -> Unit,
    bottomBar: @Composable () -> Unit
) {
    val ctx = LocalContext.current
    val snack = LocalSnack.current
    val scope = rememberCoroutineScope()
    fun load(): List<Pair<File, org.openfilemanager.app.ui.common.FileItem>> =
        registry.recent().map { it.path.toFile() }
            .filter { it.exists() }
            .map { f -> f to f.toFileItem() }
    var rows by remember { mutableStateOf<List<Pair<File, org.openfilemanager.app.ui.common.FileItem>>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    // Reload on every resume: files may be opened, deleted or renamed elsewhere.
    var resumeTick by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { resumeTick++ }
    LaunchedEffect(resumeTick) {
        rows = withContext(AppDispatchers.io) { load() }
        loaded = true
    }
    var detailsFor by remember { mutableStateOf<File?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<File?>(null) }

    OfmScaffold(
        topBar = {
            UiOfmTopBar(
                title = stringResource(R.string.drawer_recent),
                navigationIcon = {
                    OfmIconButton(LocalOpenDrawer.current) {
                        OfmIcon(Icons.Outlined.Menu, stringResource(R.string.drawer_menu))
                    }
                },
                actions = {
                    if (rows.isNotEmpty()) OfmIconButton({ confirmClear = true }) {
                        OfmIcon(Icons.Outlined.DeleteSweep, stringResource(R.string.recent_clear))
                    }
                }
            )
        },
        bottomBar = bottomBar
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (!loaded) {
                OfmCircularProgress(Modifier.align(Alignment.Center))
            } else if (rows.isEmpty()) {
                EmptyState(Icons.Outlined.History, stringResource(R.string.recent_empty), Modifier.align(Alignment.Center))
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Spacing.xl)) {
                    items(rows, key = { it.first.absolutePath }) { (f, item) ->
                        FileRow(item, false, false, { onOpenFile(f) }, { menuFor = f }, { menuFor = f })
                    }
                }
            }
        }
    }

    menuFor?.let { f ->
        ActionSheet(
            BidiText.wrap(f.name),
            listOf(
                SheetAction(Icons.Outlined.Info, stringResource(R.string.ui_details)) {
                    detailsFor = f
                    menuFor = null
                },
                SheetAction(Icons.Outlined.Share, stringResource(R.string.ui_share)) {
                    shareFiles(ctx, listOf(f.absolutePath))
                    menuFor = null
                },
                SheetAction(Icons.Outlined.Close, stringResource(R.string.recent_remove)) {
                scope.launch {
                    withContext(AppDispatchers.io) { registry.remove(f.toPath()) }
                    rows = withContext(AppDispatchers.io) { load() }
                }
                menuFor = null
                }
            )
        ) { menuFor = null }
    }
    detailsFor?.let { f ->
        FileDetailsDialog(listOf(f.absolutePath)) { detailsFor = null }
    }
    if (confirmClear) {
        val doneText = stringResource(R.string.recent_cleared)
        OfmDialog(
            title = stringResource(R.string.recent_clear),
            onDismiss = { confirmClear = false },
            text = { OfmText(stringResource(R.string.recent_clear_confirm)) },
            confirm = DialogAction(stringResource(R.string.recent_clear), {
                scope.launch {
                    withContext(AppDispatchers.io) { registry.clear() }
                    rows = emptyList()
                    snack.show(doneText, SnackKind.SUCCESS)
                }
                confirmClear = false
            }, destructive = true),
            dismiss = DialogAction(stringResource(R.string.ui_cancel), { confirmClear = false })
        )
    }
}
