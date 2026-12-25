package org.openfilemanager.app.ui.feature.browser

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.openfilemanager.app.R
import org.openfilemanager.app.platform.properties
import org.openfilemanager.app.ui.common.BulkRenameContext
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.core.BatchRename
import org.openfilemanager.core.BatchRenameSpec
import org.openfilemanager.core.NameRules
import org.openfilemanager.core.RenamePlan
import org.openfilemanager.core.RenameRow
import org.openfilemanager.core.RenameStatus
import org.openfilemanager.ops.OpProgressInfo
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.common.FocusOnReady
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.LocalOfmTextStyle
import org.openfilemanager.ui.components.OfmButton
import org.openfilemanager.ui.components.OfmCircularProgress
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.OfmDivider
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmLinearProgress
import org.openfilemanager.ui.components.OfmSurface
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.OfmTextButton
import org.openfilemanager.ui.components.OfmTextField
import org.openfilemanager.ui.components.avoidBySnackbar
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import org.openfilemanager.ui.uiStartAlign
import java.io.File
import java.text.NumberFormat

internal data class Crumb(val label: String, val onClick: (() -> Unit)?)

internal fun dirCrumbs(
    dir: File, root: File, rootLabel: String, open: (File) -> Unit,
    rootClickable: Boolean = true
): List<Crumb> {
    // A dir that is not the root or a descendant of it (staging sandbox,
    // storage roots not yet loaded, ...) must terminate cleanly: a single
    // crumb for the dir itself, never a chain walked up to the filesystem
    // root.
    if (!BrowserJail.isWithin(dir, root)) return listOf(Crumb(dir.name) { open(dir) })
    val chain = ArrayList<File>()
    var cur: File? = dir
    while (cur != null && cur != root) { chain.add(0, cur); cur = cur.parentFile }
    // The jail (staging) root crumb is display-only: opening it would list
    // every other import batch.
    val rootCrumb = Crumb(rootLabel, if (rootClickable) ({ open(root) }) else null)
    return listOf(rootCrumb) + chain.map { f -> Crumb(f.name) { open(f) } }
}

internal fun archiveCrumbs(
    archive: File, inner: String, openArchive: (File) -> Unit, openInner: (String) -> Unit
): List<Crumb> {
    val parts = inner.split('/').filter { it.isNotEmpty() }
    val base = Crumb(archive.name) { openArchive(archive) }
    return listOf(base) + parts.mapIndexed { i, p -> Crumb(p) { openInner(parts.take(i + 1).joinToString("/") + "/") } }
}

@Composable
internal fun Breadcrumbs(crumbs: List<Crumb>) {
    val state = rememberLazyListState()
    LaunchedEffect(crumbs.size) { state.animateScrollToItem((crumbs.size - 1).coerceAtLeast(0)) }
    LazyRow(
        state = state,
        contentPadding = PaddingValues(horizontal = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        itemsIndexed(crumbs) { i, c ->
            val last = i == crumbs.lastIndex
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (i > 0) OfmIcon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = OfmTheme.colors.borderInteractive, modifier = Modifier.size(18.dp))
                OfmText(
                    BidiText.wrap(c.label), style = OfmTheme.typography.label,
                    color = if (last) OfmTheme.colors.textPrimary else OfmTheme.colors.accent,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 180.dp).heightIn(min = 48.dp)
                        .clickable(enabled = !last && c.onClick != null) { c.onClick?.invoke() }.padding(
                        horizontal = Spacing.sm,
                        vertical = Spacing.md
                    )
                )
            }
        }
    }
}

@Composable
internal fun PasteBar(count: Int, move: Boolean, onPaste: () -> Unit, onCancel: () -> Unit) {
    OfmSurface(modifier = Modifier.avoidBySnackbar(), color = OfmTheme.colors.surfaceRaised) {
        Column(Modifier.navigationBarsPadding()) {
        OfmDivider(color = OfmTheme.colors.borderDecorative)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Dim.Gutter, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            OfmText(
                stringResource(if (move) R.string.ui_moving_n else R.string.ui_copying_n, count),
                style = OfmTheme.typography.body, modifier = Modifier.weight(1f)
            )
            OfmTextButton(onCancel) { OfmText(stringResource(R.string.ui_cancel)) }
            OfmButton(onClick = onPaste) { OfmText(stringResource(R.string.ui_paste_here)) }
        }
        }
    }
}

@Composable
internal fun SearchField(value: String, onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    FocusOnReady(focus)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = OfmTheme.shapes.md
    BasicTextField(
        value = value, onValueChange = onChange, singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        interactionSource = interaction,
        textStyle = LocalOfmTextStyle.current.copy(color = OfmTheme.colors.textPrimary),
        cursorBrush = SolidColor(OfmTheme.colors.accent),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
        decorationBox = { inner ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .background(OfmTheme.colors.surfaceRaised, shape)
                    .border(
                        if (focused) Dim.StrokeSelected else Dim.StrokeHairline,
                        if (focused) OfmTheme.colors.accent else OfmTheme.colors.borderInteractive,
                        shape
                    )
                    .padding(horizontal = Spacing.lg),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) OfmText(
                        stringResource(R.string.ui_search_here), style = OfmTheme.typography.body,
                        color = OfmTheme.colors.textSecondary
                    )
                    inner()
                }
                if (value.isNotEmpty()) {
                    OfmIconButton({ onChange("") }) {
                        OfmIcon(Icons.Outlined.Close, stringResource(R.string.ui_clear_search))
                    }
                }
            }
        }
    )
}

@Suppress("FunctionNaming")
@Composable
internal fun NameDialog(
    title: String,
    initial: String,
    strictFat: Boolean = true,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by androidx.compose.runtime.saveable.rememberSaveable(initial) { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    val valid = NameRules.problem(name.trim(), strictFat = strictFat) == null
    FocusOnReady(focus)
    OfmDialog(
        title = title,
        onDismiss = onDismiss,
        text = {
            OfmTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                error = if (name.isNotEmpty() && !valid) stringResource(R.string.ui_err_bad_name) else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (valid) onConfirm(name.trim()) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus)
            )
        },
        confirm = DialogAction(stringResource(R.string.ui_ok), { onConfirm(name.trim()) }, enabled = valid),
        dismiss = DialogAction(stringResource(R.string.ui_cancel), onDismiss)
    )
}

@Composable
internal fun OpsProgressStrip(p: OpProgressInfo, onCancel: () -> Unit) {
    val c = OfmTheme.colors
    Column(Modifier.fillMaxWidth().background(c.surfaceRaised)) {
    Column(Modifier.fillMaxWidth().padding(start = Dim.Gutter, end = Spacing.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OfmText(
                if (p.itemCount > 0) stringResource(
                    R.string.file_ops_progress_line, p.label, minOf(p.itemIndex + 1, p.itemCount), p.itemCount, BidiText.wrap(p.currentFile)
                ) else "${p.label}${if (p.itemIndex > 0) " ${p.itemIndex}" else ""} — ${BidiText.wrap(p.currentFile)}",
                style = OfmTheme.typography.body, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (p.bytesTotal > 0) {
                val percent = NumberFormat.getPercentInstance()
                    .format((p.bytesDone.toDouble() / p.bytesTotal).coerceIn(0.0, 1.0))
                OfmText("\u2066$percent\u2069", style = OfmTheme.typography.mono, color = c.textSecondary)
            }
            OfmTextButton(onCancel, color = c.danger) { OfmText(stringResource(R.string.file_ops_cancel)) }
        }
        if (p.bytesTotal > 0) OfmLinearProgress(
            progress = (p.bytesDone.toFloat() / p.bytesTotal).coerceIn(0f, 1f),
            modifier = Modifier.fillMaxWidth().padding(end = Spacing.md)
        ) else if (p.itemCount > 0) OfmLinearProgress(
            progress = ((p.itemIndex + 1f) / p.itemCount).coerceIn(0f, 1f),
            modifier = Modifier.fillMaxWidth().padding(end = Spacing.md)
        ) else OfmLinearProgress(progress = null, modifier = Modifier.fillMaxWidth().padding(end = Spacing.md))
    }
        OfmDivider(Modifier.padding(top = Spacing.xs), color = c.borderDecorative)
    }
}

@Composable
internal fun BulkRenameDialog(vm: BrowserViewModel, onConfirm: (BatchRenameSpec) -> Unit, onDismiss: () -> Unit) {
    var data by remember { mutableStateOf<BulkRenameContext?>(null) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        data = vm.bulkRenameContext()
        loaded = true
        if (data == null) onDismiss()
    }
    var template by rememberSaveable { mutableStateOf("%%") }
    var ext by rememberSaveable { mutableStateOf("") }
    var startText by rememberSaveable { mutableStateOf("1") }
    var zerosText by rememberSaveable { mutableStateOf("") }

    val start = BatchRename.parseStart(startText)
    val zeros = BatchRename.parseZeros(zerosText)
    val spec = if (start != null && zeros != null) BatchRenameSpec(template, ext, start, zeros) else null
    val context = data
    val plan by produceState<RenamePlan?>(null, context, spec) {
        if (context == null || spec == null) { value = null; return@produceState }
        delay(120)
        value = withContext(AppDispatchers.compute) { BatchRename.plan(context.inputs, spec, context.existing, context.strictFat) }
    }
    val current = plan

    val properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    Dialog(onDismissRequest = onDismiss, properties = properties) {
        // Own window: it pads the bars and the keyboard itself, and the card
        // takes whatever height is left.
        Box(
            Modifier.fillMaxSize().background(OfmTheme.colors.scrim)
                .statusBarsPadding().navigationBarsPadding().imePadding()
                .padding(horizontal = Spacing.md, vertical = Spacing.md),
            contentAlignment = Alignment.Center
        ) {
        OfmSurface(
            shape = OfmTheme.shapes.xl,
            color = OfmTheme.colors.surfaceRaised,
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth()
        ) {
            Column(Modifier.padding(top = Spacing.lg, start = Spacing.lg, end = Spacing.lg, bottom = Spacing.sm)) {
                OfmText(stringResource(R.string.ui_bulk_rename), style = OfmTheme.typography.sectionTitle)
                Spacer(Modifier.height(Spacing.sm))
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                            OfmTextField(
                                template, { template = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                                label = stringResource(R.string.ui_bulk_template),
                                supporting = stringResource(R.string.ui_bulk_template_hint)
                            )
                            OfmTextField(
                                ext, { ext = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                                label = stringResource(R.string.ui_bulk_ext),
                                placeholder = "png",
                                supporting = stringResource(R.string.ui_bulk_ext_hint)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                                OfmTextField(
                                    startText, { startText = it.filter { c -> c in '0'..'9' }.take(18) }, singleLine = true,
                                    modifier = Modifier.weight(1f),
                                    error = if (start == null) stringResource(R.string.ui_bulk_start_hint) else null,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    label = stringResource(R.string.ui_bulk_start)
                                )
                                OfmTextField(
                                    zerosText, { zerosText = it.filter { c -> c in '0'..'9' }.take(2) }, singleLine = true,
                                    modifier = Modifier.weight(1f),
                                    error = if (zeros == null) stringResource(R.string.ui_bulk_zeros_hint) else null,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    label = stringResource(R.string.ui_bulk_zeros)
                                )
                            }
                            OfmDivider(
                                Modifier.padding(vertical = Spacing.sm),
                                color = OfmTheme.colors.borderDecorative
                            )
                            when {
                                !loaded || (spec != null && current == null) ->
                                    OfmCircularProgress(Modifier.size(24.dp).padding(Spacing.xs))
                                current != null -> OfmText(
                                    stringResource(R.string.ui_bulk_summary, current.changedCount, current.unchangedCount, current.blockingCount),
                                    style = OfmTheme.typography.label,
                                    color = if (current.blockingCount > 0) OfmTheme.colors.danger else OfmTheme.colors.textSecondary
                                )
                            }
                        }
                    }
                    if (current != null) {
                        val numbered = template.contains("##")
                        items(current.rows.size, key = { current.rows[it].index }) { i ->
                            BulkPreviewRow(current.rows[i], numbered)
                            OfmDivider(color = OfmTheme.colors.borderDecorative)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = Spacing.sm), horizontalArrangement = Arrangement.End) {
                    OfmTextButton(onDismiss) { OfmText(stringResource(R.string.ui_cancel)) }
                    OfmButton(onClick = { spec?.let(onConfirm) }, enabled = current?.canApply == true) {
                        OfmText(stringResource(R.string.ui_bulk_apply))
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun BulkPreviewRow(row: RenameRow, numbered: Boolean) {
    val scheme = OfmTheme.colors
    val color = when {
        row.blocking -> scheme.danger
        row.status == RenameStatus.UNCHANGED -> scheme.textSecondary
        else -> scheme.textPrimary
    }
    val note = when (row.status) {
        RenameStatus.UNCHANGED -> stringResource(R.string.ui_bulk_st_unchanged)
        RenameStatus.DUPLICATE -> stringResource(R.string.ui_bulk_st_dup)
        RenameStatus.CONFLICT -> stringResource(R.string.ui_bulk_st_conflict)
        RenameStatus.INVALID -> stringResource(R.string.ui_bulk_st_invalid)
        RenameStatus.OK -> listOfNotNull(
            if (numbered) stringResource(R.string.ui_bulk_meta_number, row.number) else null,
            row.extension.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.ui_bulk_meta_ext, it) }
        ).joinToString(" · ")
    }
    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.sm)) {
        OfmText(
            BidiText.wrap(row.original), style = OfmTheme.typography.label,
            textAlign = uiStartAlign(), modifier = Modifier.fillMaxWidth(),
            color = scheme.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis
        )
        OfmText(
            BidiText.wrap(row.newName), style = OfmTheme.typography.body,
            textAlign = uiStartAlign(), modifier = Modifier.fillMaxWidth(),
            color = color, maxLines = 3, overflow = TextOverflow.Ellipsis
        )
        if (note.isNotEmpty()) OfmText(note, style = OfmTheme.typography.label, color = if (row.blocking) scheme.danger else scheme.borderInteractive)
    }
}
