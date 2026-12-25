package org.openfilemanager.app.ui.feature.imageviewer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.openfilemanager.ui.components.OfmCircularProgress
import org.openfilemanager.ui.components.DialogMessage
import org.openfilemanager.ui.uiStartAlign
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Share
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.core.view.WindowCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import org.openfilemanager.app.R
import org.openfilemanager.app.ops.FileOperationService
import org.openfilemanager.app.platform.FileLocations
import org.openfilemanager.app.platform.openLocationWithSystem
import org.openfilemanager.app.platform.shareLocations
import org.openfilemanager.app.ui.components.FileDetailsDialog
import org.openfilemanager.imageedit.model.isEditableImage
import org.openfilemanager.ops.OpRequest
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.common.LocalSnack
import org.openfilemanager.ui.components.ActionSheet
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.SheetAction
import org.openfilemanager.ui.theme.OfmContentColors
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

@Composable
fun ImageViewerScreen(
    paths: List<String>,
    startIndex: Int,
    onBack: () -> Unit,
    onEdit: ((path: String, page: Int) -> Unit)? = null,
    /** Shell-provided external open; the shell records the open in the last-opened registry. */
    onOpenExternal: (android.content.Context, String) -> Boolean = { c, p -> openLocationWithSystem(c, p) }
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    if (paths.isEmpty()) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val pager = rememberPagerState(initialPage = startIndex.coerceIn(0, (paths.size - 1).coerceAtLeast(0))) { paths.size }
    var chrome by remember { mutableStateOf(true) }
    var showMenu by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val snack = LocalSnack.current
    BackHandler(onBack = onBack)
    val view = LocalView.current
    DisposableEffect(view) {
        var c: android.content.Context? = view.context
        while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
        val window = (c as? android.app.Activity)?.window
        val ctl = window?.let { WindowCompat.getInsetsController(it, view) }
        val prevStatus = ctl?.isAppearanceLightStatusBars
        val prevNav = ctl?.isAppearanceLightNavigationBars
        ctl?.isAppearanceLightStatusBars = false
        ctl?.isAppearanceLightNavigationBars = false
        onDispose {
            prevStatus?.let { ctl?.isAppearanceLightStatusBars = it }
            prevNav?.let { ctl?.isAppearanceLightNavigationBars = it }
        }
    }
    ImmersiveWithChrome(chrome)
    val current = paths[pager.currentPage.coerceIn(0, paths.lastIndex)]
    val currentName = FileLocations.displayName(current)
    // Only a provable local file can be deleted or opened in the path-based
    // image editor; provider URIs stay readable/shareable.
    val currentFile = FileLocations.fileOf(current)

    Box(Modifier.fillMaxSize().background(OfmContentColors.MediaBackground)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { "$it:${paths[it]}" }) { page ->
            ZoomableImage(paths[page], isCurrent = pager.currentPage == page, onTap = { chrome = !chrome })
        }
        AnimatedVisibility(chrome, Modifier.align(Alignment.TopStart)) {
            Row(
                Modifier.fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(OfmContentColors.MediaBackground.copy(alpha = 0.75f), Color.Transparent)
                        )
                    )
                    .statusBarsPadding().padding(horizontal = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OfmIconButton(onBack) { OfmIcon(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    stringResource(R.string.ui_back),
                    tint = OfmContentColors.OnMedia
                ) }
                OfmText(
                    BidiText.wrap(currentName), color = OfmContentColors.OnMedia, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = uiStartAlign(),
                    modifier = Modifier.weight(1f)
                )
                OfmText(
                    "\u2066${pager.currentPage + 1} / ${paths.size}\u2069",
                    style = OfmTheme.typography.mono,
                    color = OfmContentColors.OnMedia.copy(alpha = 0.8f)
                )
                OfmIconButton({ shareLocations(ctx, listOf(current)) }) {
                    OfmIcon(Icons.Outlined.Share, stringResource(R.string.ui_share), tint = OfmContentColors.OnMedia)
                }
                OfmIconButton({ showMenu = true }) {
                    OfmIcon(Icons.Outlined.MoreVert, stringResource(R.string.ui_more), tint = OfmContentColors.OnMedia)
                }
            }
        }
        AnimatedVisibility(chrome, Modifier.align(Alignment.BottomCenter)) {
            val edit = onEdit?.takeIf { currentFile != null && isEditableImage(currentName) }
            QuickActions(
                onShare = { shareLocations(ctx, listOf(current)) },
                onEdit = edit?.let { open -> { open(current, pager.currentPage) } },
                onInfo = { showDetails = true },
                onDelete = currentFile?.let { { confirmDelete = true } }
            )
        }
        if (showMenu) ActionSheet(
            BidiText.wrap(currentName),
            buildList {
                add(SheetAction(Icons.AutoMirrored.Outlined.OpenInNew, stringResource(R.string.ui_open_with)) {
                    onOpenExternal(ctx, current)
                })
                add(SheetAction(Icons.Outlined.Info, stringResource(R.string.ui_details)) { showDetails = true })
                if (onEdit != null && currentFile != null && isEditableImage(currentName)) {
                    add(
                        SheetAction(Icons.Outlined.AutoFixHigh, stringResource(R.string.ie_edit_image)) {
                            onEdit(current, pager.currentPage)
                        }
                    )
                }
                if (currentFile != null) {
                    add(SheetAction(Icons.Outlined.Delete, stringResource(R.string.ui_delete), destructive = true, dividerBefore = true) {
                        confirmDelete = true
                    })
                }
            }
        ) { showMenu = false }
        if (confirmDelete && currentFile != null) OfmDialog(
            title = stringResource(R.string.ui_delete),
            onDismiss = { confirmDelete = false },
            text = { DialogMessage(BidiText.wrap(currentName) + "\n" + stringResource(R.string.ui_delete_body)) },
            confirm = DialogAction(stringResource(R.string.ui_delete), {
                confirmDelete = false
                scope.launch {
                    val queued = FileOperationService.enqueueOnIo(ctx, OpRequest.Delete(listOf(currentFile.toPath())))
                    if (queued) {
                        onBack()
                    } else {
                        snack.show(ctx.getString(R.string.ui_op_queue_failed), org.openfilemanager.ui.components.SnackKind.ERROR)
                    }
                }
            }, destructive = true),
            dismiss = DialogAction(stringResource(R.string.ui_cancel), { confirmDelete = false })
        )
        if (showDetails) FileDetailsDialog(listOf(current)) { showDetails = false }
    }
}

/** Hides the system bars together with the viewer chrome and always brings them back on leave. */
@Composable
private fun ImmersiveWithChrome(chrome: Boolean) {
    val view = LocalView.current
    val controller = remember(view) {
        var c: android.content.Context? = view.context
        while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
        (c as? android.app.Activity)?.window?.let { WindowCompat.getInsetsController(it, view) }
    }
    LaunchedEffect(controller, chrome) {
        val bars = WindowInsetsCompat.Type.systemBars()
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (chrome) controller?.show(bars) else controller?.hide(bars)
    }
    DisposableEffect(controller) {
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

@Composable
private fun QuickActions(onShare: () -> Unit, onEdit: (() -> Unit)?, onInfo: () -> Unit, onDelete: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(Color.Transparent, OfmContentColors.MediaBackground.copy(alpha = 0.75f))
                )
            )
            .navigationBarsPadding().padding(vertical = Spacing.xs),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        QuickAction(Icons.Outlined.Share, R.string.ui_share, onShare)
        onEdit?.let { QuickAction(Icons.Outlined.AutoFixHigh, R.string.ie_edit_image, it) }
        QuickAction(Icons.Outlined.Info, R.string.ui_details, onInfo)
        onDelete?.let { QuickAction(Icons.Outlined.Delete, R.string.ui_delete, it) }
    }
}

@Composable
private fun QuickAction(icon: ImageVector, label: Int, onClick: () -> Unit) {
    OfmIconButton(onClick) { OfmIcon(icon, stringResource(label), tint = OfmContentColors.OnMedia) }
}

@Composable
private fun ZoomableImage(path: String, isCurrent: Boolean, onTap: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var loading by remember(path) { mutableStateOf(true) }
    var failed by remember(path) { mutableStateOf(false) }
    // The neighbouring page stays composed, so a zoom has to be dropped explicitly.
    LaunchedEffect(isCurrent) {
        if (!isCurrent) {
            scale = 1f
            offset = Offset.Zero
        }
    }
    val tState = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 6f)
        val maxX = box.width * (scale - 1f) / 2f
        val maxY = box.height * (scale - 1f) / 2f
        offset = if (scale <= 1f) Offset.Zero else Offset(
            (offset.x + pan.x).coerceIn(-maxX, maxX), (offset.y + pan.y).coerceIn(-maxY, maxY)
        )
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AsyncImage(
            model = FileLocations.coilModel(path), contentDescription = FileLocations.displayName(path),
            contentScale = ContentScale.Fit,
            onSuccess = { loading = false },
            onError = {
                loading = false
                failed = true
            },
            modifier = Modifier.fillMaxSize().onSizeChanged { box = it }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { onTap() },
                        onDoubleTap = { if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f }
                    )
                }
                .transformable(tState, canPan = { scale > 1f })
                .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }
        )
        if (loading) OfmCircularProgress()
        if (failed) OfmText(stringResource(R.string.ui_image_load_failed), color = OfmContentColors.OnMedia)
    }
}
