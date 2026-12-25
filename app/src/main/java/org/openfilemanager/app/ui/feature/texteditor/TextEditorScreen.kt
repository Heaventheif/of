package org.openfilemanager.app.ui.feature.texteditor

import androidx.compose.material.icons.outlined.Info
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import org.openfilemanager.ui.components.OfmDivider
import androidx.compose.material.icons.outlined.Close
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.app.R
import org.openfilemanager.app.editor.SaveOutcome
import org.openfilemanager.app.editor.TextEditorState
import org.openfilemanager.app.platform.FileLocations
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.common.FocusOnReady
import org.openfilemanager.ui.common.LocalSnack
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.LocalOfmTextStyle
import org.openfilemanager.ui.components.OfmCircularProgress
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.OfmTextField
import org.openfilemanager.ui.components.SnackKind
import org.openfilemanager.ui.layout.OfmScaffold
import org.openfilemanager.ui.layout.OfmTopBar
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import java.io.File

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TextEditorScreen(
    path: String,
    readOnly: Boolean,
    readerStore: org.openfilemanager.reader.ReaderStore,
    // readerStore is used only for the one-time migration of the text-editor
    // font size out of :reader's DataStore; editor style persistence is owned
    // by EditorStyle ("editor_style" SharedPreferences).
    onBack: () -> Unit,
    onSaved: () -> Unit = {},
    /** Shown when the editor opened read-only because its archive session is gone. */
    readOnlyNotice: String? = null
) {
    val fileName = remember(path) { FileLocations.displayName(path) }
    val snack = LocalSnack.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val style = remember { EditorStyle(ctx) }
    // One-time migration of the font size previously owned by :reader's
    // ReaderStore; afterwards "editor_style"/"size" is the only owner. The
    // suspend fun itself dispatches IO/MAIN correctly (REV-M2 fix).
    LaunchedEffect(style) {
        runCatching { style.migrateLegacyTextEditorFont(readerStore) }
    }
    // Debounced persistence of the font size, as before (was readerStore.setTextEditorFont).
    LaunchedEffect(style.size) {
        delay(500)
        withContext(AppDispatchers.io) { runCatching { style.persistSize() } }
    }
    var showStyle by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val storage = remember(ctx) { org.openfilemanager.app.editor.LocationEditorStorage(ctx) }
    // A URI without a write grant is edited read-only; local files keep
    // their existing behavior. Null means "not resolved yet".
    var writable by remember(path) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(path) {
        writable = withContext(AppDispatchers.io) {
            runCatching { storage.canWrite(path) }.getOrDefault(false)
        }
    }
    val effectiveReadOnly = readOnly || writable == false
    val editor = remember {
        TextEditorState(
            readOnly = effectiveReadOnly,
            drafts = org.openfilemanager.core.DraftStore(File(ctx.filesDir, "drafts").toPath()),
            fontsDir = File(ctx.filesDir, "fonts"),
            storage = storage
        )
    }
    DisposableEffect(editor) {
        onDispose { editor.dispose() }
    }
    val appFilesDir = androidx.compose.ui.platform.LocalContext.current.applicationContext.filesDir
    LaunchedEffect(editor) {
        withContext(AppDispatchers.io) {
            runCatching { editor.pruneDrafts() }
            runCatching { org.openfilemanager.app.editor.pruneEditorRecovery(appFilesDir) }
            editor.refreshImportedFonts()
        }
    }
    SideEffect { editor.readOnly = effectiveReadOnly }
    val ui by editor.uiState.collectAsState()
    val loading = ui.loading
    val failed = ui.failed
    val text = ui.text
    val dirty = ui.dirty
    val searching = ui.searching
    val query = ui.query
    val matches = ui.matches
    val cur = ui.cur
    val navTick = ui.navTick
    val tfs = androidx.compose.foundation.text.input.rememberTextFieldState()
    val userEdits = remember { MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST) }
    val inputWatcher = remember { InputTransformation { if (changes.changeCount > 0) userEdits.tryEmit(Unit) } }
    LaunchedEffect(tfs) {
        userEdits.collect {
            editor.onEditText(tfs.text.toString())
        }
    }
    var askDiscard by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val searchFocus = remember { FocusRequester() }
    var viewportH by remember { mutableIntStateOf(0) }
    val layoutNow by rememberUpdatedState(layout)
    LaunchedEffect(cur, navTick) {
        if (navTick == 0) return@LaunchedEffect
        val at = matches.getOrNull(cur) ?: return@LaunchedEffect
        val l = snapshotFlow { layoutNow?.takeIf { it.layoutInput.text.text == text } }.filterNotNull().first()
        if (at > l.layoutInput.text.length) return@LaunchedEffect
        val top = l.getLineTop(l.getLineForOffset(at))
        val target = editor.matchScrollTarget(top, viewportH)
        if (editor.isFarJump(target, scroll.value)) scroll.scrollTo(target)
        else scroll.animateScrollTo(target)
    }

    LaunchedEffect(path, writable) {
        // Wait for the write probe so a read-only source never restores a draft.
        if (writable == null) return@LaunchedEffect
        val r = editor.load(path)
        if (r.error == null) {
            tfs.edit { replace(0, length, r.textToOpen); placeCursorBeforeCharAt(0) }
            if (r.restoredDraft) snack.show(ctx.getString(R.string.ui_draft_restored), SnackKind.INFO)
        }
    }

    fun save() {
        scope.launch {
            val outcome = editor.save(path)
            if (outcome == SaveOutcome.InFlight) return@launch
            if (outcome == SaveOutcome.Saved) onSaved()
            val msg = when (outcome) {
                SaveOutcome.Saved -> R.string.ui_saved
                SaveOutcome.Encoding -> R.string.ui_err_encoding
                SaveOutcome.TooLarge -> R.string.ui_err_too_large
                SaveOutcome.Changed -> R.string.ui_err_changed
                SaveOutcome.Error, SaveOutcome.InFlight -> R.string.ui_err_save
            }
            snack.show(ctx.getString(msg), if (outcome == SaveOutcome.Saved) SnackKind.SUCCESS else SnackKind.ERROR)
        }
    }

    LaunchedEffect(text, dirty, loading) {
        when {
            editor.shouldAutosaveDraft() -> editor.autosaveDraft(path)
            // Edits reverted back to the original: the autosaved draft on disk
            // is stale and must not survive.
            editor.shouldClearDraft() -> editor.clearDraft(path)
        }
    }

    fun handleBack() {
        when {
            ui.saving -> Unit
            searching -> editor.toggleSearch()
            dirty -> askDiscard = true
            else -> onBack()
        }
    }
    BackHandler { handleBack() }

    val bgColor = BG_PRESETS[style.bg] ?: OfmTheme.colors.canvas
    val fgColor = TEXT_PRESETS[style.fg] ?: OfmTheme.colors.textPrimary
    val fontWeight = WEIGHTS[style.weight]
    val fontFamily = remember(style.font, style.weight) {
        resolveFamily(editor, style.font, WEIGHT_VALUES[style.weight])
    }
    val lineHeight = (style.size * 1.5f).sp

    OfmScaffold(
        containerColor = bgColor,
        topBar = {
            OfmTopBar(
                title = BidiText.wrap(fileName),
                containerColor = bgColor,
                navigationIcon = {
                    OfmIconButton({ handleBack() }) {
                        OfmIcon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.ui_back))
                    }
                },
                actions = {
                    OfmIconButton({ editor.toggleSearch() }) {
                        OfmIcon(Icons.Outlined.Search, stringResource(R.string.ui_search))
                    }
                    OfmIconButton({ showStyle = true }) { OfmIcon(Icons.Outlined.FormatSize, stringResource(R.string.ui_editor_style)) }
                    if (!effectiveReadOnly) OfmIconButton(::save, enabled = dirty && !ui.saving) {
                        if (ui.saving) {
                            OfmCircularProgress(Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            OfmIcon(Icons.Outlined.Save, stringResource(R.string.ui_save))
                        }
                    }
                }
            )
        }
    ) { pad ->
        // navigationBarsPadding before imePadding: the first one consumes the
        // navigation-bar inset, so the keyboard height is not added twice.
        Column(
            Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize()
                .navigationBarsPadding().imePadding()
        ) {
        if (readOnlyNotice != null) ReadOnlyStrip(readOnlyNotice)
        if (searching) {
            FocusOnReady(searchFocus)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Dim.Gutter, vertical = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OfmTextField(
                    value = query, onValueChange = { editor.onQueryChanged(it) },
                    singleLine = true,
                    placeholder = stringResource(R.string.ui_search_in_file),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { editor.step(1) }),
                    modifier = Modifier.weight(1f).focusRequester(searchFocus)
                )
                OfmText(
                    if (query.isEmpty()) "" else if (matches.isEmpty()) "0" else "\u2066${cur + 1}/${matches.size}\u2069",
                    style = OfmTheme.typography.body,
                    color = OfmTheme.colors.textSecondary,
                    modifier = Modifier.padding(horizontal = Spacing.sm)
                )
                OfmIconButton({ editor.step(-1) }, enabled = matches.isNotEmpty()) { OfmIcon(Icons.Outlined.KeyboardArrowUp, stringResource(R.string.ui_prev_match)) }
                OfmIconButton({ editor.step(1) }, enabled = matches.isNotEmpty()) { OfmIcon(Icons.Outlined.KeyboardArrowDown, stringResource(R.string.ui_next_match)) }
                OfmIconButton({ editor.toggleSearch() }) {
                    OfmIcon(Icons.Outlined.Close, stringResource(R.string.ui_cancel))
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading -> OfmCircularProgress(Modifier.align(Alignment.Center))
                failed != null -> OfmText(
                    stringResource(readFailureRes(failed)), color = OfmTheme.colors.danger,
                    modifier = Modifier.align(Alignment.Center).padding(Spacing.xl)
                )
                else -> {
                    val codeStyle = LocalOfmTextStyle.current.copy(
                        color = fgColor, textDirection = TextDirection.Content,
                        fontSize = style.size.sp, lineHeight = lineHeight,
                        fontFamily = fontFamily, fontWeight = fontWeight
                    )
                    val matchBg = OfmTheme.colors.accent.copy(alpha = 0.30f)
                    val currentBg = OfmTheme.colors.accent.copy(alpha = 0.70f)
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                      BoxWithConstraints(Modifier.fillMaxSize()) {
                        val viewportPx = with(LocalDensity.current) { maxHeight.roundToPx() }
                        SideEffect { viewportH = viewportPx }
                        // Newline offsets are recomputed only when the text
                        // changes (layout), not on every scroll pixel.
                        val lineIndex = remember(layout) {
                            layout?.let { LineNumberIndex.of(it.layoutInput.text.text) }
                        }
                        val numbers = remember(layout, scroll.value, viewportPx) {
                            val l = layout
                            if (l == null) LineNumberWindow("", 0)
                            else buildLineNumberWindow(
                                lineCount = l.lineCount,
                                getLineTop = l::getLineTop,
                                getLineBottom = l::getLineBottom,
                                getLineStart = l::getLineStart,
                                index = lineIndex ?: LineNumberIndex.of(""),
                                scrollPx = scroll.value,
                                viewportPx = viewportPx
                            )
                        }
                        // Stable gutter width derived from the total line-count
                        // digits, so it does not jump as scrolled-in numbers change.
                        val gutterMinWidth = ((lineIndex?.totalLines ?: 1).toString().length
                            * GUTTER_DIGIT_WIDTH_FACTOR * style.size * LocalDensity.current.fontScale +
                            GUTTER_MIN_PADDING_DP).dp
                        Row(Modifier.fillMaxSize().padding(vertical = Dim.Gutter)) {
                            if (style.lineNumbers) {
                                Box(Modifier.fillMaxHeight().widthIn(min = gutterMinWidth).clipToBounds()) {
                                    OfmText(
                                        numbers.text, style = codeStyle.copy(textDirection = TextDirection.Ltr, textAlign = TextAlign.End),
                                        color = fgColor.copy(alpha = 0.45f), softWrap = false,
                                        modifier = Modifier
                                            .wrapContentHeight(align = Alignment.Top, unbounded = true)
                                            .offset { IntOffset(0, numbers.topPx - scroll.value) }
                                            .padding(start = Spacing.xs, end = Spacing.xs)
                                    )
                                }
                            }
                            BasicTextField(
                                state = tfs,
                                modifier = Modifier.weight(1f).fillMaxHeight().focusRequester(focus)
                                    .padding(start = Spacing.sm, end = Dim.Gutter)
                                    .clipToBounds()
                                    .matchHighlights({ layout }, scroll, matches, query.length, cur, matchBg, currentBg),
                                readOnly = effectiveReadOnly,
                                inputTransformation = inputWatcher,
                                textStyle = codeStyle,
                                cursorBrush = SolidColor(if (TEXT_PRESETS[style.fg] == null) OfmTheme.colors.accent else fgColor),
                                onTextLayout = { getLayout -> layout = getLayout() },
                                scrollState = scroll
                            )
                        }
                      }
                    }
                }
            }
        }
        }
    }

    if (showStyle) StyleSheet(style, editor) { showStyle = false }

    if (askDiscard) OfmDialog(
        title = stringResource(R.string.ui_discard_title),
        onDismiss = { askDiscard = false },
        text = { OfmText(stringResource(R.string.ui_discard_body)) },
        confirm = DialogAction(stringResource(R.string.ui_discard), {
            if (ui.saving) return@DialogAction
            askDiscard = false
            scope.launch { editor.clearDraft(path); onBack() }
        }, destructive = true),
        dismiss = DialogAction(stringResource(R.string.ui_keep_editing), { askDiscard = false })
    )
}


// Line-number gutter: approximate digit width (fraction of the font size) and
// minimum horizontal padding used for the stable gutter width.
private const val GUTTER_DIGIT_WIDTH_FACTOR = 0.62f
private const val GUTTER_MIN_PADDING_DP = 10

@Composable
private fun ReadOnlyStrip(notice: String) {
    Column(Modifier.fillMaxWidth().background(OfmTheme.colors.surfaceRaised)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Dim.Gutter, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OfmIcon(Icons.Outlined.Info, null, tint = OfmTheme.colors.textSecondary, size = 18.dp)
            Spacer(Modifier.width(Spacing.sm))
            OfmText(
                notice, style = OfmTheme.typography.body,
                color = OfmTheme.colors.textSecondary, modifier = Modifier.weight(1f)
            )
        }
        OfmDivider(color = OfmTheme.colors.borderDecorative)
    }
}
