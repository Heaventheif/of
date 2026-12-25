package org.openfilemanager.reader

import org.openfilemanager.ui.components.OfmTextButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.core.pptx.PptxException
import org.openfilemanager.core.pptx.PptxReader
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.R as UiR
import org.openfilemanager.ui.components.ActionSheet
import org.openfilemanager.ui.components.OfmCircularProgress
import org.openfilemanager.ui.components.OfmLinearProgress
import org.openfilemanager.ui.components.OfmSurface
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.SheetAction
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

@Composable
fun PptxReaderScreen(path: String, readerStore: ReaderStore, openWithSystem: (android.content.Context, String) -> Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val file = remember(path) { java.io.File(path) }
    var attempt by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<ReaderStatus>(ReaderStatus.Loading) }
    var deck by remember { mutableStateOf<org.openfilemanager.core.pptx.Presentation?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    val list = rememberLazyListState()
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var matchIdx by remember { mutableIntStateOf(0) }
    var showToc by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showGoTo by remember { mutableStateOf(false) }

    LaunchedEffect(path, attempt) {
        status = ReaderStatus.Loading
        deck = null
        val exists = withContext(AppDispatchers.io) { file.exists() && file.canRead() }
        if (!exists) { status = ReaderStatus.Error(R.string.rd_err_missing, false); return@LaunchedEffect }
        scale = readerStore.prefsNow().pptxFontPx / DEFAULT_FONT_PX
        withContext(AppDispatchers.io) { runCatching { PptxReader.parse(file) } }
            .onSuccess { deck = it; status = ReaderStatus.Ready }
            .onFailure { e ->
                status = ReaderStatus.Error(PptxLoad.messageFor(e), true, canRetry = true)
            }
    }

    val slides = deck?.slides.orEmpty()
    val current by remember(deck) { derivedStateOf { (list.firstVisibleItemIndex - 1).coerceIn(0, (slides.size - 1).coerceAtLeast(0)) } }
    var matches by remember(deck) { mutableStateOf(emptyList<Int>()) }
    LaunchedEffect(deck, query) {
        delay(250)
        matches = withContext(AppDispatchers.compute) { deck?.find(query).orEmpty() }
    }
    LaunchedEffect(matches) { matchIdx = 0 }

    // Closing search also clears the query so reopening it starts fresh.
    androidx.activity.compose.BackHandler {
        if (searchOpen) { searchOpen = false; query = "" } else onBack()
    }

    fun goTo(slideIndex: Int) {
        if (slideIndex in slides.indices) scope.launch { list.animateScrollToItem(slideIndex + 1) }
    }
    fun step(delta: Int) {
        if (matches.isEmpty()) return
        matchIdx = (matchIdx + delta).let { if (it < 0) matches.size - 1 else it % matches.size }
        goTo(matches[matchIdx])
    }

    val ready = status == ReaderStatus.Ready && slides.isNotEmpty()
    val toc = remember(deck) {
        slides.mapIndexed { i, s ->
            TocEntry(s.title.ifBlank { ctx.getString(R.string.rd_slide_number, s.number) }, 0, i.toString())
        }
    }

    ReaderScaffold(
        title = file.name,
        onBack = { if (searchOpen) { searchOpen = false; query = "" } else onBack() },
        onSearch = { if (ready) searchOpen = !searchOpen },
        onToc = if (ready) ({ showToc = true }) else null,
        onMore = { showMenu = true },
        searchStrip = if (ready && searchOpen) ({
            ReaderSearchStrip(
                query = query, onQuery = { query = it },
                countLabel = if (matches.isEmpty()) "" else "${matchIdx + 1}/${matches.size}",
                message = if (query.isNotBlank() && matches.isEmpty()) stringResource(R.string.rd_search_none) else null,
                hasResults = matches.isNotEmpty(),
                onPrev = { step(-1) }, onNext = { step(1) }, onClose = { searchOpen = false; query = "" }
            )
        }) else null,
        bottomBar = {
            if (ready) OfmSurface(color = OfmTheme.colors.surface) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
                    OfmLinearProgress(
                        progress = (current + 1f) / slides.size, modifier = Modifier.fillMaxWidth().height(3.dp)
                    )
                    Row(
                        Modifier.padding(horizontal = Dim.Gutter),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OfmText(
                            stringResource(R.string.rd_slide_of, current + 1, slides.size),
                            style = OfmTheme.typography.label, modifier = Modifier.weight(1f)
                        )
                        OfmTextButton({ showGoTo = true }) { OfmText(stringResource(R.string.rd_go_to_slide)) }
                    }
                }
            }
        }
    ) { pad ->
        when (val s = status) {
            ReaderStatus.Loading -> Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                OfmCircularProgress()
            }
            is ReaderStatus.Error -> Box(Modifier.fillMaxSize().padding(pad)) {
                ReaderErrorState(
                    stringResource(s.message),
                    onOpenExternal = if (s.canOpenExternally) ({ openWithSystem(ctx, path) }) else null,
                    onRetry = if (s.canRetry) ({ attempt++ }) else null, onBack = onBack
                )
            }
            ReaderStatus.Ready -> LazyColumn(
                state = list,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = Dim.Gutter, end = Dim.Gutter, top = pad.calculateTopPadding() + Spacing.sm,
                    bottom = pad.calculateBottomPadding() + Spacing.lg
                ),
                verticalArrangement = Arrangement.spacedBy(Spacing.md)
            ) {
                item(key = "note") {
                    OfmText(
                        stringResource(R.string.rd_pptx_note), style = OfmTheme.typography.body,
                        color = OfmTheme.colors.textSecondary, modifier = Modifier.padding(bottom = Spacing.xs)
                    )
                }
                itemsIndexed(slides, key = { _, s -> "s${s.number}" }) { i, slide ->
                    SlideCard(slide, scale, onClick = { goTo(i) })
                }
            }
        }
    }

    if (showGoTo) NumberDialog(
        title = stringResource(R.string.rd_go_to_slide),
        hint = stringResource(R.string.rd_slide_hint, slides.size),
        invalidMessage = stringResource(R.string.rd_page_invalid, slides.size),
        initial = current + 1, min = 1, max = slides.size,
        onConfirm = { goTo(it - 1); showGoTo = false }, onDismiss = { showGoTo = false }
    )
    if (showToc) TableOfContentsSheet(
        entries = toc, onPick = { runCatching { goTo(it.target.toInt()) } }, onDismiss = { showToc = false }
    )
    if (showMenu) ActionSheet(
        BidiText.wrap(file.name),
        listOf(SheetAction(Icons.AutoMirrored.Outlined.OpenInNew, stringResource(UiR.string.ui_open_with)) { openWithSystem(ctx, path) })
    ) { showMenu = false }
}

private fun readerArchiveErrorRes(e: Throwable): Int? = when {
    e is PptxException && e.reason == PptxException.Reason.TOO_LARGE -> R.string.rd_err_too_large
    e is org.openfilemanager.core.ArchiveLimitException -> when (e.reason) {
        org.openfilemanager.core.ArchiveLimitException.Reason.TOO_MANY_ENTRIES ->
            R.string.archive_err_too_many_entries
        org.openfilemanager.core.ArchiveLimitException.Reason.CENTRAL_DIRECTORY_TOO_LARGE ->
            R.string.archive_err_central_directory_too_large
        // Fallback for raw/legacy messages (the exception may cross a
        // serialization boundary with only the message preserved).
        else -> when {
            e.message?.startsWith("too many entries") == true -> R.string.archive_err_too_many_entries
            e.message?.startsWith("central directory exceeds") == true -> R.string.archive_err_central_directory_too_large
            else -> null
        }
    }
    else -> null
}

internal object PptxLoad {
    fun messageFor(e: Throwable): Int {
        readerArchiveErrorRes(e)?.let { return it }
        return when ((e as? PptxException)?.reason) {
            PptxException.Reason.ENCRYPTED -> R.string.rd_err_encrypted_pptx
            PptxException.Reason.TOO_LARGE -> R.string.rd_err_too_large
            PptxException.Reason.EMPTY -> R.string.rd_err_empty
            PptxException.Reason.NOT_OOXML -> R.string.rd_err_not_pptx
            else -> R.string.rd_err_corrupt_pptx
        }
    }
}

private const val DEFAULT_FONT_PX = 18f
