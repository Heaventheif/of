package org.openfilemanager.app.ui.feature.browser

import org.openfilemanager.ui.BidiText
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import org.openfilemanager.ui.components.DialogMessage
import androidx.compose.foundation.layout.Arrangement
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.automirrored.outlined.TextSnippet
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.openfilemanager.app.R
import org.openfilemanager.app.media.MusicPlaybackLauncher
import org.openfilemanager.app.platform.installApk
import org.openfilemanager.app.platform.openWithSystem
import org.openfilemanager.app.platform.shareFiles
import org.openfilemanager.app.ui.common.BrowserDialog
import org.openfilemanager.app.ui.common.FileItem
import org.openfilemanager.app.ui.common.Location
import org.openfilemanager.app.ui.common.OpenAsKind
import org.openfilemanager.app.ui.components.ActionBar
import org.openfilemanager.app.ui.components.ActionBarItem
import org.openfilemanager.app.ui.components.EmptyState
import org.openfilemanager.app.ui.components.FileDetailsDialog
import org.openfilemanager.app.ui.components.FileGridCell
import org.openfilemanager.app.ui.components.FileRow
import org.openfilemanager.app.ui.components.MiniPlayer
import org.openfilemanager.core.FileKind
import org.openfilemanager.core.FileKinds
import org.openfilemanager.reader.ReaderRouting
import org.openfilemanager.ui.common.LocalOpenDrawer
import org.openfilemanager.ui.common.LocalSnack
import org.openfilemanager.ui.components.ActionSheet
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.OfmCircularProgress
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.OfmDivider
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmIconButtonVariant
import org.openfilemanager.ui.components.OfmLinearProgress
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.OfmTextButton
import org.openfilemanager.ui.components.SheetAction
import org.openfilemanager.ui.components.SortSheet
import org.openfilemanager.ui.layout.LightHairline
import org.openfilemanager.ui.layout.OfmPullToRefresh
import org.openfilemanager.ui.layout.OfmScaffold
import org.openfilemanager.ui.layout.OfmTopBar as UiOfmTopBar
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import java.io.File

@Composable
fun BrowserScreen(
    vm: BrowserViewModel,
    pinned: org.openfilemanager.app.data.PinnedFolders,
    opsCenter: org.openfilemanager.ops.OpsCenter,
    playerBus: org.openfilemanager.app.media.PlayerBus,
    onLeave: () -> Unit,
    onViewImages: (paths: List<String>, index: Int) -> Unit,
    onEditText: (path: String) -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenReader: (path: String) -> Unit,
    /** Shell-provided external open; the shell records the open in the last-opened registry. */
    onOpenExternal: (android.content.Context, String, String?) -> Boolean = { c, p, m -> openWithSystem(c, p, m) },
    pickMultiple: Boolean? = null,
    onPick: (List<String>) -> Unit = {}
) {
    val s by vm.state.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val snack = LocalSnack.current
    BackHandler { if (!vm.navigateUp()) onLeave() }

    val pinnedPaths by pinned.paths.collectAsStateWithLifecycle(emptyList())

    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val locationKey = when (val l = s.location) {
        is Location.Dir -> "d:${l.dir.absolutePath}"
        is Location.Archive -> "a:${l.file.absolutePath}::${l.inner}"
    }
    val useGrid = s.grid
    val restorePolicy = remember { ScrollRestorePolicy() }
    LaunchedEffect(locationKey, s.loading, s.items.size) {
        if (!restorePolicy.shouldRestore(locationKey, s.loading, s.items.size)) return@LaunchedEffect
        val saved = vm.scrollPositionOf(locationKey)
        if (saved != null) {
            if (useGrid) gridState.scrollToItem(saved) else listState.scrollToItem(saved)
        } else {
            listState.scrollToItem(0); gridState.scrollToItem(0)
        }
    }
    LaunchedEffect(locationKey, useGrid) {
        // Observe the scroll index continuously while the location is shown.
        // The old one-shot read captured a stale index while the list was still
        // loading; only persist a settled index for a loaded, non-empty list.
        snapshotFlow { firstVisibleIndex(listState, gridState, useGrid) }.collect { idx ->
            val cur = vm.state.value
            if (!cur.loading && cur.items.isNotEmpty()) {
                vm.rememberScrollPosition(locationKey, idx)
            }
        }
    }
    val scrolledDown by remember(useGrid) {
        derivedStateOf { firstVisibleIndex(listState, gridState, useGrid) > SCROLL_TOP_THRESHOLD }
    }
    val uiScope = rememberCoroutineScope()

    val shown = s.visible
    val loc = s.location
    val archiveFile = (loc as? Location.Archive)?.file
    val rootLabel = stringResource(R.string.ui_internal_storage)
    val canCreate = !s.selecting && s.query == null && s.clipboard == null &&
        (loc is Location.Dir || (loc is Location.Archive && s.archiveEditable))

    fun playFrom(item: FileItem) {
        val tracks = shown.filter { it.kind == FileKind.AUDIO }.mapNotNull { it.path }
        if (MusicPlaybackLauncher.start(ctx, tracks, tracks.indexOf(item.path).coerceAtLeast(0)))
            onOpenPlayer()
    }

    fun openAs(item: FileItem, kind: OpenAsKind) {
        val p = item.path ?: return
        when (kind) {
            OpenAsKind.TEXT -> onEditText(p)
            OpenAsKind.IMAGE -> onViewImages(listOf(p), 0)
            OpenAsKind.AUDIO -> { if (MusicPlaybackLauncher.start(ctx, listOf(p), 0)) onOpenPlayer() }
            OpenAsKind.VIDEO -> onOpenExternal(ctx, p, "video/*")
            OpenAsKind.OTHER -> onOpenExternal(ctx, p, "*/*")
        }
    }

    fun open(item: FileItem) {
        if (s.selecting) { vm.toggleSelect(item.id); return }
        val p = item.path
        if (pickMultiple != null && p != null && !item.isDir && !item.isArchiveEntry) {
            if (pickMultiple) vm.toggleSelect(item.id) else onPick(listOf(p))
            return
        }
        when {
            item.isDir && item.isArchiveEntry -> item.entry?.let { vm.openInner(it) }
            item.isArchiveEntry -> vm.openArchiveEntry(item)
            p == null -> Unit
            item.isDir -> vm.openDir(File(p))
            item.name.endsWith(".apk", ignoreCase = true) ->
                if (!installApk(ctx, p)) vm.notify(ctx.getString(R.string.ui_allow_installs))
            item.kind == FileKind.ARCHIVE && FileKinds.isExtractableArchive(item.name) -> vm.openArchive(File(p))
            item.kind == FileKind.IMAGE -> {
                val imgs = shown.filter { it.kind == FileKind.IMAGE }.mapNotNull { it.path }
                onViewImages(imgs, imgs.indexOf(item.path).coerceAtLeast(0))
            }
            item.kind == FileKind.AUDIO -> playFrom(item)
            item.kind == FileKind.TEXT || item.kind == FileKind.CODE -> onEditText(p)
            org.openfilemanager.reader.ReaderRouting.isBuiltInReader(item.name) -> onOpenReader(p)
            else -> onOpenExternal(ctx, p, null)
        }
    }

    OfmScaffold(
        topBar = {
            when {
                s.selecting -> UiOfmTopBar(
                    title = stringResource(R.string.ui_selected_count, s.selection.size),
                    containerColor = OfmTheme.colors.surfaceSelected,
                    navigationIcon = {
                        OfmIconButton(vm::clearSelection) {
                            OfmIcon(Icons.Outlined.Close, stringResource(R.string.ui_cancel))
                        }
                    },
                    actions = {
                        if (pickMultiple != null) OfmTextButton({
                            onPick(shown.filter { it.id in s.selection && !it.isDir }.mapNotNull { it.path })
                        }) { OfmText(stringResource(R.string.ui_pick_done)) }
                        OfmIconButton(vm::selectAll) {
                            OfmIcon(Icons.Outlined.SelectAll, stringResource(R.string.ui_select_all))
                        }
                    }
                )
                s.query != null -> SearchTopBar(s.query ?: "", vm::setQuery) { vm.setQuery(null) }
                else -> UiOfmTopBar(
                    title = BidiText.wrap(when (loc) {
                        is Location.Dir -> if (vm.rootOf(loc.dir) == loc.dir) {
                            // Inside the incoming staging sandbox the crumb root is the
                            // staging dir itself, not "internal storage".
                            if (vm.isJailed(loc.dir)) loc.dir.name else rootLabel
                        } else loc.dir.name
                        is Location.Archive -> loc.file.name
                    }),
                    navigationIcon = {
                        OfmIconButton({ if (!vm.navigateUp()) onLeave() }) {
                            OfmIcon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.ui_back))
                        }
                    },
                    actions = {
                        if (archiveFile != null && s.archiveEditable && s.archiveDirty) {
                            OfmIconButton({ vm.saveArchive() }) {
                                OfmIcon(Icons.Outlined.Save, stringResource(R.string.ui_save), tint = OfmTheme.colors.accent)
                            }
                        }
                        OfmIconButton({ vm.setQuery("") }) {
                            OfmIcon(Icons.Outlined.Search, stringResource(R.string.ui_search))
                        }
                        OfmIconButton(LocalOpenDrawer.current) {
                            OfmIcon(Icons.Outlined.Menu, stringResource(R.string.drawer_menu))
                        }
                    }
                )
            }
        },
        bottomBar = {
            when {
                pickMultiple != null -> Unit
                s.selecting && archiveFile != null && s.archiveEditable -> SelectionActionBar(
                    vm, shown, s.selection, allowRename = false
                )
                s.selecting && archiveFile != null -> ActionBar(
                    listOf(ActionBarItem(Icons.Outlined.Archive, stringResource(R.string.ui_extract_selected)) {
                        vm.extractHere(archiveFile, vm.selectedArchiveEntries())
                    })
                )
                s.selecting -> SelectionActionBar(vm, shown, s.selection, allowRename = true)
                s.clipboard != null && (loc is Location.Dir || (loc is Location.Archive && s.archiveEditable)) -> PasteBar(
                    count = s.clipboard?.paths?.size ?: 0, move = s.clipboard?.move ?: false,
                    onPaste = vm::paste, onCancel = vm::cancelClipboard
                )
                else -> MiniPlayer(playerBus, onOpenPlayer)
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (!s.selecting) Breadcrumbs(
                when (loc) {
                    is Location.Dir -> {
                        val crumbRoot = vm.rootOf(loc.dir)
                        val crumbRootLabel = if (vm.isJailed(loc.dir)) crumbRoot.name else rootLabel
                        // The jail (staging) root crumb is display-only: opening it
                        // would list every other import batch.
                        dirCrumbs(
                            loc.dir, crumbRoot, crumbRootLabel, vm::openDir,
                            rootClickable = !vm.isJailed(loc.dir)
                        )
                    }
                    is Location.Archive -> archiveCrumbs(loc.file, loc.inner, vm::openArchive, vm::openInner)
                }
            )
            val opProgress by opsCenter.progress.collectAsStateWithLifecycle()
            opProgress?.let { p ->
                OpsProgressStrip(p) { opsCenter.requestCancelQueue(); opsCenter.requestStopOp(p.opId) }
            }
            if (s.saving) OfmLinearProgress(progress = null, modifier = Modifier.fillMaxWidth().padding(horizontal = Dim.Gutter))
            if (archiveFile != null && !s.selecting) {
                when {
                    s.archiveDirty -> Row(Modifier.fillMaxWidth().padding(start = Dim.Gutter, end = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
                        OfmText(
                            stringResource(R.string.ui_unsaved), style = OfmTheme.typography.body,
                            color = OfmTheme.colors.accent, modifier = Modifier.weight(1f)
                        )
                        OfmTextButton({ vm.saveArchive() }) { OfmText(stringResource(R.string.ui_save)) }
                    }
                    !s.archiveEditable && !s.loading -> NoticeLine(
                        stringResource(R.string.ui_archive_readonly), OfmTheme.colors.textSecondary
                    )
                }
                Row(
                    Modifier.fillMaxWidth().background(OfmTheme.colors.surfaceRaised).padding(horizontal = Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OfmTextButton({ vm.extractHere(archiveFile, null) }) {
                        OfmIcon(Icons.Outlined.Unarchive, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(Spacing.xs))
                        OfmText(stringResource(R.string.ui_extract_all))
                    }
                    if (s.archiveDirty) OfmTextButton({ vm.openDialog(BrowserDialog.ConfirmDiscard) }) {
                        OfmText(stringResource(R.string.ui_discard_changes), color = OfmTheme.colors.danger)
                    }
                }
                OfmDivider(color = OfmTheme.colors.borderDecorative)
            }
            Row(
                Modifier.fillMaxWidth().padding(start = Dim.Gutter, end = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OfmText(
                    stringResource(R.string.ui_items_count, shown.size), style = OfmTheme.typography.body,
                    color = OfmTheme.colors.textSecondary, modifier = Modifier.weight(1f)
                )
                if (canCreate) OfmIconButton({ vm.openDialog(BrowserDialog.Create) }, Modifier.size(Dim.TouchTarget).semantics { role = Role.Button }) {
                    OfmIcon(Icons.Outlined.Add, stringResource(R.string.ui_create_new))
                }
                OfmIconButton({ vm.openDialog(BrowserDialog.Sort) }, Modifier.size(Dim.TouchTarget).semantics { role = Role.Button }) {
                    OfmIcon(Icons.AutoMirrored.Outlined.Sort, stringResource(R.string.ui_sort_by))
                }
            }
            if (s.searchBusy) OfmLinearProgress(
                progress = null,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Dim.Gutter),
                trackColor = OfmTheme.colors.surfaceRaised
            )
            if (s.searchTruncated) {
                NoticeLine(stringResource(R.string.ui_search_truncated), OfmTheme.colors.textSecondary)
            }
            if (s.searchErrors > 0) {
                NoticeLine(stringResource(R.string.ui_search_errors, s.searchErrors), OfmTheme.colors.textSecondary)
            }
            if (s.archiveTruncated) NoticeLine(stringResource(R.string.ui_archive_truncated), OfmTheme.colors.danger)
            if (s.dirTruncated) NoticeLine(stringResource(R.string.ui_dir_truncated), OfmTheme.colors.textSecondary)
            Box(Modifier.weight(1f).fillMaxWidth()) {
            OfmPullToRefresh(
                isRefreshing = refreshing || (s.loading && s.items.isNotEmpty()),
                onRefresh = { vm.pullRefresh() },
                modifier = Modifier.fillMaxSize()
            ) {
                when {
                    s.loading && s.items.isEmpty() -> OfmCircularProgress(Modifier.align(Alignment.Center))
                    shown.isEmpty() -> EmptyState(
                        if (s.query.isNullOrBlank()) Icons.Outlined.FolderOpen else Icons.Outlined.SearchOff,
                        stringResource(if (s.query.isNullOrBlank()) R.string.ui_empty_folder else R.string.ui_no_results),
                        Modifier.align(Alignment.Center)
                    )
                    s.grid -> LazyVerticalGrid(
                        GridCells.Adaptive(Dim.GridCell), state = gridState, contentPadding = PaddingValues(
                            start = Dim.Gutter, end = Dim.Gutter, top = Spacing.sm, bottom = Spacing.lg
                        ),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(shown, key = { it.id }) { item ->
                            FileGridCell(item, item.id in s.selection, { open(item) }, { vm.longSelect(item.id) }, Modifier.animateItem())
                        }
                    }
                    else -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Spacing.lg)) {
                        items(shown.size, key = { shown[it].id }) { i ->
                            val item = shown[i]
                            FileRow(
                                item, item.id in s.selection, s.selecting,
                                onClick = { open(item) }, onLongClick = { vm.longSelect(item.id) },
                                onMore = { },
                                showMore = false,
                                modifier = Modifier.animateItem()
                            )
                        }
                    }
                }
            }
            ScrollToTopButton(
                visible = scrolledDown && !s.selecting,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = Dim.Gutter, bottom = Spacing.lg)
            ) {
                uiScope.launch {
                    if (s.grid) gridState.animateScrollToItem(0) else listState.animateScrollToItem(0)
                }
            }
            }
        }
    }

    when (val dlg = s.dialog) {
        is BrowserDialog.Sort -> SortSheet(s.sort, vm::setSort) { vm.closeDialog() }
        is BrowserDialog.Create -> ActionSheet(
            stringResource(R.string.ui_create_new),
            listOf(
                SheetAction(Icons.AutoMirrored.Outlined.NoteAdd, stringResource(R.string.ui_new_file)) { vm.openDialog(BrowserDialog.Name(R.string.ui_new_file)) },
                SheetAction(Icons.Outlined.CreateNewFolder, stringResource(R.string.ui_new_folder)) { vm.openDialog(BrowserDialog.Name(R.string.ui_new_folder)) }
            )
        ) { vm.closeDialog() }
        is BrowserDialog.SelectionMore -> ActionSheet(
            shown.singleOrNull { it.id in s.selection }?.let { BidiText.wrap(it.name) }
                ?: stringResource(R.string.ui_selected_count, s.selection.size),
            buildList {
                val chosen = shown.filter { it.id in s.selection }
                val single = chosen.singleOrNull()
                val detailPaths = chosen.filter { !it.isArchiveEntry }.mapNotNull { it.path }
                if (detailPaths.isNotEmpty()) {
                    add(SheetAction(Icons.Outlined.Info, stringResource(R.string.ui_details)) { vm.openDialog(BrowserDialog.Details(detailPaths)) })
                }
                if (archiveFile == null) {
                    val sharePaths = chosen.filter { !it.isDir }.mapNotNull { it.path }
                    if (sharePaths.isNotEmpty()) {
                        add(SheetAction(Icons.Outlined.Share, stringResource(R.string.ui_share)) { shareFiles(ctx, sharePaths) })
                    }
                } else if (single != null && (!single.isArchiveEntry || s.archiveEditable)) {
                    add(SheetAction(Icons.Outlined.Edit, stringResource(R.string.ui_rename)) { vm.openDialog(BrowserDialog.Name(R.string.ui_rename, single.name, single)) })
                } else if (chosen.size > 1 && s.archiveEditable) {
                    add(SheetAction(Icons.Outlined.DriveFileRenameOutline, stringResource(R.string.ui_bulk_rename)) { vm.openDialog(BrowserDialog.BulkRename) })
                }
                val onlyArchives = chosen.isNotEmpty() && chosen.all { !it.isDir && it.kind == FileKind.ARCHIVE }
                if (archiveFile == null && !onlyArchives) add(SheetAction(Icons.Outlined.FolderZip, stringResource(R.string.ui_compress)) { vm.openDialog(BrowserDialog.Name(R.string.ui_compress, vm.defaultArchiveName(), compress = true)) })
                if (archiveFile != null) add(SheetAction(Icons.Outlined.Archive, stringResource(R.string.ui_extract_selected)) { vm.extractHere(archiveFile, vm.selectedArchiveEntries()) })
                val singlePath = single?.path
                if (single != null && singlePath != null && !single.isArchiveEntry) {
                    if (single.isDir) {
                        val isPinned = singlePath in pinnedPaths
                        add(SheetAction(Icons.Outlined.PushPin, stringResource(if (isPinned) R.string.drawer_unpin else R.string.drawer_pin)) {
                            if (isPinned) pinned.unpin(singlePath)
                            else { pinned.pin(singlePath); vm.notify(ctx.getString(R.string.drawer_pinned_done)) }
                            vm.clearSelection()
                        })
                    }
                    if (single.kind == FileKind.ARCHIVE && FileKinds.isExtractableArchive(single.name)) add(SheetAction(Icons.Outlined.Archive, stringResource(R.string.ui_extract_here)) { vm.extractHere(File(singlePath), null); vm.clearSelection() })
                }
                if (single != null && singlePath != null && !single.isDir && !single.isArchiveEntry) {
                    add(SheetAction(Icons.AutoMirrored.Outlined.OpenInNew, stringResource(R.string.ui_open_with)) {
                        onOpenExternal(ctx, singlePath, null)
                    })
                    add(SheetAction(Icons.AutoMirrored.Outlined.InsertDriveFile, stringResource(R.string.ui_open_as)) { vm.openDialog(BrowserDialog.OpenAs(single)) })
                }
            }
        ) { vm.closeDialog() }
        is BrowserDialog.OpenAs -> ActionSheet(
            stringResource(R.string.ui_open_as),
            listOf(
                SheetAction(Icons.AutoMirrored.Outlined.TextSnippet, stringResource(R.string.ui_as_text)) { openAs(dlg.item, OpenAsKind.TEXT); vm.closeDialog() },
                SheetAction(Icons.Outlined.Image, stringResource(R.string.ui_as_image)) { openAs(dlg.item, OpenAsKind.IMAGE); vm.closeDialog() },
                SheetAction(Icons.Outlined.AudioFile, stringResource(R.string.ui_as_audio)) { openAs(dlg.item, OpenAsKind.AUDIO); vm.closeDialog() },
                SheetAction(Icons.Outlined.VideoFile, stringResource(R.string.ui_as_video)) { openAs(dlg.item, OpenAsKind.VIDEO); vm.closeDialog() },
                SheetAction(Icons.AutoMirrored.Outlined.InsertDriveFile, stringResource(R.string.ui_as_other)) { openAs(dlg.item, OpenAsKind.OTHER); vm.closeDialog() }
            )
        ) { vm.closeDialog() }
        is BrowserDialog.Details -> FileDetailsDialog(dlg.paths) { vm.closeDialog() }
        is BrowserDialog.BulkRename -> if (s.selection.size > 1) BulkRenameDialog(vm, { spec -> vm.closeDialog(); vm.bulkRename(spec) }) { vm.closeDialog() }

        is BrowserDialog.Name -> {
            val creatingFolder = dlg.titleKey == R.string.ui_new_folder
            NameDialog(
                title = stringResource(dlg.titleKey),
                initial = dlg.initial,
                strictFat = s.location is Location.Dir,
                onConfirm = { name ->
                    when {
                        dlg.compress -> vm.compressSelection(name)
                        dlg.renameItem != null -> { vm.rename(dlg.renameItem, name); vm.clearSelection() }
                        else -> vm.createItem(name, folder = creatingFolder)
                    }
                    vm.closeDialog()
                },
                onDismiss = { vm.closeDialog(); if (dlg.compress) vm.clearSelection() }
            )
        }
        is BrowserDialog.ConfirmDelete -> OfmDialog(
            title = stringResource(R.string.ui_delete_title, s.selection.size),
            onDismiss = { vm.closeDialog() },
            text = {
                DialogMessage(
                    stringResource(
                        if (archiveFile != null) R.string.ui_delete_body_archive else R.string.ui_delete_body
                    )
                )
            },
            confirm = DialogAction(stringResource(R.string.ui_delete), { vm.closeDialog(); vm.deleteSelection() }, destructive = true),
            dismiss = DialogAction(stringResource(R.string.ui_cancel), { vm.closeDialog() })
        )
        is BrowserDialog.ConfirmDiscard -> OfmDialog(
            title = stringResource(R.string.ui_discard_changes),
            onDismiss = { vm.closeDialog() },
            text = { DialogMessage(stringResource(R.string.ui_discard_archive_body)) },
            confirm = DialogAction(stringResource(R.string.ui_discard), { vm.closeDialog(); vm.discardArchiveChanges() }, destructive = true),
            dismiss = DialogAction(stringResource(R.string.ui_cancel), { vm.closeDialog() })
        )
        null -> Unit
    }

    if (s.askSave) OfmDialog(
        title = stringResource(R.string.ui_save_changes_title),
        onDismiss = { vm.cancelAskSave() },
        text = { DialogMessage(stringResource(R.string.ui_save_changes_body)) },
        neutral = DialogAction(stringResource(R.string.ui_cancel), { vm.cancelAskSave() }),
        dismiss = DialogAction(stringResource(R.string.ui_dont_save), { vm.discardArchiveChanges() }, destructive = true),
        confirm = DialogAction(stringResource(R.string.ui_save), { vm.saveArchive() })
    )
}

/** Search mode top bar: back icon plus the inline search field. */
@Composable
private fun SearchTopBar(query: String, onQueryChange: (String) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(OfmTheme.colors.canvas)) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = Dim.TopBarHeight).padding(end = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OfmIconButton(onBack) {
                OfmIcon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.ui_back))
            }
            Box(Modifier.weight(1f)) { SearchField(query, onQueryChange) }
        }
        LightHairline()
    }
}

/** First visible index of the active list mode. */
private fun firstVisibleIndex(
    listState: LazyListState,
    gridState: LazyGridState,
    useGrid: Boolean
): Int = rememberedScrollIndex(
    listIndex = { listState.firstVisibleItemIndex },
    gridIndex = { gridState.firstVisibleItemIndex },
    useGrid = useGrid
)

/** Floating "back to top" button shown after the list scrolls down. */
@Composable
private fun ScrollToTopButton(visible: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    AnimatedVisibility(visible = visible, modifier = modifier) {
        OfmIconButton(onClick = onClick, variant = OfmIconButtonVariant.Raised) {
            OfmIcon(Icons.Outlined.KeyboardArrowUp, stringResource(R.string.ui_scroll_top))
        }
    }
}

/** Small, secondary one-line notice shown under the header. */
@Composable
private fun NoticeLine(text: String, color: Color) {
    OfmText(
        text,
        style = OfmTheme.typography.body,
        color = color,
        modifier = Modifier.padding(horizontal = Dim.Gutter, vertical = Spacing.xs)
    )
}

/** Selection bottom bar shared by the folder and editable-archive modes. */
@Composable
private fun SelectionActionBar(
    vm: BrowserViewModel,
    shown: List<FileItem>,
    selection: Set<String>,
    allowRename: Boolean
) {
    ActionBar(
        buildList {
            add(ActionBarItem(Icons.Outlined.ContentCopy, stringResource(R.string.ui_copy)) {
                vm.copySelection(false)
            })
            add(ActionBarItem(Icons.AutoMirrored.Outlined.DriveFileMove, stringResource(R.string.ui_move)) {
                vm.copySelection(true)
            })
            if (allowRename) add(ActionBarItem(Icons.Outlined.Edit, stringResource(R.string.ui_rename)) {
                val chosen = shown.filter { it.id in selection }
                val single = chosen.singleOrNull()
                if (single != null) {
                    vm.openDialog(BrowserDialog.Name(R.string.ui_rename, single.name, single))
                } else if (chosen.size > 1) {
                    vm.openDialog(BrowserDialog.BulkRename)
                }
            })
            add(ActionBarItem(Icons.Outlined.Delete, stringResource(R.string.ui_delete), destructive = true) {
                vm.openDialog(BrowserDialog.ConfirmDelete)
            })
            add(ActionBarItem(Icons.Outlined.MoreVert, stringResource(R.string.ui_more)) {
                vm.openDialog(BrowserDialog.SelectionMore)
            })
        }
    )
}
/**
 * Pure scroll-snapshot rule (top-level for JVM tests): ALWAYS returns the
 * current first visible index, including 0. The old `.takeIf { it > 0 }`
 * left a stale non-zero entry in scrollPositions when the user scrolled
 * back to the top of a folder.
 */
internal fun rememberedScrollIndex(
    listIndex: () -> Int,
    gridIndex: () -> Int,
    useGrid: Boolean
): Int = if (useGrid) gridIndex() else listIndex()

/** Below this index the list counts as scrolled to the top. */
private const val SCROLL_TOP_THRESHOLD = 24

internal class ScrollRestorePolicy {
    private var lastRestoredKey: String? = null

    fun shouldRestore(locationKey: String, loading: Boolean, itemCount: Int): Boolean {
        if (locationKey == lastRestoredKey) return false
        if (loading || itemCount == 0) return false
        lastRestoredKey = locationKey
        return true
    }
}
