package org.openfilemanager.app.ui.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.createSavedStateHandle
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import kotlinx.coroutines.launch
import org.openfilemanager.app.ops.FileOperationService
import org.openfilemanager.app.media.MediaAccess
import org.openfilemanager.app.media.MediaAccessState
import org.openfilemanager.app.media.MediaLoadErrorKind
import org.openfilemanager.app.media.MediaPermissions
import org.openfilemanager.ops.OpRequest
import org.openfilemanager.app.platform.shareFiles
import java.io.File
import org.openfilemanager.app.media.LibraryTab
import org.openfilemanager.app.R
import org.openfilemanager.app.ui.components.ActionBar
import org.openfilemanager.app.ui.components.ActionBarItem
import org.openfilemanager.app.ui.components.FileRow
import org.openfilemanager.app.ui.components.FileDetailsDialog
import org.openfilemanager.app.ui.common.FileItem
import org.openfilemanager.app.platform.installApk
import org.openfilemanager.app.platform.openUriWithSystem
import org.openfilemanager.app.platform.openWithSystem
import org.openfilemanager.core.FileKinds
import org.openfilemanager.app.media.MediaLibrary
import org.openfilemanager.ui.common.LocalOpenDrawer
import org.openfilemanager.ui.common.LocalSnack
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.SnackKind
import org.openfilemanager.ui.components.show
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.app.media.MusicPlaybackLauncher

private val TABS = listOf(
    LibraryTab.IMAGES to R.string.ui_images, LibraryTab.VIDEOS to R.string.ui_videos,
    LibraryTab.AUDIO to R.string.ui_music, LibraryTab.DOCUMENTS to R.string.ui_documents, LibraryTab.APK to R.string.ui_apps
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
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

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            if (s.selecting) TopAppBar(
                title = { Text(stringResource(R.string.ui_selected_count, s.selection.size)) },
                navigationIcon = { IconButton({ vm.clearSelection() }) { Icon(Icons.Outlined.Close, stringResource(R.string.ui_cancel)) } },
                actions = { IconButton({ vm.selectAll() }) { Icon(Icons.Outlined.SelectAll, stringResource(R.string.ui_select_all)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) else TopAppBar(
                title = { Text(stringResource(R.string.ui_library)) },
                navigationIcon = {
                    IconButton(LocalOpenDrawer.current) {
                        Icon(Icons.Outlined.Menu, stringResource(R.string.drawer_menu))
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
            LazyRow(contentPadding = PaddingValues(horizontal = Dim.Gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(TABS.size) { i ->
                    val (t, label) = TABS[i]
                    FilterChip(selected = s.tab == t, onClick = { vm.setTab(t); onTabChange(t) }, label = { Text(stringResource(label)) })
                }
            }
            if (s.accessState == MediaAccessState.LIMITED) {
                Text(
                    stringResource(R.string.ui_media_limited),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Dim.Gutter, vertical = 4.dp)
                )
            }
            PullToRefreshBox(
                isRefreshing = vm.pullRefreshing,
                onRefresh = { vm.pullRefresh() },
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) {
                key(vm.refreshGeneration) { when {
                    s.loading && s.media.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    s.media.isEmpty() -> Column(
                        // Scrollable so the pull gesture also works on an empty tab.
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            s.error.let { err ->
                                when (s.errorKind) {
                                    MediaLoadErrorKind.PERMISSION_DENIED ->
                                        stringResource(R.string.ui_media_permission_denied)
                                    MediaLoadErrorKind.QUERY_FAILED ->
                                        stringResource(R.string.ui_media_error, err ?: "")
                                    null -> if (err != null) {
                                        stringResource(R.string.ui_media_error, err)
                                    } else {
                                        stringResource(R.string.ui_no_media)
                                    }
                                }
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        if (s.errorKind == MediaLoadErrorKind.PERMISSION_DENIED) {
                            TextButton(onClick = {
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
                            }) { Text(stringResource(R.string.ui_grant_permission)) }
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
                                            // install (unknown-sources
                                            // refused) must tell the user why.
                                            // MediaScreen has no ViewModel
                                            // message channel, so a toast
                                            // carries the hint directly.
                                            if (!installApk(ctx, p)) {
                                                android.widget.Toast.makeText(
                                                    ctx,
                                                    org.openfilemanager.app.R.string.ui_allow_installs,
                                                    android.widget.Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                        p != null -> onOpenExternal(ctx, p)
                                        else -> openUriWithSystem(ctx, m.uri, m.mimeType)
                                    }
                                }, onLongClick = { vm.longSelect(m.idKey) }, onMore = {}, showMore = false)
                            }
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
            text = { Text(stringResource(R.string.ui_delete_body)) },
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
        GridCells.Adaptive(104.dp), state = gridState, contentPadding = PaddingValues(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(s.media.size, key = { s.media[it].idKey }) { i ->
            val m = s.media[i]
            val picked = m.idKey in s.selection
            Box(
                Modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceContainer)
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
                AsyncImage(m.uri, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                if (picked) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)))
                    Box(
                        Modifier.align(Alignment.TopStart).padding(6.dp).size(22.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp)) }
                }
            }
        }
    }
}
