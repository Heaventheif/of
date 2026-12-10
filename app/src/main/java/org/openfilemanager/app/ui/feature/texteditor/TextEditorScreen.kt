package org.openfilemanager.app.ui.feature.texteditor

import org.openfilemanager.core.AppDispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.MutableSharedFlow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.core.content.edit
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.ui.text.input.ImeAction
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.app.R
import org.openfilemanager.app.editor.SaveOutcome
import org.openfilemanager.app.editor.TextEditorState
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.common.FocusOnReady
import org.openfilemanager.ui.common.LocalSnack
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.SnackKind
import org.openfilemanager.ui.components.show
import org.openfilemanager.ui.theme.Dim

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TextEditorScreen(
    path: String,
    readOnly: Boolean,
    readerStore: org.openfilemanager.reader.ReaderStore,
    onBack: () -> Unit,
    onSaved: () -> Unit = {}
) {
    val file = remember(path) { File(path) }
    val snack = LocalSnack.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val style = remember { EditorStyle(ctx) }
        var sizeLoaded by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            runCatching { style.size = readerStore.prefsNow().textEditorFontPx }
            sizeLoaded = true
        }
        LaunchedEffect(style.size) {
            if (!sizeLoaded) return@LaunchedEffect
            delay(500)
            runCatching { readerStore.setTextEditorFont(style.size) }
        }
    var showStyle by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val editor = remember {
        TextEditorState(
            readOnly = readOnly,
            drafts = org.openfilemanager.core.DraftStore(File(ctx.filesDir, "drafts").toPath()),
            fontsDir = File(ctx.filesDir, "fonts"),
        )
    }
    DisposableEffect(editor) {
        onDispose { editor.dispose() }
    }
    LaunchedEffect(editor) {
        withContext(org.openfilemanager.core.AppDispatchers.io) {
            runCatching { editor.pruneDrafts() }
            editor.refreshImportedFonts()
        }
    }
    SideEffect { editor.readOnly = readOnly }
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
    val searchNav = ui.searchNav
    val tfs = androidx.compose.foundation.text.input.rememberTextFieldState()
    val userEdits = remember { MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST) }
    val inputWatcher = remember { InputTransformation { if (changes.changeCount > 0) userEdits.tryEmit(Unit) } }
    LaunchedEffect(tfs) {
        userEdits.collect {
            editor.clearSearchNav()
            editor.onEditText(tfs.text.toString())
        }
    }
    LaunchedEffect(tfs) {
        snapshotFlow { tfs.selection }.drop(1).collect { editor.clearSearchNav() }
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

    LaunchedEffect(path) {
        val r = editor.load(path)
        if (r.error == null) {
            tfs.edit { replace(0, length, r.textToOpen); placeCursorBeforeCharAt(0) }
            if (r.restoredDraft) snack.show(ctx.getString(R.string.ui_draft_restored), org.openfilemanager.ui.components.SnackKind.INFO)
        }
    }

    fun save() {
        scope.launch {
            val outcome = editor.save(path)
            if (outcome == SaveOutcome.Saved) onSaved()
            val msg = when (outcome) {
                SaveOutcome.Saved -> R.string.ui_saved
                SaveOutcome.Encoding -> R.string.ui_err_encoding
                SaveOutcome.TooLarge -> R.string.ui_err_too_large
                SaveOutcome.Changed -> R.string.ui_err_changed
                SaveOutcome.Error -> R.string.ui_err_save
            }
            snack.show(ctx.getString(msg), if (outcome == SaveOutcome.Saved) org.openfilemanager.ui.components.SnackKind.SUCCESS else org.openfilemanager.ui.components.SnackKind.ERROR)
        }
    }

    LaunchedEffect(text, dirty, loading) {
        if (!editor.shouldAutosaveDraft()) return@LaunchedEffect
        editor.autosaveDraft(path)
    }

    BackHandler { if (ui.saving) Unit else if (dirty) askDiscard = true else onBack() }

    val bgColor = BG_PRESETS[style.bg] ?: MaterialTheme.colorScheme.background
    val fgColor = TEXT_PRESETS[style.fg] ?: MaterialTheme.colorScheme.onSurface
    val fontWeight = WEIGHTS[style.weight]
    val fontFamily = remember(style.font, style.weight) { resolveFamily(ctx, style.font, WEIGHT_VALUES[style.weight]) }
    val lineHeight = (style.size * 1.5f).sp

    Scaffold(
        containerColor = bgColor,
        topBar = {
            TopAppBar(
                title = { Text(BidiText.wrap(file.name), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton({ if (ui.saving) Unit else if (dirty) askDiscard = true else onBack() }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.ui_back))
                    }
                },
                actions = {
                    IconButton({ editor.toggleSearch() }) {
                        Icon(Icons.Outlined.Search, stringResource(R.string.ui_search))
                    }
                    IconButton({ showStyle = true }) { Icon(Icons.Outlined.FormatSize, stringResource(R.string.ui_editor_style)) }
                    if (!readOnly) IconButton(::save, enabled = dirty) {
                        Icon(Icons.Outlined.Save, stringResource(R.string.ui_save))
                    }
                }
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize().imePadding()) {
        if (searching) {
            FocusOnReady(searchFocus)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Dim.Gutter, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                androidx.compose.material3.OutlinedTextField(
                    value = query, onValueChange = { editor.onQueryChanged(it) },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.ui_search_in_file)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { editor.step(1) }),
                    modifier = Modifier.weight(1f).focusRequester(searchFocus)
                )
                Text(
                    if (query.isEmpty()) "" else if (matches.isEmpty()) "0" else "\u2066${cur + 1}/${matches.size}\u2069",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
                IconButton({ editor.step(-1) }, enabled = matches.isNotEmpty()) { Icon(Icons.Outlined.KeyboardArrowUp, stringResource(R.string.ui_prev_match)) }
                IconButton({ editor.step(1) }, enabled = matches.isNotEmpty()) { Icon(Icons.Outlined.KeyboardArrowDown, stringResource(R.string.ui_next_match)) }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                failed != null -> Text(
                    stringResource(readFailureRes(failed)), color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.align(Alignment.Center).padding(32.dp)
                )
                else -> {
                    val codeStyle = LocalTextStyle.current.copy(
                        color = fgColor, textDirection = TextDirection.Content,
                        fontSize = style.size.sp, lineHeight = lineHeight,
                        fontFamily = fontFamily, fontWeight = fontWeight
                    )
                    val matchBg = MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
                    val currentBg = MaterialTheme.colorScheme.primary.copy(alpha = 0.70f)
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                      BoxWithConstraints(Modifier.fillMaxSize()) {
                        val viewportPx = with(LocalDensity.current) { maxHeight.roundToPx() }
                        SideEffect { viewportH = viewportPx }
                        val numbers = remember(layout, scroll.value, viewportPx) {
                            val l = layout
                            if (l == null) LineNumberWindow("", 0)
                            else buildLineNumberWindow(
                                lineCount = l.lineCount,
                                getLineTop = l::getLineTop,
                                getLineBottom = l::getLineBottom,
                                getLineStart = l::getLineStart,
                                text = l.layoutInput.text.text,
                                scrollPx = scroll.value,
                                viewportPx = viewportPx
                            )
                        }
                        Row(Modifier.fillMaxSize().padding(vertical = Dim.Gutter)) {
                            if (style.lineNumbers) {
                                Box(Modifier.fillMaxHeight().clipToBounds()) {
                                    Text(
                                        numbers.text, style = codeStyle.copy(textDirection = TextDirection.Ltr, textAlign = TextAlign.End),
                                        color = fgColor.copy(alpha = 0.45f), softWrap = false,
                                        modifier = Modifier
                                            .wrapContentHeight(align = Alignment.Top, unbounded = true)
                                            .offset { IntOffset(0, numbers.topPx - scroll.value) }
                                            .padding(start = 2.dp, end = 4.dp)
                                    )
                                }
                            }
                            BasicTextField(
                                state = tfs,
                                modifier = Modifier.weight(1f).fillMaxHeight().focusRequester(focus)
                                    .padding(start = 6.dp, end = Dim.Gutter)
                                    .clipToBounds()
                                    .matchHighlights({ layout }, scroll, matches, query.length, cur, matchBg, currentBg),
                                readOnly = readOnly,
                                inputTransformation = inputWatcher,
                                textStyle = codeStyle,
                                cursorBrush = SolidColor(if (TEXT_PRESETS[style.fg] == null) MaterialTheme.colorScheme.primary else fgColor),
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
        text = { Text(stringResource(R.string.ui_discard_body)) },
        confirm = DialogAction(stringResource(R.string.ui_discard), {
            if (ui.saving) return@DialogAction
            askDiscard = false
            scope.launch { editor.clearDraft(path); onBack() }
        }, destructive = true),
        dismiss = DialogAction(stringResource(R.string.ui_keep_editing), { askDiscard = false })
    )
}

