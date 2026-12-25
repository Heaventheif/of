package org.openfilemanager.app.ui.feature.library

import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.foundation.lazy.grid.GridItemSpan
import org.openfilemanager.ui.theme.OfmContentColors
import org.openfilemanager.app.ui.components.EmptyState
import androidx.compose.foundation.border
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.createSavedStateHandle
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import org.openfilemanager.app.R
import org.openfilemanager.app.media.LibraryTab
import org.openfilemanager.app.media.MediaAccess
import org.openfilemanager.app.media.MediaAccessState
import org.openfilemanager.app.media.MediaLibrary
import org.openfilemanager.app.media.MediaLoadErrorKind
import org.openfilemanager.app.media.MediaPermissions
import org.openfilemanager.app.media.MusicPlaybackLauncher
import org.openfilemanager.app.ops.FileOperationService
import org.openfilemanager.app.platform.installApk
import org.openfilemanager.app.platform.openUriWithSystem
import org.openfilemanager.app.platform.openWithSystem
import org.openfilemanager.app.platform.shareFiles
import org.openfilemanager.app.ui.common.FileItem
import org.openfilemanager.app.ui.components.ActionBar
import org.openfilemanager.app.ui.components.ActionBarItem
import org.openfilemanager.app.ui.components.FileDetailsDialog
import org.openfilemanager.app.ui.components.FileRow
import org.openfilemanager.core.FileKinds
import org.openfilemanager.ops.OpRequest
import org.openfilemanager.ui.common.LocalOpenDrawer
import org.openfilemanager.ui.common.LocalSnack
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.OfmChip
import org.openfilemanager.ui.components.OfmCircularProgress
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.OfmTextButton
import org.openfilemanager.ui.components.SnackKind
import org.openfilemanager.ui.layout.OfmPullToRefresh
import org.openfilemanager.ui.layout.OfmScaffold
import org.openfilemanager.ui.layout.OfmTopBar as UiOfmTopBar
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import java.io.File

private val TABS = listOf(
    LibraryTab.IMAGES to R.string.ui_images, LibraryTab.VIDEOS to R.string.ui_videos,
    LibraryTab.AUDIO to R.string.ui_music, LibraryTab.DOCUMENTS to R.string.ui_documents, LibraryTab.APK to R.string.ui_apps
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaScreen(
    initialTab: LibraryTab,
    mediaLibrary: MediaLibrary,
    onViewImages: (paths: List<String>, index: Int) -> Unit,
    onOpenPlayer: () -> Unit,
    bottomBar: @Composable () -> Unit,
    /** Shell-provided external open; the shell records the open in the last-opened registry. */
    onOpenExternal: (android.content.Context, String) -> Boolean = { c, p -> openWithSystem(c, p) },
    /** In-app audio opens bypass onOpenExternal, so the shell records them here. */
    onTrackOpened: (String) -> Unit = {},
    /** Mirrors tab changes into the route so the selection survives rotation. */
    onTabChange: (LibraryTab) -> Unit = {}
) {
    val ctx = LocalContext.current
    val vm: MediaViewModel = androidx.lifecycle.viewmodel.compose.viewModel(key = "media") {
        MediaViewModel(ctx.applicationContext as android.app.Application, initialTab, createSavedStateHandle(), mediaLibrary)
    }
    LaunchedEffect(initialTab) { vm.setTab(initialTab) }
    val s by vm.state
    val snack = LocalSnack.current
    val scope = rememberCoroutineScope()

    BackHandler(enabled = s.selecting) { vm.clearSelection() }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, s.tab) {
        val unregister = vm.registerObserver { vm.refreshLoaded() }
        val resumeObserver = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) vm.onResume()
        }
        lifecycleOwner.lifecycle.addObserver(resumeObserver)
        onDispose {
            unregister()
            lifecycleOwner.lifecycle.removeObserver(resumeObserver)
        }
    }

    val mediaPrefs = remember { ctx.getSharedPreferences("ofm_ui_flags", android.content.Context.MODE_PRIVATE) }
    val mediaPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { vm.onResume() }
    LaunchedEffect(s.tab, s.accessState) {
        val kind = MediaAccess.kindForTab(s.tab) ?: return@LaunchedEffect
        if (s.accessState != MediaAccessState.DENIED) return@LaunchedEffect
        val askedKey = "media_permission_asked_${kind.name.lowercase()}"
        if (!mediaPrefs.getBoolean(askedKey, false)) {
            mediaPrefs.edit { putBoolean(askedKey, true) }
            val perms = MediaAccess.permissionsToRequest(kind, s.accessState, android.os.Build.VERSION.SDK_INT)
                .map(MediaPermissions::permissionString)
                .toTypedArray()
            if (perms.isNotEmpty()) mediaPermissionLauncher.launch(perms)
        }
    }

    val openDrawer = LocalOpenDrawer.current
    OfmScaffold(
        topBar = {
            UiOfmTopBar(
                title = if (s.selecting) {
                    stringResource(R.string.ui_selected_count, s.selection.size)
                } else stringResource(R.string.ui_library),
                containerColor = if (s.selecting) OfmTheme.colors.surfaceSelected else OfmTheme.colors.canvas,
                navigationIcon = {
                    OfmIconButton({ if (s.selecting) vm.clearSelection() else openDrawer() }) {
                        if (s.selecting) {
                            OfmIcon(Icons.Outlined.Close, stringResource(R.string.ui_cancel))
                        } else {
                            OfmIcon(Icons.Outlined.Menu, stringResource(R.string.drawer_menu))
                        }
                    }
                },
                actions = {
                    if (s.selecting) {
                        OfmIconButton({ vm.selectAll() }) {
                            OfmIcon(Icons.Outlined.SelectAll, stringResource(R.string.ui_select_all))
                        }
                    }
                }
            )
        },
        bottomBar = {
            if (s.selecting) ActionBar(
                listOf(
                    ActionBarItem(Icons.Outlined.Info, stringResource(R.string.ui_details)) {
                        val paths = vm.selectedLocations()
                        if (paths.isNotEmpty()) vm.openDetails(paths)
                        else scope.launch {
                            snack.show(ctx.getString(R.string.ui_detail_unavailable), SnackKind.ERROR)
                        }
                    },
                    ActionBarItem(Icons.Outlined.Share, stringResource(R.string.ui_share)) { shareFiles(ctx, vm.selectedLocations()) },
                    ActionBarItem(Icons.Outlined.Delete, stringResource(R.string.ui_delete), destructive = true) { vm.confirmDelete() }
                )
            ) else bottomBar()
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = Dim.Gutter, vertical = Spacing.sm),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                items(TABS.size) { i ->
                    val (t, label) = TABS[i]
                    OfmChip(selected = s.tab == t, onClick = { vm.setTab(t); onTabChange(t) }, label = { OfmText(stringResource(label)) })
                }
            }
            if (s.accessState == MediaAccessState.LIMITED) {
                OfmText(
                    stringResource(R.string.ui_media_limited),
                    style = OfmTheme.typography.supporting,
                    color = OfmTheme.colors.textSecondary,
                    modifier = Modifier.padding(horizontal = Dim.Gutter, vertical = Spacing.xs)
                )
            }
            OfmPullToRefresh(
                isRefreshing = vm.pullRefreshing,
                onRefresh = { vm.pullRefresh() },
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) {
                key(vm.refreshGeneration) { when {
                    s.loading && s.media.isEmpty() -> OfmCircularProgress(Modifier.align(Alignment.Center))
                    s.media.isEmpty() -> Column(
                        // Scrollable so the pull gesture also works on an empty tab.
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.xl),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        EmptyState(
                            if (s.error == null && s.errorKind == null) {
                                Icons.Outlined.PhotoLibrary
                            } else {
                                Icons.Outlined.ErrorOutline
                            },
                            mediaEmptyText(s)
                        )
                        if (s.errorKind == MediaLoadErrorKind.PERMISSION_DENIED) {
                            OfmTextButton(onClick = {
                                val kind = MediaAccess.kindForTab(s.tab)
                                val perms = if (kind != null) {
                                    MediaAccess.permissionsToRequest(kind, s.accessState, android.os.Build.VERSION.SDK_INT)
                                        .map(MediaPermissions::permissionString).toTypedArray()
                                } else emptyArray()
                                if (perms.isNotEmpty()) {
                                    mediaPermissionLauncher.launch(perms)
                                } else {
                                    // The OS will not show the prompt again: send the user to settings.
                                    ctx.startActivity(
                                        android.content.Intent(
                                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            android.net.Uri.parse("package:${ctx.packageName}")
                                        )
                                    )
                                }
                            }) { OfmText(stringResource(R.string.ui_grant_permission)) }
                        }
                    }
                    s.tab == LibraryTab.IMAGES || s.tab == LibraryTab.VIDEOS -> MediaGrid(vm, s, onViewImages)
                    else -> {
                        val listState = rememberLazyListState()
                        val nearEnd by remember(s.media.size, s.tab) {
                            derivedStateOf {
                                val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                                last >= s.media.size - 5
                            }
                        }
                        LaunchedEffect(nearEnd, s.media.size, s.loading) {
                            if (nearEnd && !s.loading && !s.exhausted && s.media.isNotEmpty()) vm.loadMore()
                        }
                        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                            items(s.media.size, key = { s.media[it].idKey }) { i ->
                                val m = s.media[i]
                                val fi = FileItem(
                                    "media:${m.id}", m.name, false, m.size, m.addedAt, FileKinds.of(m.name), m.dataPath,
                                    parent = m.dataPath?.let { File(it).parentFile?.name }
                                )
                                FileRow(fi, m.idKey in s.selection, s.selecting,                                 onClick = {
                                    val p = m.dataPath
                                    when {
                                        s.selecting -> vm.toggle(m.idKey)
                                        s.tab == LibraryTab.AUDIO -> {
                                            // Keep URI-only rows playable; the launcher
                                            // accepts content URIs with a read grant.
                                            val loc = m.dataPath ?: m.uri.toString()
                                            val tracks = s.media.map { it.dataPath ?: it.uri.toString() }
                                            if (MusicPlaybackLauncher.start(ctx, tracks, tracks.indexOf(loc).coerceAtLeast(0))) {
                                                onTrackOpened(loc)
                                                onOpenPlayer()
                                            }
                                        }
                                        s.tab == LibraryTab.APK && p != null -> {
                                            // Match BrowserScreen: a blocked
                                            // install must tell the user why.
                                            if (!installApk(ctx, p)) {
                                                scope.launch {
                                                    snack.show(
                                                        ctx.getString(R.string.ui_allow_installs),
                                                        SnackKind.ERROR
                                                    )
                                                }
                                            }
                                        }
                                        p != null -> onOpenExternal(ctx, p)
                                        else -> openUriWithSystem(ctx, m.uri, m.mimeType)
                                    }
                                }, onLongClick = { vm.longSelect(m.idKey) }, onMore = {}, showMore = false)
                            }
                            if (s.loading) item { PageLoading() }
                        }
                    }
                } }
            }
        }
    }

    when (val d = s.dialog) {
        is MediaDialog.Details -> FileDetailsDialog(d.paths) { vm.closeDialog() }
        MediaDialog.ConfirmDelete -> OfmDialog(
            title = stringResource(R.string.ui_delete_title, s.selection.size),
            onDismiss = { vm.closeDialog() },
            text = { OfmText(stringResource(R.string.ui_delete_body)) },
            confirm = DialogAction(stringResource(R.string.ui_delete), {
                vm.closeDialog()
                val plan = MediaDeletePlan.of(s.media, s.selection)
                if (plan.paths.isEmpty()) {
                    scope.launch {
                        snack.show(ctx.getString(R.string.ui_delete_none_deletable, plan.skippedCount), SnackKind.ERROR)
                    }
                } else {
                    scope.launch {
                        val queued =
                            FileOperationService.enqueueOnIo(ctx, OpRequest.Delete(plan.paths.map { File(it).toPath() }))
                        if (queued) vm.afterDelete(plan)
                        when {
                            queued && plan.skippedCount > 0 ->
                                snack.show(ctx.getString(R.string.ui_delete_partial_skipped, plan.skippedCount), SnackKind.ERROR)
                            queued -> snack.show(ctx.getString(R.string.ui_op_queued), SnackKind.SUCCESS)
                            else ->
                                snack.show(ctx.getString(R.string.ui_op_queue_failed), SnackKind.ERROR)
                        }
                    }
                }
            }, destructive = true),
            dismiss = DialogAction(stringResource(R.string.ui_cancel), { vm.closeDialog() })
        )
        null -> Unit
    }
}

@Composable
private fun MediaGrid(
    vm: MediaViewModel,
    s: MediaUiState,
    onViewImages: (paths: List<String>, index: Int) -> Unit
) {
    val ctx = LocalContext.current
    val gridState = rememberLazyGridState()
    val nearEnd by remember(s.media.size) {
        derivedStateOf { (gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= s.media.size - 24 }
    }
    LaunchedEffect(nearEnd, s.media.size, s.loading) {
        if (nearEnd && !s.loading && !s.exhausted && s.media.isNotEmpty()) vm.loadMore()
    }
    LazyVerticalGrid(
        GridCells.Adaptive(Dim.GridCell), state = gridState, contentPadding = PaddingValues(Spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        modifier = Modifier.fillMaxSize()
    ) {
        items(s.media.size, key = { s.media[it].idKey }) { i ->
            val m = s.media[i]
            val picked = m.idKey in s.selection
            Box(
                Modifier.aspectRatio(1f).clip(OfmTheme.shapes.sm).background(OfmTheme.colors.surface)
                    .semantics { if (s.selecting) selected = picked }
                    .combinedClickable(
                        onClick = {
                            if (s.selecting) vm.toggle(m.idKey)
                            else if (s.tab == LibraryTab.IMAGES) {
                                val locations = s.media.map { it.dataPath ?: it.uri.toString() }
                                onViewImages(locations, i)
                            } else openUriWithSystem(ctx, m.uri, m.mimeType)
                        },
                        onLongClick = { vm.longSelect(m.idKey) }
                    )
            ) {
                AsyncImage(m.uri, m.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                if (s.tab == LibraryTab.VIDEOS) {
                    Box(
                        Modifier.align(Alignment.Center).size(32.dp)
                            .background(OfmTheme.colors.scrim, CircleShape),
                        contentAlignment = Alignment.Center
                    ) { OfmIcon(Icons.Filled.PlayArrow, null, tint = OfmContentColors.OnMedia) }
                }
                if (picked) {
                    Box(
                        Modifier.fillMaxSize().background(OfmTheme.colors.accent.copy(alpha = 0.25f))
                            .border(Dim.StrokeSelected, OfmTheme.colors.accent, OfmTheme.shapes.sm)
                    )
                    Box(
                        Modifier.align(Alignment.TopStart).padding(Spacing.sm).size(22.dp).clip(CircleShape)
                            .background(OfmTheme.colors.accent),
                        contentAlignment = Alignment.Center
                    ) { OfmIcon(Icons.Filled.Check, null, tint = OfmTheme.colors.onAccent, modifier = Modifier.size(14.dp)) }
                }
            }
        }
        if (s.loading && s.media.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { PageLoading() }
        }
    }
}

@Composable
private fun PageLoading() {
    Box(Modifier.fillMaxWidth().padding(Spacing.md), contentAlignment = Alignment.Center) {
        OfmCircularProgress(Modifier.size(24.dp))
    }
}

@Composable
private fun mediaEmptyText(s: MediaUiState): String {
    val err = s.error
    return when {
        s.errorKind == MediaLoadErrorKind.PERMISSION_DENIED -> stringResource(R.string.ui_media_permission_denied)
        s.errorKind == MediaLoadErrorKind.QUERY_FAILED -> stringResource(R.string.ui_media_error, err ?: "")
        err != null -> stringResource(R.string.ui_media_error, err)
        else -> stringResource(R.string.ui_no_media)
    }
}
