package org.openfilemanager.app.ui.shell

import org.openfilemanager.app.ui.common.UiEvent
import org.openfilemanager.app.ui.feature.browser.BrowserViewModel
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.openfilemanager.app.media.LibraryTab
import org.openfilemanager.app.R
import org.openfilemanager.app.appContainer
import org.openfilemanager.imageedit.ui.ImageEditorScreen
import org.openfilemanager.reader.DocumentReaderScreen
import org.openfilemanager.app.ui.common.BrowsingOptions
import org.openfilemanager.app.ui.feature.browser.BrowserScreen
import org.openfilemanager.app.ui.feature.home.HomeScreen
import org.openfilemanager.app.ui.feature.imageviewer.ImageViewerScreen
import org.openfilemanager.app.ui.feature.library.MediaScreen
import org.openfilemanager.app.ui.components.MiniPlayer
import org.openfilemanager.app.ui.feature.history.OperationHistoryScreen
import org.openfilemanager.app.ui.feature.player.PlayerScreen
import org.openfilemanager.app.ui.feature.recovery.RecoveryCenterScreen
import org.openfilemanager.app.ui.feature.settings.SettingsScreen
import org.openfilemanager.app.ui.feature.texteditor.TextEditorScreen
import org.openfilemanager.core.FileKind
import org.openfilemanager.core.FileKinds
import org.openfilemanager.app.platform.PlatformMessages
import org.openfilemanager.app.ui.feature.player.musicErrorMessage
import org.openfilemanager.app.ui.feature.recent.RecentScreen
import androidx.lifecycle.createSavedStateHandle
import org.openfilemanager.ui.common.LocalActivityOwner
import org.openfilemanager.ui.common.LocalOpenDrawer
import org.openfilemanager.ui.common.LocalSnack
import org.openfilemanager.ui.components.LocalSnackbarAvoidance
import org.openfilemanager.ui.components.OfmInfoDialog
import org.openfilemanager.ui.components.OfmSnacker
import org.openfilemanager.ui.components.SnackKind
import org.openfilemanager.ui.components.SnackbarAvoidance
import org.openfilemanager.ui.components.SnackbarOverlay
import org.openfilemanager.ui.components.show

private class BrowserOptionsAdapter(private val vm: BrowserViewModel) : BrowsingOptions {
    override fun setHidden(hidden: Boolean) {
        if (vm.state.value.showHidden != hidden) vm.toggleHidden()
    }

    override fun setGrid(grid: Boolean) = vm.setGrid(grid)

    override fun setSort(sort: org.openfilemanager.core.FolderSort) = vm.setSort(sort)

    override fun reload() = vm.reload()

    override fun isHidden(): Boolean = vm.state.value.showHidden
}

internal fun navViewModelFactory(container: org.openfilemanager.app.AppContainer): androidx.lifecycle.ViewModelProvider.Factory =
    object : androidx.lifecycle.ViewModelProvider.Factory {
        override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>, extras: androidx.lifecycle.viewmodel.CreationExtras): T {
            val app = extras[androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                ?: error("Application missing from CreationExtras")
            @Suppress("UNCHECKED_CAST")
            return NavViewModel(app, extras.createSavedStateHandle(), container.lastOpened) as T
        }
    }

internal fun browserViewModelFactory(container: org.openfilemanager.app.AppContainer): androidx.lifecycle.ViewModelProvider.Factory =
    object : androidx.lifecycle.ViewModelProvider.Factory {
        override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>, extras: androidx.lifecycle.viewmodel.CreationExtras): T {
            val app = extras[androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                ?: error("Application missing from CreationExtras")
            @Suppress("UNCHECKED_CAST")
            return BrowserViewModel(
                app, extras.createSavedStateHandle(),
                settings = container.settings,
                opsCenter = container.opsCenter,
                storage = container.storage,
                archiveService = container.archiveService,
                processScope = container.processScope
            ) as T
        }
    }

@Composable
fun OfmApp() {
    val owner = LocalActivityOwner.current
    val ctx = LocalContext.current
    val container = ctx.appContainer
    val nav: NavViewModel = viewModel(owner, factory = navViewModelFactory(container))
    val browser: BrowserViewModel = viewModel(owner, factory = browserViewModelFactory(container))
    val snack = remember { SnackbarHostState() }
    val accessibilityManager = androidx.compose.ui.platform.LocalAccessibilityManager.current
    val snacker = remember(snack, accessibilityManager) {
        org.openfilemanager.ui.components.OfmSnacker(snack, accessibilityManager)
    }
    val avoidance = remember { SnackbarAvoidance() }
    val route = nav.route
    val undoLabel = stringResource(R.string.ui_undo)

    LaunchedEffect(Unit) {
        browser.events.collect { e ->
            if (e is UiEvent.Message) snacker.show(e.text, e.kind)
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            val queued = browser.importantEvents.value.firstOrNull()
                ?: browser.importantEvents.first { it.isNotEmpty() }.firstOrNull()
                ?: continue
            browser.ackImportant(queued.id)
            when (val e = queued.event) {
                is UiEvent.Message -> snacker.show(e.text, e.kind)
                is UiEvent.RenameDone -> {
                    val r = snacker.show(e.text, SnackKind.SUCCESS, undoLabel)
                    if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) browser.undoBulkRename()
                }
                is UiEvent.OpenExtracted ->
                    if (e.entry != null && browser.state.value.archiveEditable &&
                        FileKinds.of(File(e.path).name).let { it == FileKind.TEXT || it == FileKind.CODE }
                    ) nav.route = Route.Editor(e.path, readOnly = false, returnTo = Route.Files, zipEntry = e.entry)
                    else nav.openFile(ctx, e.path, readOnly = true, returnTo = Route.Files)
            }
        }
    }

    LaunchedEffect(Unit) {
        val ops = container.opsCenter
        while (true) {
            val entry = ops.nextUnacknowledged()
            if (entry == null) {
                ops.pendingResults.first { it.isNotEmpty() }
                continue
            }
            val oc = entry.outcome
            val kind = when {
                entry.isError || (oc?.failed ?: 0) > 0 -> SnackKind.ERROR
                oc != null && oc.ok == 0 && oc.skipped > 0 -> SnackKind.INFO
                else -> SnackKind.SUCCESS
            }
            val seq = entry.seq
            ops.acknowledgeResult(seq)
            if (ops.nextUnacknowledged()?.seq == seq) {
                ops.pendingResults.first { list -> list.firstOrNull()?.seq != seq }
                continue
            }
            snacker.show(entry.message, kind)
        }
    }

    val bottomBar: @Composable () -> Unit = { MiniPlayer(container.playerBus) { nav.route = Route.Player(route) } }

    LaunchedEffect(Unit) {
        container.playerBus.errors.collect { msg -> snacker.show(msg, SnackKind.ERROR) }
    }

    LaunchedEffect(Unit) {
        snapshotFlow { nav.route is Route.Player }
            .combine(container.playerBus.errorInbox) { onPlayer, errors ->
                if (onPlayer) null else errors.firstOrNull()
            }
            .filterNotNull()
            .collect { error ->
                if (container.playerBus.acknowledgeError(error.id)) {
                    snacker.show(
                        org.openfilemanager.app.ui.feature.player.musicErrorMessage(ctx, error.kind, error.detail),
                        SnackKind.ERROR
                    )
                }
            }
    }

    LaunchedEffect(Unit) {
        org.openfilemanager.app.platform.PlatformMessages.show = { msg ->
            launch { snacker.show(msg, SnackKind.ERROR) }
        }
    }

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    val pinned by container.pinned.paths.collectAsStateWithLifecycle(emptyList())
    var showAbout by remember { mutableStateOf(false) }
    BackHandler(enabled = route is Route.Media || route is Route.Recent) { nav.route = Route.Home }
    BackHandler(drawerState.isOpen) { drawerScope.launch { drawerState.close() } }
    fun go(action: () -> Unit) { drawerScope.launch { drawerState.close() }; action() }

    CompositionLocalProvider(
        LocalSnack provides snacker,
        LocalSnackbarAvoidance provides avoidance,
        LocalOpenDrawer provides { drawerScope.launch { drawerState.open() } }
    ) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = route is Route.Home || route is Route.Files || route is Route.Media || route is Route.Recent || drawerState.isOpen,
            drawerContent = {
                AppDrawer(
                    route = route, pinned = pinned,
                    onHome = { go { nav.route = Route.Home } },
                    onFiles = { go { nav.route = Route.Files } },
                    onLibrary = { go { nav.route = Route.Media(LibraryTab.IMAGES) } },
                    onRecent = { go { nav.route = Route.Recent } },
                    onOpenPinned = { dir -> go { browser.openDir(dir); nav.route = Route.Files } },
                    onUnpin = { container.pinned.unpin(it) },
                    onSettings = { go { nav.route = Route.Settings } },
                    onAbout = { go { showAbout = true } }
                )
            }
        ) {
        Box(Modifier.fillMaxSize()) {
        Crossfade(targetState = route, animationSpec = tween(160), label = "screen") { route ->
            when (route) {
                Route.Home -> HomeScreen(
                    storage = container.storage,
                    onOpenFolder = { browser.openDir(it); nav.route = Route.Files },
                    onOpenMedia = { nav.route = Route.Media(it) },
                    onOpenFile = { f ->
                        if (f.isDirectory) { browser.openDir(f); nav.route = Route.Files }
                        else nav.openFile(ctx, f.absolutePath, readOnly = false, returnTo = Route.Home)
                    },
                    onOpenSettings = { nav.route = Route.Settings },
                    bottomBar = bottomBar
                )
                Route.Files -> BrowserScreen(
                    browser,
                    pinned = container.pinned,
                    opsCenter = container.opsCenter,
                    playerBus = container.playerBus,
                    onLeave = {
                        if (nav.pickMultiple != null) (findOfmActivity(ctx))?.cancelPick()
                        else nav.route = Route.Home
                    },
                    pickMultiple = nav.pickMultiple,
                    onPick = { paths -> findOfmActivity(ctx)?.finishPick(paths) },
                    onViewImages = { paths, i -> paths.getOrNull(i)?.let { container.lastOpened.record(File(it).toPath()) }; nav.route = Route.Viewer(paths, i, Route.Files) },
                    onEditText = { container.lastOpened.record(File(it).toPath()); nav.route = Route.Editor(it, false, Route.Files) },
                    onOpenPlayer = { nav.route = Route.Player(Route.Files) },
                    onOpenReader = { container.lastOpened.record(File(it).toPath()); nav.route = Route.Reader(it, Route.Files) }
                )
                is Route.Media -> MediaScreen(
                    route.tab,
                    container.mediaLibrary,
                    onViewImages = { paths, i -> nav.route = Route.Viewer(paths, i, route) },
                    onOpenPlayer = { nav.route = Route.Player(route) },
                    bottomBar = bottomBar
                )
                is Route.Viewer -> ImageViewerScreen(
                    route.paths, route.index,
                    onBack = { nav.route = route.returnTo },
                    onEdit = { path, page ->
                        nav.route = Route.ImageEditor(
                            path, Route.Viewer(route.paths, page, route.returnTo), session = System.nanoTime()
                        )
                    }
                )
                is Route.Editor -> TextEditorScreen(
                    route.path, route.readOnly, readerStore = container.readerStore, onBack = { nav.route = route.returnTo },
                    onSaved = { route.zipEntry?.let { browser.replaceArchiveEntry(it, route.path) } }
                )
                is Route.ImageEditor -> ImageEditorScreen(
                    route.path,
                    resume = route.resume,
                    session = route.session,
                    fonts = container.editorFonts,
                    scanFiles = container.mediaLibrary::scanFiles,
                    onBack = { nav.route = route.returnTo },
                    onSaved = { nav.route = route.returnTo }
                )
                is Route.Reader -> DocumentReaderScreen(
                    route.path, container.readerStore,
                    openWithSystem = { ctx, path -> org.openfilemanager.app.platform.openWithSystem(ctx, path) },
                    onBack = { nav.route = route.returnTo }
                )
                is Route.Player -> PlayerScreen(container.playerBus) { nav.route = route.returnTo }
                Route.Settings -> SettingsScreen(
                    settings = container.settings,
                    browsing = BrowserOptionsAdapter(browser),
                    onBack = { nav.route = Route.Home },
                    onOpenRecoveryCenter = { nav.route = Route.RecoveryCenter },
                    onOpenOperationHistory = { nav.route = Route.OperationHistory }
                )
                Route.RecoveryCenter -> RecoveryCenterScreen(opsCenter = container.opsCenter, onBack = { nav.route = Route.Settings })
                Route.OperationHistory -> OperationHistoryScreen(store = container.opsCenter.operationHistory, onBack = { nav.route = Route.Settings })
                Route.Recent -> org.openfilemanager.app.ui.feature.recent.RecentScreen(
                    registry = container.lastOpened,
                    onOpenFile = { f -> nav.openFile(ctx, f.absolutePath, readOnly = false, returnTo = Route.Recent) },
                    bottomBar = bottomBar
                )
            }
        }

        SnackbarOverlay(snack, avoidance)
        }
        }
        if (showAbout) org.openfilemanager.ui.components.OfmInfoDialog(
            title = stringResource(R.string.app_name),
            message = stringResource(R.string.ui_about_body),
            onDismiss = { showAbout = false }
        )
        ConflictHost()
        RecoveryHost()
    }
}
