package org.openfilemanager.reader

import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import org.openfilemanager.ui.common.LocalSnack
import org.openfilemanager.ui.components.SnackKind
import org.openfilemanager.ui.BidiText
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.core.DocFormatException
import org.openfilemanager.core.DocTextExtractor
import org.openfilemanager.ui.R as UiR
import org.openfilemanager.ui.components.OfmCircularProgress
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.layout.OfmScaffold
import org.openfilemanager.ui.layout.OfmTopBar as UiOfmTopBar
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import java.io.File

@Composable
fun LegacyDocScreen(path: String, openWithSystem: (android.content.Context, String) -> Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val file = remember(path) { File(path) }
    var text by remember(path) { mutableStateOf<String?>(null) }
    var error by remember(path) { mutableStateOf<Int?>(null) }

    var attempt by remember(path) { mutableIntStateOf(0) }
    val copyAll = rememberCopyAll()
    BackHandler(onBack = onBack)
    LaunchedEffect(path, attempt) {
        error = null
        text = null
        // Extract on IO, then assign Compose state back on the caller's
        // (Main) context: mutableStateOf writes must not happen on the IO
        // dispatcher (REV-M1). Pair(0=resId-error, 1=text).
        val result: Pair<Int?, String?> = withContext(AppDispatchers.io) {
            try {
                val t = DocTextExtractor.extract(file)
                if (t.isBlank()) R.string.rd_err_empty to null else null to t
            } catch (e: DocFormatException) {
                val resId = when (e.reason) {
                    DocFormatException.Reason.ENCRYPTED -> R.string.rd_err_doc_encrypted
                    DocFormatException.Reason.TOO_LARGE -> R.string.rd_err_too_large
                    DocFormatException.Reason.UNSUPPORTED -> R.string.rd_err_legacy_doc
                    else -> R.string.rd_err_corrupt_doc
                }
                resId to null
            } catch (e: Exception) {
                R.string.rd_err_unreadable to null
            }
        }
        error = result.first
        text = result.second
    }

    OfmScaffold(
        containerColor = OfmTheme.colors.canvas,
        topBar = {
            LegacyDocTopBar(
                name = file.name,
                onBack = onBack, onCopyAll = text?.let { value -> { copyAll(value) } },
                onOpen = { openWithSystem(ctx, path) }
            )
        }
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            val t = text
            val e = error
            when {
                t != null -> SelectionContainer {
                    OfmText(
                        t, style = OfmTheme.typography.body,
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.lg)
                    )
                }
                e != null -> ReaderErrorState(
                    stringResource(e),
                    onOpenExternal = { openWithSystem(ctx, path) }, onRetry = { attempt++ }, onBack = onBack
                )
                else -> OfmCircularProgress(Modifier.align(Alignment.Center))
            }
        }
    }
}

@Composable
private fun LegacyDocTopBar(name: String, onBack: () -> Unit, onCopyAll: (() -> Unit)?, onOpen: () -> Unit) {
    UiOfmTopBar(
        title = BidiText.wrap(name),
        titleStyle = OfmTheme.typography.itemTitle,
        navigationIcon = {
            OfmIconButton(onBack) {
                OfmIcon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(UiR.string.ui_back))
            }
        },
        actions = {
            if (onCopyAll != null) {
                OfmIconButton(onCopyAll) {
                    OfmIcon(Icons.Outlined.ContentCopy, stringResource(R.string.rd_copy_all))
                }
            }
            OfmIconButton(onOpen) {
                OfmIcon(Icons.AutoMirrored.Outlined.OpenInNew, stringResource(UiR.string.ui_open_with))
            }
        }
    )
}

@Composable
private fun rememberCopyAll(): (String) -> Unit {
    val ctx = LocalContext.current
    val snack = LocalSnack.current
    val scope = rememberCoroutineScope()
    val copied = stringResource(R.string.rd_copied)
    val tooLarge = stringResource(R.string.rd_copy_too_large)
    return { value ->
        val clipboard = ctx.getSystemService(android.content.ClipboardManager::class.java)
        // The clipboard crosses processes; a huge clip throws instead of copying.
        val done = runCatching {
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("doc", value))
        }.isSuccess
        scope.launch {
            if (done) snack.show(copied, SnackKind.SUCCESS) else snack.show(tooLarge, SnackKind.ERROR)
        }
    }
}
