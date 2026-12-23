package org.openfilemanager.reader

import org.openfilemanager.core.AppDispatchers
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.withContext
import org.openfilemanager.core.DocFormatException
import org.openfilemanager.core.DocTextExtractor
import org.openfilemanager.ui.R as UiR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LegacyDocScreen(path: String, openWithSystem: (android.content.Context, String) -> Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val file = remember(path) { File(path) }
    var text by remember(path) { mutableStateOf<String?>(null) }
    var error by remember(path) { mutableStateOf<Int?>(null) }

    BackHandler(onBack = onBack)
    LaunchedEffect(path) {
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

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(UiR.string.ui_back)) } },
                actions = { IconButton({ openWithSystem(ctx, path) }) { Icon(Icons.AutoMirrored.Outlined.OpenInNew, stringResource(UiR.string.ui_open_with)) } }
            )
        }
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            val t = text
            val e = error
            when {
                t != null -> SelectionContainer {
                    Text(
                        t, style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)
                    )
                }
                e != null -> Text(
                    stringResource(e), color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.align(Alignment.Center).padding(24.dp)
                )
                else -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
        }
    }
}
