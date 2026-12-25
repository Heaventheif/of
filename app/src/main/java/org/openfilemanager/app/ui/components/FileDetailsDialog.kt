package org.openfilemanager.app.ui.components

import kotlinx.coroutines.delay
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import org.openfilemanager.ui.uiStartAlign
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.withContext
import org.openfilemanager.app.R
import org.openfilemanager.app.platform.FileEntry
import org.openfilemanager.app.platform.FileLocations
import org.openfilemanager.app.platform.properties
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import java.io.File
import java.text.DateFormat
import java.util.Date

private sealed interface DetailsModel {    data object Loading : DetailsModel
    data class Single(
        val name: String,
        /** Provable filesystem path, or null for provider-backed files. */
        val fullPath: String?,
        /** Original provider URI when the file came from another app. */
        val sourceUri: String?,
        /** Staged working copy in the cache, never presented as the original path. */
        val cachePath: String?,
        val parent: String?,
        val type: String,
        val isDir: Boolean,
        val sizeBytes: Long,
        // True only when the whole tree was measured; a partial measurement
        // is presented as approximate in the UI, never as an exact size.
        val sizeComplete: Boolean,
        val modified: Long?,
        val createdAt: Long?,
        val dims: String?,
        val durationMs: Long?,
        val canRead: Boolean,
        val canWrite: Boolean,
        // Exact count, "50,000+" (CONFIRMED extra entries), or "≥ n" when
        // iteration failed and only a lower bound is known; null when the
        // directory is inaccessible or the count is unknown.
        val children: String?
    ) : DetailsModel
    data class Multi(val count: Int, val totalBytes: Long, val sizeComplete: Boolean, val locations: List<String>) : DetailsModel
    data object Missing : DetailsModel
}

private fun load(locations: List<String>, ctx: Context, coroutineContext: kotlin.coroutines.CoroutineContext): DetailsModel {
    val singles = locations.mapNotNull { loadOne(it, ctx, coroutineContext) }
    if (singles.isEmpty()) return DetailsModel.Missing
    if (singles.size == 1) return singles.single()
    var total = 0L
    var complete = true
    for (single in singles) {
        total = saturatingAdd(total, single.sizeBytes)
        complete = complete && single.sizeComplete
    }
    return DetailsModel.Multi(
        singles.size,
        total,
        complete,
        singles.map { it.sourceUri ?: it.fullPath ?: it.cachePath ?: it.name }
    )
}

private fun loadOne(
    location: String,
    ctx: Context,
    coroutineContext: kotlin.coroutines.CoroutineContext
): DetailsModel.Single? {
    val file = FileLocations.fileOf(location)
    if (file != null) return loadLocal(file, coroutineContext)
    val source = FileLocations.source(ctx, location)
    val size = runCatching { source.sizeBytes() }.getOrNull()
    return DetailsModel.Single(
        name = source.displayName,
        fullPath = null,
        sourceUri = source.sourceUri,
        cachePath = org.openfilemanager.app.platform.IncomingFiles.stagedCopyFor(location),
        parent = null,
        type = source.mimeType ?: "application/octet-stream",
        isDir = false,
        sizeBytes = size ?: 0L,
        sizeComplete = size != null,
        modified = runCatching { source.lastModified() }.getOrNull(),
        createdAt = null,
        dims = null,
        durationMs = null,
        canRead = source.canRead(),
        canWrite = source.canWrite(),
        children = null
    )
}

private fun loadLocal(f: File, ctx: kotlin.coroutines.CoroutineContext): DetailsModel.Single? {
    if (!f.exists()) return null
    val entry = FileEntry(f.name, f.isDirectory, if (f.isDirectory) 0L else f.length(), f.lastModified(), f.toPath())
    val p = entry.properties()
    val size: Long
    val sizeComplete: Boolean
    if (f.isDirectory) {
        val r = treeSizeResultOf(f, TREE_SIZE_BUDGET, ctx)
        size = r.bytes
        sizeComplete = r.complete
    } else {
        size = f.length()
        sizeComplete = true
    }
    val children = if (f.isDirectory) {
        countChildren(f, ctx)?.let { cc ->
            when (cc.kind) {
                ChildCount.Kind.EXACT -> "%,d".format(cc.count)
                ChildCount.Kind.TRUNCATED -> "%,d+".format(cc.count) // confirmed extra entries
                ChildCount.Kind.IO_ERROR -> "≥ %,d".format(cc.count) // lower bound only, unknown total
            }
        }
    } else null
    val sourceUri = org.openfilemanager.app.platform.IncomingFiles.sourceUriFor(f.absolutePath)
    return DetailsModel.Single(
        name = f.name,
        fullPath = if (sourceUri == null) f.absolutePath else null,
        sourceUri = sourceUri,
        cachePath = if (sourceUri == null) null else f.absolutePath,
        parent = if (sourceUri == null) f.parent ?: "" else null,
        type = p.type,
        isDir = f.isDirectory,
        sizeBytes = size,
        sizeComplete = sizeComplete,
        modified = p.modified.takeIf { it > 0L },
        createdAt = p.createdAt,
        dims = if (p.imageWidth != null && p.imageHeight != null) "${p.imageWidth} × ${p.imageHeight}" else null,
        durationMs = p.durationMs,
        canRead = p.canRead,
        canWrite = p.canWrite,
        children = children
    )
}

private const val COPY_FEEDBACK_MS = 1500L

private fun copyToClipboard(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("path", text))
}

private fun formatDuration(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

@Composable
private fun DetailRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth()) {
        OfmText(label, style = OfmTheme.typography.label, color = OfmTheme.colors.textSecondary)
        SelectionContainer {
            OfmText(
                BidiText.wrap(value), style = OfmTheme.typography.body,
                textAlign = uiStartAlign(), modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
fun FileDetailsDialog(paths: List<String>, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val model by produceState<DetailsModel>(DetailsModel.Loading, paths) {
        // Cancellation-safe: CancellationException is rethrown so the state
        // production unwinds cleanly; only ordinary file-system errors fall
        // back to the Missing model, as before.
        value = withContext(AppDispatchers.io) {
            try {
                load(paths, ctx, kotlinx.coroutines.currentCoroutineContext())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                DetailsModel.Missing
            }
        }
    }
    val dateFmt = remember { DateFormat.getDateTimeInstance() }

    var copied by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(copied) {
        if (copied != null) {
            delay(COPY_FEEDBACK_MS)
            copied = null
        }
    }

    val snapshot = model
    val copyText = when (snapshot) {
        is DetailsModel.Single -> snapshot.sourceUri ?: snapshot.fullPath ?: snapshot.cachePath
        is DetailsModel.Multi -> snapshot.locations.joinToString("\n")
        else -> null
    }
    val fromSource = snapshot is DetailsModel.Single && snapshot.sourceUri != null
    val copyLabel = stringResource(if (fromSource) R.string.ui_copy_source else R.string.ui_copy_path)
    val title = when (snapshot) {
        is DetailsModel.Single -> BidiText.wrap(snapshot.name)
        is DetailsModel.Multi -> stringResource(R.string.ui_selected_count, snapshot.count)
        else -> stringResource(R.string.ui_details)
    }

    OfmDialog(
        title = title,
        onDismiss = onDismiss,
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.md)
            ) {
                // Inline confirmation: the app snackbar would be hidden behind this dialog window.
                copied?.let {
                    OfmText(
                        it, style = OfmTheme.typography.supporting, color = OfmTheme.colors.success,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                when (val m = model) {
                    DetailsModel.Loading -> OfmText("…")
                    DetailsModel.Missing -> OfmText(stringResource(R.string.ui_detail_unavailable))
                    is DetailsModel.Single -> {
                        m.sourceUri?.let { DetailRow(stringResource(R.string.ui_detail_source_uri), it) }
                        m.fullPath?.let { DetailRow(stringResource(R.string.ui_detail_full_path), it) }
                        if (m.sourceUri != null && m.fullPath == null) {
                            DetailRow(
                                stringResource(R.string.ui_detail_full_path),
                                stringResource(R.string.ui_detail_path_unavailable)
                            )
                        }
                        m.cachePath?.let { DetailRow(stringResource(R.string.ui_detail_cache_copy), it) }
                        m.parent?.takeIf { it.isNotBlank() }?.let { DetailRow(stringResource(R.string.ui_detail_path), it) }
                        DetailRow(stringResource(R.string.ui_detail_type), m.type)
                        DetailRow(
                            stringResource(if (m.isDir) R.string.ui_detail_total_size else R.string.ui_detail_size),
                            // Incomplete measurement (budget/I-O): "≥ …" — a partial
                            // total is never presented as an exact directory size.
                            (if (!m.sizeComplete) "≥ " else "") +
                                Formatter.formatFileSize(ctx, m.sizeBytes) + " (" + "%,d".format(m.sizeBytes) + " B)"
                        )
                        m.children?.let { DetailRow(stringResource(R.string.ui_detail_items), it) }
                        m.dims?.let { DetailRow(stringResource(R.string.ui_detail_dims), "\u2066$it\u2069") }
                        m.durationMs?.let { DetailRow(stringResource(R.string.ui_detail_duration), formatDuration(it)) }
                        m.modified?.let { DetailRow(stringResource(R.string.ui_detail_date), dateFmt.format(Date(it))) }
                        m.createdAt?.let { DetailRow(stringResource(R.string.ui_detail_created), dateFmt.format(Date(it))) }
                        DetailRow(
                            stringResource(R.string.ui_detail_perms),
                            stringResource(
                                when {
                                    m.canRead && m.canWrite -> R.string.ui_detail_perm_rw
                                    m.canRead -> R.string.ui_detail_perm_r
                                    else -> R.string.ui_detail_perm_none
                                }
                            )
                        )
                    }
                    is DetailsModel.Multi -> {
                        DetailRow(stringResource(R.string.ui_detail_items), m.count.toString())
                        DetailRow(
                            stringResource(R.string.ui_detail_total_size),
                            (if (!m.sizeComplete) "≥ " else "") + Formatter.formatFileSize(ctx, m.totalBytes)
                        )
                        DetailRow(stringResource(R.string.ui_detail_full_path), m.locations.joinToString("\n"))
                    }
                }
            }
        },
        confirm = DialogAction(stringResource(R.string.ui_ok), onDismiss),
        dismiss = copyText?.let { text ->
            DialogAction(copyLabel, {
                copyToClipboard(ctx, text)
                val message = if (fromSource) R.string.ui_source_copied else R.string.ui_path_copied
                copied = ctx.getString(message)
            })
        }
    )
}
