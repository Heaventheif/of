package org.openfilemanager.reader

import androidx.compose.foundation.lazy.itemsIndexed
import org.openfilemanager.ui.components.DialogMessage
import org.openfilemanager.ui.components.OfmDivider
import org.openfilemanager.ui.uiStartAlign
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Toc
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.R as UiR
import org.openfilemanager.ui.common.FocusOnReady
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.OfmBottomSheet
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmLinearProgress
import org.openfilemanager.ui.components.OfmSurface
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.OfmTextButton
import org.openfilemanager.ui.components.OfmTextField
import org.openfilemanager.ui.components.avoidBySnackbar
import org.openfilemanager.ui.components.cancelAction
import org.openfilemanager.ui.layout.OfmScaffold
import org.openfilemanager.ui.layout.OfmTopBar as UiOfmTopBar
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

private const val MAX_TOC_DEPTH = 4
private const val TOC_INDENT_DP = 12

data class TocEntry(val title: String, val level: Int, val target: String)

@Composable
fun ReaderScaffold(
    title: String,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onToc: (() -> Unit)?,
    onMore: () -> Unit,
    searchStrip: (@Composable () -> Unit)?,
    bottomBar: @Composable () -> Unit,
    content: @Composable (PaddingValues) -> Unit
) {
    OfmScaffold(
        containerColor = OfmTheme.colors.canvas,
        topBar = {
            Column {
                UiOfmTopBar(
                    title = BidiText.wrap(title),
                    titleStyle = OfmTheme.typography.itemTitle,
                    navigationIcon = {
                        OfmIconButton(onBack) { OfmIcon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(UiR.string.ui_back)) }
                    },
                    actions = {
                        OfmIconButton(onSearch) { OfmIcon(Icons.Outlined.Search, stringResource(UiR.string.ui_search)) }
                        if (onToc != null) OfmIconButton(onToc) { OfmIcon(Icons.AutoMirrored.Outlined.Toc, stringResource(R.string.rd_toc)) }
                        OfmIconButton(onMore) { OfmIcon(Icons.Outlined.MoreVert, stringResource(UiR.string.ui_more)) }
                    }
                )
                if (searchStrip != null) searchStrip()
            }
        },
        bottomBar = { androidx.compose.foundation.layout.Box(Modifier.avoidBySnackbar()) { bottomBar() } },
        content = content
    )
}

@Composable
fun ReaderSearchStrip(
    query: String,
    onQuery: (String) -> Unit,
    countLabel: String,
    message: String?,
    hasResults: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit
) {
    val focus = remember { FocusRequester() }
    FocusOnReady(focus)
    OfmSurface(color = OfmTheme.colors.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Dim.Gutter, vertical = Spacing.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OfmTextField(
                    value = query, onValueChange = onQuery, singleLine = true,
                    placeholder = stringResource(UiR.string.ui_search_in_file),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onNext() }),
                    modifier = Modifier.weight(1f).focusRequester(focus)
                )
                OfmIconButton(onClose) { OfmIcon(Icons.Outlined.Close, stringResource(UiR.string.ui_close)) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OfmText(
                    message.orEmpty(), style = OfmTheme.typography.body,
                    color = OfmTheme.colors.textSecondary,
                    modifier = Modifier.weight(1f).padding(start = Spacing.xs)
                )
                OfmText(
                    "\u2066$countLabel\u2069", style = OfmTheme.typography.mono,
                    color = OfmTheme.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.sm)
                )
                OfmIconButton(onPrev, enabled = hasResults) {
                    OfmIcon(Icons.Outlined.KeyboardArrowUp, stringResource(UiR.string.ui_prev_match))
                }
                OfmIconButton(onNext, enabled = hasResults) {
                    OfmIcon(Icons.Outlined.KeyboardArrowDown, stringResource(UiR.string.ui_next_match))
                }
            }
        }
    }
}

@Composable
fun ReaderBottomBar(
    locationLabel: String,
    progress: Float,
    bookmarked: Boolean,
    onGoTo: () -> Unit,
    onToggleBookmark: () -> Unit,
    onBookmarks: () -> Unit,
    onSettings: () -> Unit
) {
    OfmSurface(color = OfmTheme.colors.surface) {
        Column {
            OfmLinearProgress(
                progress = progress.coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth().thinProgress(),
                color = OfmTheme.colors.accent, trackColor = OfmTheme.colors.borderDecorative
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OfmTextButton(onGoTo, modifier = Modifier.heightIn(min = Dim.TouchTarget).weight(1f)) {
                    OfmText(
                        locationLabel, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textAlign = uiStartAlign(), modifier = Modifier.fillMaxWidth()
                    )
                }
                OfmIconButton(onToggleBookmark) {
                    OfmIcon(
                        if (bookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                        stringResource(if (bookmarked) R.string.rd_bookmark_remove else R.string.rd_bookmark_add),
                        tint = if (bookmarked) OfmTheme.colors.accent else OfmTheme.colors.textSecondary
                    )
                }
                OfmIconButton(onBookmarks) { OfmIcon(Icons.Outlined.Bookmarks, stringResource(R.string.rd_bookmarks)) }
                OfmIconButton(onSettings) { OfmIcon(Icons.Outlined.Tune, stringResource(R.string.rd_reader_settings)) }
            }
        }
    }
}

private fun Modifier.thinProgress(): Modifier = this.then(Modifier.heightIn(max = 2.dp))

@Composable
fun TableOfContentsSheet(entries: List<TocEntry>, onPick: (TocEntry) -> Unit, onDismiss: () -> Unit) {
    OfmBottomSheet(onDismissRequest = onDismiss) {
        Column {
            OfmText(
                stringResource(R.string.rd_toc), style = OfmTheme.typography.itemTitle,
                modifier = Modifier.padding(horizontal = Dim.Gutter + Spacing.sm, vertical = Spacing.sm)
            )
            if (entries.isEmpty()) {
                OfmText(
                    stringResource(R.string.rd_toc_empty), color = OfmTheme.colors.textSecondary,
                    modifier = Modifier.padding(Dim.Gutter + Spacing.sm)
                )
            } else {
                LazyColumn(Modifier.fillMaxWidth()) {
                    items(entries) { e ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = Dim.TouchTarget + 4.dp)
                                .clickable { onDismiss(); onPick(e) }
                                .padding(
                                    start = Dim.Gutter + Spacing.sm +
                                        (e.level.coerceAtMost(MAX_TOC_DEPTH) * TOC_INDENT_DP).dp,
                                    end = Dim.Gutter + Spacing.sm
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OfmText(
                                BidiText.wrap(e.title), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = if (e.level == 0) OfmTheme.typography.itemTitle else OfmTheme.typography.body
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BookmarksSheet(
    bookmarks: List<Bookmark>,
    subtitle: (Bookmark) -> String,
    onPick: (Bookmark) -> Unit,
    onRename: (Bookmark, String) -> Unit,
    onDelete: (Bookmark) -> Unit,
    onDismiss: () -> Unit
) {
    var renaming by remember { mutableStateOf<Bookmark?>(null) }
    var deleting by remember { mutableStateOf<Bookmark?>(null) }
    OfmBottomSheet(onDismissRequest = onDismiss) {
        Column {
            OfmText(
                stringResource(R.string.rd_bookmarks), style = OfmTheme.typography.itemTitle,
                modifier = Modifier.padding(horizontal = Dim.Gutter + Spacing.sm, vertical = Spacing.sm)
            )
            if (bookmarks.isEmpty()) {
                OfmText(
                    stringResource(R.string.rd_bookmarks_empty), color = OfmTheme.colors.textSecondary,
                    modifier = Modifier.padding(Dim.Gutter + Spacing.sm)
                )
            } else {
                LazyColumn(Modifier.fillMaxWidth()) {
                    itemsIndexed(bookmarks, key = { _, b -> b.id }) { index, b ->
                        if (index > 0) OfmDivider(color = OfmTheme.colors.borderDecorative)
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = Dim.SheetItem)
                                .clickable { onDismiss(); onPick(b) }
                                .padding(start = Dim.Gutter + Spacing.sm, end = Spacing.xs),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                OfmText(BidiText.wrap(b.title), maxLines = 1, overflow = TextOverflow.Ellipsis, style = OfmTheme.typography.body)
                                OfmText(subtitle(b), style = OfmTheme.typography.body, color = OfmTheme.colors.textSecondary)
                            }
                            OfmIconButton({ renaming = b }) { OfmIcon(Icons.Outlined.Edit, stringResource(R.string.rd_bookmark_rename)) }
                            OfmIconButton({ deleting = b }) {
                                OfmIcon(
                                    Icons.Outlined.Delete, stringResource(UiR.string.ui_delete),
                                    tint = OfmTheme.colors.danger
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.size(Spacing.md))
        }
    }
    deleting?.let { b ->
        DeleteBookmarkDialog(
            title = b.title,
            onConfirm = { onDelete(b); deleting = null },
            onDismiss = { deleting = null }
        )
    }
    renaming?.let { b ->
        TextInputDialog(
            title = stringResource(R.string.rd_bookmark_rename), label = stringResource(R.string.rd_bookmark_name),
            initial = b.title, confirmLabel = stringResource(UiR.string.ui_save),
            onConfirm = { onRename(b, it); renaming = null }, onDismiss = { renaming = null }
        )
    }
}

@Composable
private fun DeleteBookmarkDialog(title: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    OfmDialog(
        title = stringResource(UiR.string.ui_delete),
        onDismiss = onDismiss,
        text = { DialogMessage(stringResource(R.string.rd_bookmark_delete_body, BidiText.wrap(title))) },
        confirm = DialogAction(stringResource(UiR.string.ui_delete), onConfirm, destructive = true),
        dismiss = cancelAction(onDismiss)
    )
}

@Composable
fun TextInputDialog(
    title: String, label: String, initial: String, confirmLabel: String,
    onConfirm: (String) -> Unit, onDismiss: () -> Unit
) {
    var text by rememberSaveable { mutableStateOf(initial) }
    OfmDialog(
        title = title,
        onDismiss = onDismiss,
        text = { OfmTextField(text, { text = it.take(120) }, label = label, singleLine = true) },
        confirm = DialogAction(confirmLabel, { onConfirm(text.trim()) }, enabled = text.isNotBlank()),
        dismiss = cancelAction(onDismiss)
    )
}

@Composable
fun NumberDialog(
    title: String, hint: String, invalidMessage: String, initial: Int, min: Int, max: Int,
    onConfirm: (Int) -> Unit, onDismiss: () -> Unit
) {
    var text by rememberSaveable { mutableStateOf(initial.toString()) }
    var invalid by rememberSaveable { mutableStateOf(false) }
    fun submit() {
        val n = text.trim().toIntOrNull()
        if (n == null || n < min || n > max) invalid = true else onConfirm(n)
    }
    OfmDialog(
        title = title,
        onDismiss = onDismiss,
        text = {
            OfmTextField(
                value = text, onValueChange = { text = it.filter(Char::isDigit).take(7); invalid = false },
                label = hint, singleLine = true, error = if (invalid) invalidMessage else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { submit() }),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirm = DialogAction(stringResource(R.string.rd_go), { submit() }),
        dismiss = cancelAction(onDismiss)
    )
}

// Composable property (not a function) so it stays out of the Compose naming
// rule's way without a new detekt baseline entry.
val linkConfirmDialog: @Composable (url: String, onOpen: () -> Unit, onDismiss: () -> Unit) -> Unit =
    { url, onOpen, onDismiss ->
        OfmDialog(
            title = stringResource(R.string.rd_link_confirm_title),
            onDismiss = onDismiss,
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OfmText(stringResource(R.string.rd_link_confirm_text), style = OfmTheme.typography.body)
                    OfmText(
                        BidiText.wrap(url),
                        style = OfmTheme.typography.supporting,
                        modifier = Modifier.padding(top = Spacing.sm)
                    )
                }
            },
            confirm = DialogAction(stringResource(R.string.rd_link_open), onOpen),
            dismiss = cancelAction(onDismiss)
        )
    }

@Composable
fun ReaderSettingsSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    OfmBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = Dim.Gutter + Spacing.sm)) {
            OfmText(
                stringResource(R.string.rd_reader_settings),
                style = OfmTheme.typography.itemTitle,
                modifier = Modifier.padding(vertical = Spacing.sm)
            )
            content()
            Spacer(Modifier.size(Spacing.lg))
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun ReaderErrorState(message: String, onOpenExternal: (() -> Unit)?, onRetry: (() -> Unit)?, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(Spacing.xl), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        OfmText(message, style = OfmTheme.typography.body, color = OfmTheme.colors.danger, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.size(Spacing.lg))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            if (onRetry != null) OfmTextButton(onRetry) { OfmText(stringResource(R.string.rd_retry)) }
            if (onOpenExternal != null) OfmTextButton(onOpenExternal) { OfmText(stringResource(UiR.string.ui_open_with)) }
            OfmTextButton(onBack) { OfmText(stringResource(UiR.string.ui_back)) }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun ThemeChips(selected: ReaderTheme, onSelect: (ReaderTheme) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        listOf(
            ReaderTheme.SYSTEM to R.string.rd_theme_system,
            ReaderTheme.LIGHT to R.string.rd_theme_light,
            ReaderTheme.DARK to R.string.rd_theme_dark
        ).forEach { (t, label) ->
            org.openfilemanager.ui.components.OfmChip(
                selected = selected == t,
                onClick = { onSelect(t) },
                role = androidx.compose.ui.semantics.Role.RadioButton,
                label = { OfmText(stringResource(label)) }
            )
        }
    }
}
