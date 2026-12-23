package org.openfilemanager.app.ui.feature.imageviewer

import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Share
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import org.openfilemanager.app.ops.FileOperationService
import org.openfilemanager.ops.OpRequest
import org.openfilemanager.app.ui.components.FileDetailsDialog
import org.openfilemanager.app.platform.FileLocations
import org.openfilemanager.app.platform.openLocationWithSystem
import org.openfilemanager.imageedit.model.isEditableImage
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import coil.compose.AsyncImage
import org.openfilemanager.app.R
import org.openfilemanager.app.platform.shareLocations
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.common.LocalSnack
import org.openfilemanager.ui.components.ActionSheet
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.SheetAction
import org.openfilemanager.ui.components.show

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
    val current = paths[pager.currentPage.coerceIn(0, paths.lastIndex)]
    val currentName = FileLocations.displayName(current)
    // Only a provable local file can be deleted or opened in the path-based
    // image editor; provider URIs stay readable/shareable.
    val currentFile = FileLocations.fileOf(current)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { "$it:${paths[it]}" }) { page ->
            ZoomableImage(paths[page], onTap = { chrome = !chrome })
        }
        AnimatedVisibility(chrome, Modifier.align(Alignment.TopStart)) {
            Row(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent)))
                    .statusBarsPadding().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.ui_back), tint = Color.White) }
                Text(
                    BidiText.wrap(currentName), color = Color.White, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
                Text("\u2066${pager.currentPage + 1} / ${paths.size}\u2069", color = Color.White.copy(alpha = 0.8f))
                IconButton({ shareLocations(ctx, listOf(current)) }) {
                    Icon(Icons.Outlined.Share, stringResource(R.string.ui_share), tint = Color.White)
                }
                IconButton({ showMenu = true }) {
                    Icon(Icons.Outlined.MoreVert, stringResource(R.string.ui_more), tint = Color.White)
                }
            }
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
            text = { Text(BidiText.wrap(currentName) + "\n" + stringResource(R.string.ui_delete_body)) },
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

@Composable
private fun ZoomableImage(path: String, onTap: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val tState = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 6f)
        val maxX = box.width * (scale - 1f) / 2f
        val maxY = box.height * (scale - 1f) / 2f
        offset = if (scale <= 1f) Offset.Zero else Offset(
            (offset.x + pan.x).coerceIn(-maxX, maxX), (offset.y + pan.y).coerceIn(-maxY, maxY)
        )
    }
    AsyncImage(
        model = FileLocations.coilModel(path), contentDescription = FileLocations.displayName(path), contentScale = ContentScale.Fit,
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
}
