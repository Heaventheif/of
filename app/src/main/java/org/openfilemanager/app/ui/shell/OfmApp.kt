package org.openfilemanager.app.ui.shell

import org.openfilemanager.app.ui.common.UiEvent
import org.openfilemanager.app.ui.feature.browser.BrowserViewModel
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.outlined.Home
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import org.openfilemanager.core.AppDispatchers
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
import org.openfilemanager.ui.components.OfmSnackbarResult
import org.openfilemanager.ui.components.OfmSnackbarState
import org.openfilemanager.ui.components.OfmSnacker
import org.openfilemanager.ui.components.SnackKind
import org.openfilemanager.ui.components.SnackbarAvoidance
import org.openfilemanager.ui.components.SnackbarOverlay
import org.openfilemanager.ui.layout.OfmDrawerValue
import org.openfilemanager.ui.layout.OfmNavigationDrawer
import org.openfilemanager.ui.layout.rememberOfmDrawerState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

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
    val snack = remember { OfmSnackbarState() }
    val accessibilityManager = androidx.compose.ui.platform.LocalAccessibilityManager.current
    val snacker = remember(snack, accessibilityManager) {
        OfmSnacker(snack, accessibilityManager)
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
                    if (r == OfmSnackbarResult.ActionPerformed) browser.undoBulkRename()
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
        // Session-local memory of results already surfaced. If acknowledging a
        // result on disk fails, the entry stays "unacknowledged"; without this
        // set the wait below would suspend forever and freeze every later
        // snackbar. A message shown but not durably acknowledged may reappear
        // once after a process restart — accepted trade-off.
        val shownSeqs = HashSet<Long>()
        while (true) {
            val list = ops.pendingResults.value
            // Keep the set bounded: a successfully acknowledged seq leaves the board.
            shownSeqs.retainAll(list.map { it.seq })
            // Never insist on the head entry: a stuck ack must not hide newer results.
            val entry = list.firstOrNull { it.seq !in shownSeqs }
            if (entry == null) {
                // Best-effort retry of durable acks for already-shown entries,
                // then wait for something genuinely new.
                list.forEach { if (it.seq in shownSeqs) ops.acknowledgeResult(it.seq) }
                ops.pendingResults.first { next -> next.any { it.seq !in shownSeqs } }
                continue
            }
            shownSeqs.add(entry.seq)
            val oc = entry.outcome
            val kind = when {
                entry.isError || (oc?.failed ?: 0) > 0 -> SnackKind.ERROR
                oc != null && oc.ok == 0 && oc.skipped > 0 -> SnackKind.INFO
                else -> SnackKind.SUCCESS
            }
            // Best-effort durable ack; safe to retry later because shownSeqs
            // guards against duplicate snackbars within this session.
            ops.acknowledgeResult(entry.seq)
            snacker.show(entry.message, kind)
        }
    }

    val bottomBar: @Composable () -> Unit = { MiniPlayer(container.playerBus) { nav.route = Route.Player(route) } }

    // Player errors are surfaced exclusively through playerBus.errorInbox:
    // here when the user is outside the player screen, and by PlayerScreen
    // when they are on it. The bus must not emit the same failure on a second
    // channel (e.g. bus.errors) or the user gets duplicate snackbars.
    LaunchedEffect(Unit) {
        snapshotFlow { nav.route is Route.Player }
            .combine(container.playerBus.errorInbox) { onPlayer, errors ->
                if (onPlayer) null else errors.firstOrNull()
            }
            .filterNotNull()
            .collect { error ->
                if (container.playerBus.acknowledgeError(error.id)) {
                    snacker.show(
                        musicErrorMessage(ctx, error.kind, error.detail),
                        SnackKind.ERROR
                    )
                }
            }
    }

    // PlatformMessages.show must be (un)registered with the composition:
    // a plain LaunchedEffect left the old lambda installed after Activity
    // recreation, capturing the dead snacker/scope. rememberUpdatedState keeps
    // the lambda pointing at the current snacker even if it is recreated.
    val currentSnacker by rememberUpdatedState(snacker)
    DisposableEffect(Unit) {
        val scope = CoroutineScope(SupervisorJob() + AppDispatchers.main)
        PlatformMessages.show = { msg ->
            scope.launch { currentSnacker.show(msg, SnackKind.ERROR) }
        }
        onDispose {
            scope.cancel()
            PlatformMessages.show = { }
        }
    }

    val drawerState = rememberOfmDrawerState(OfmDrawerValue.Closed)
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
        OfmNavigationDrawer(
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
                    onOpenReader = { container.lastOpened.record(File(it).toPath()); nav.route = Route.Reader(it, Route.Files) },
                    onOpenExternal = { c, p, m ->
                        container.lastOpened.record(File(p).toPath())
                        org.openfilemanager.app.platform.openWithSystem(c, p, m)
                    }
                )
                is Route.Media -> MediaScreen(
                    route.tab,
                    container.mediaLibrary,
                    onViewImages = { paths, i ->
                        // MediaStore locations may be content:// URIs: record only provable local paths.
                        paths.getOrNull(i)?.let { loc ->
                            org.openfilemanager.app.platform.FileLocations.fileOf(loc)
                                ?.let { container.lastOpened.record(it.toPath()) }
                        }
                        nav.route = Route.Viewer(paths, i, route)
                    },
                    onOpenPlayer = { nav.route = Route.Player(route) },
                    onOpenExternal = { c, p ->
                        org.openfilemanager.app.platform.FileLocations.fileOf(p)
                            ?.let { container.lastOpened.record(it.toPath()) }
                        org.openfilemanager.app.platform.openLocationWithSystem(c, p)
                    },
                    onTrackOpened = { p ->
                        org.openfilemanager.app.platform.FileLocations.fileOf(p)
                            ?.let { container.lastOpened.record(it.toPath()) }
                    },
                    onTabChange = { tab -> nav.route = Route.Media(tab) },
                    bottomBar = bottomBar
                )
                is Route.Viewer -> ImageViewerScreen(
                    route.paths, route.index,
                    onBack = { nav.route = route.returnTo },
                    onOpenExternal = { c, p ->
                        org.openfilemanager.app.platform.FileLocations.fileOf(p)
                            ?.let { container.lastOpened.record(it.toPath()) }
                        org.openfilemanager.app.platform.openLocationWithSystem(c, p)
                    },
                    onEdit = { path, page ->
                        nav.route = Route.ImageEditor(
                            path, Route.Viewer(route.paths, page, route.returnTo), session = System.nanoTime()
                        )
                    }
                )
                is Route.Editor -> {
                    // A restored zip-entry editor has no live archive session after
                    // process death: edit the extracted copy read-only and say why,
                    // instead of showing "Saved" while the archive stays unchanged.
                    val orphanZipEntry = route.zipEntry != null && !browser.canReplaceArchiveEntry()
                    TextEditorScreen(
                        route.path,
                        route.readOnly || orphanZipEntry,
                        readerStore = container.readerStore,
                        onBack = { nav.route = route.returnTo },
                        onSaved = { route.zipEntry?.let { browser.replaceArchiveEntry(it, route.path) } },
                        readOnlyNotice = if (orphanZipEntry) {
                            stringResource(R.string.ui_archive_entry_readonly)
                        } else null
                    )
                }
                is Route.ImageEditor -> ImageEditorScreen(
                    route.path,
                    resume = route.resume,
                    session = route.session,
                    fonts = container.editorFonts,
                    scanFiles = container.mediaLibrary::scanFiles,
                    onBack = { nav.route = route.returnTo },
                    onSaved = {
                        // The editor overwrote the file in place; drop the stale
                        // Coil memory-cache entry so the returning viewer
                        // reloads the edited image from disk instead of showing
                        // the pre-edit bitmap.
                        runCatching {
                            // Coil's FileKeyer key is "<path>:<lastModified>", so
                            // an exact Key(path) never matched and the edited
                            // image stayed cached.
                            val cache = coil.Coil.imageLoader(ctx).memoryCache
                            // Snapshot keys before removal: the live key set can change mid-iteration.
                            val stale = cache?.keys?.toList().orEmpty()
                                .filterIsInstance<coil.memory.MemoryCache.Key>()
                                .filter { it.key == route.path || it.key.startsWith(route.path + ":") }
                            stale.forEach { cache?.remove(it) }
                        }
                        nav.route = route.returnTo
                    }
                )
                is Route.Reader -> DocumentReaderScreen(
                    route.path, container.readerStore,
                    openWithSystem = { ctx, path ->
                        container.lastOpened.record(File(path).toPath())
                        org.openfilemanager.app.platform.openWithSystem(ctx, path)
                    },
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
                Route.Recent -> RecentScreen(
                    registry = container.lastOpened,
                    onOpenFile = { f -> nav.openFile(ctx, f.absolutePath, readOnly = false, returnTo = Route.Recent) },
                    bottomBar = bottomBar
                )
            }
        }

        SnackbarOverlay(snack, avoidance)
        }
        }
        if (showAbout) OfmInfoDialog(
            title = stringResource(R.string.app_name),
            message = stringResource(R.string.ui_about_body),
            onDismiss = { showAbout = false }
        )
        ConflictHost()
        RecoveryHost()
    }
}
