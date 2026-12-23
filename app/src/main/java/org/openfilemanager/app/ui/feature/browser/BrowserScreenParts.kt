package org.openfilemanager.app.ui.feature.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.runtime.produceState
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.openfilemanager.ops.OpProgressInfo
import org.openfilemanager.core.BatchRename
import org.openfilemanager.core.BatchRenameSpec
import org.openfilemanager.core.NameRules
import org.openfilemanager.core.RenamePlan
import org.openfilemanager.core.RenameRow
import org.openfilemanager.core.RenameStatus
import org.openfilemanager.app.ui.common.BulkRenameContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import org.openfilemanager.app.R
import org.openfilemanager.app.platform.properties
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.common.FocusOnReady
import org.openfilemanager.ui.components.avoidBySnackbar
import org.openfilemanager.ui.theme.Dim
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

internal data class Crumb(val label: String, val onClick: () -> Unit)

internal fun dirCrumbs(dir: File, root: File, rootLabel: String, open: (File) -> Unit): List<Crumb> {
    // A dir that is not the root or a descendant of it (staging sandbox,
    // storage roots not yet loaded, ...) must terminate cleanly: a single
    // crumb for the dir itself, never a chain walked up to the filesystem
    // root.
    if (!BrowserJail.isWithin(dir, root)) return listOf(Crumb(dir.name) { open(dir) })
    val chain = ArrayList<File>()
    var cur: File? = dir
    while (cur != null && cur != root) { chain.add(0, cur); cur = cur.parentFile }
    return listOf(Crumb(rootLabel) { open(root) }) + chain.map { f -> Crumb(f.name) { open(f) } }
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
    LazyRow(state = state, contentPadding = PaddingValues(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        itemsIndexed(crumbs) { i, c ->
            val last = i == crumbs.lastIndex
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (i > 0) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(18.dp))
                Text(
                    c.label, style = MaterialTheme.typography.labelLarge,
                    color = if (last) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    modifier = Modifier.heightIn(min = 48.dp).clickable(enabled = !last, onClick = c.onClick).padding(horizontal = 8.dp, vertical = 10.dp)
                )
            }
        }
    }
}

@Composable
internal fun PasteBar(count: Int, move: Boolean, onPaste: () -> Unit, onCancel: () -> Unit) {
    Surface(modifier = Modifier.avoidBySnackbar(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(
            Modifier.navigationBarsPadding().fillMaxWidth().padding(horizontal = Dim.Gutter, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                stringResource(if (move) R.string.ui_moving_n else R.string.ui_copying_n, count),
                style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f)
            )
            TextButton(onCancel) { Text(stringResource(R.string.ui_cancel)) }
            Button(onPaste) { Text(stringResource(R.string.ui_paste_here)) }
        }
    }
}

@Composable
internal fun SearchField(value: String, onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        value = value, onValueChange = onChange, singleLine = true,
        textStyle = LocalTextStyle.current.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
        decorationBox = { inner ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.extraLarge)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(
                        stringResource(R.string.ui_search_here), style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    inner()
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
    val textRangeSaver = androidx.compose.runtime.saveable.Saver<androidx.compose.ui.text.TextRange, List<Int>>(
        save = { range -> listOf(range.start, range.end) },
        restore = { saved -> androidx.compose.ui.text.TextRange(saved[0], saved[1]) }
    )
    var selection by androidx.compose.runtime.saveable.rememberSaveable(stateSaver = textRangeSaver) {
        mutableStateOf(androidx.compose.ui.text.TextRange(0, if (initial.lastIndexOf('.') > 0) initial.lastIndexOf('.') else initial.length))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = androidx.compose.ui.text.input.TextFieldValue(name, selection),
                onValueChange = {
                    name = it.text
                    selection = it.selection
                },
                singleLine = true,
                isError = name.isNotEmpty() && !valid,
                supportingText = if (name.isNotEmpty() && !valid) {
                    { Text(stringResource(R.string.ui_err_bad_name)) }
                } else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (valid) onConfirm(name.trim()) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus)
            )
        },
        confirmButton = { TextButton({ onConfirm(name.trim()) }, enabled = valid) { Text(stringResource(R.string.ui_ok)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.ui_cancel)) } }
    )
}

@Composable
internal fun OpsProgressStrip(p: OpProgressInfo, onCancel: () -> Unit) {
    Column(Modifier.avoidBySnackbar().fillMaxWidth().padding(start = Dim.Gutter, end = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (p.itemCount > 0) stringResource(
                    R.string.file_ops_progress_line, p.label, minOf(p.itemIndex + 1, p.itemCount), p.itemCount, BidiText.wrap(p.currentFile)
                ) else "${p.label}${if (p.itemIndex > 0) " ${p.itemIndex}" else ""} — ${BidiText.wrap(p.currentFile)}",
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(onCancel) { Text(stringResource(R.string.file_ops_cancel)) }
        }
        if (p.bytesTotal > 0) LinearProgressIndicator(
            progress = { (p.bytesDone.toFloat() / p.bytesTotal).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().padding(end = 12.dp)
        ) else if (p.itemCount > 0) LinearProgressIndicator(
            progress = { ((p.itemIndex + 1f) / p.itemCount).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().padding(end = 12.dp)
        ) else LinearProgressIndicator(Modifier.fillMaxWidth().padding(end = 12.dp))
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
    var template by remember { mutableStateOf("%%") }
    var ext by remember { mutableStateOf("") }
    var startText by remember { mutableStateOf("1") }
    var zerosText by remember { mutableStateOf("") }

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

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 24.dp).heightIn(max = 680.dp)
        ) {
            Column(Modifier.padding(top = 20.dp, start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                Text(stringResource(R.string.ui_bulk_rename), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(
                                template, { template = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.ui_bulk_template)) },
                                supportingText = { Text(stringResource(R.string.ui_bulk_template_hint)) }
                            )
                            OutlinedTextField(
                                ext, { ext = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.ui_bulk_ext)) },
                                placeholder = { Text("png") },
                                supportingText = { Text(stringResource(R.string.ui_bulk_ext_hint)) }
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    startText, { startText = it.filter { c -> c in '0'..'9' }.take(18) }, singleLine = true,
                                    modifier = Modifier.weight(1f), isError = start == null,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    label = { Text(stringResource(R.string.ui_bulk_start)) },
                                    supportingText = { Text(stringResource(R.string.ui_bulk_start_hint)) }
                                )
                                OutlinedTextField(
                                    zerosText, { zerosText = it.filter { c -> c in '0'..'9' }.take(2) }, singleLine = true,
                                    modifier = Modifier.weight(1f), isError = zeros == null,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    label = { Text(stringResource(R.string.ui_bulk_zeros)) },
                                    supportingText = { Text(stringResource(R.string.ui_bulk_zeros_hint)) }
                                )
                            }
                            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                            when {
                                !loaded || (spec != null && current == null) ->
                                    CircularProgressIndicator(Modifier.size(24.dp).padding(2.dp))
                                current != null -> Text(
                                    stringResource(R.string.ui_bulk_summary, current.changedCount, current.unchangedCount, current.blockingCount),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (current.blockingCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    if (current != null) {
                        val numbered = template.contains("##")
                        items(current.rows.size, key = { current.rows[it].index }) { i ->
                            BulkPreviewRow(current.rows[i], numbered)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onDismiss) { Text(stringResource(R.string.ui_cancel)) }
                    Button({ spec?.let(onConfirm) }, enabled = current?.canApply == true) { Text(stringResource(R.string.ui_bulk_apply)) }
                }
            }
        }
    }
}

@Composable
private fun BulkPreviewRow(row: RenameRow, numbered: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val color = when {
        row.blocking -> scheme.error
        row.status == RenameStatus.UNCHANGED -> scheme.onSurfaceVariant
        else -> scheme.onSurface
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
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(
            BidiText.wrap(row.original), style = MaterialTheme.typography.labelMedium,
            color = scheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis
        )
        Text(
            BidiText.wrap(row.newName), style = MaterialTheme.typography.bodyMedium,
            color = color, maxLines = 3, overflow = TextOverflow.Ellipsis
        )
        if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.labelSmall, color = if (row.blocking) scheme.error else scheme.outline)
    }
}
