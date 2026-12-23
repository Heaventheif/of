package org.openfilemanager.app.ui.feature.history

import org.openfilemanager.core.AppDispatchers
import androidx.activity.compose.BackHandler
import org.openfilemanager.app.ui.components.kindIcon
import org.openfilemanager.app.ui.components.kindLabelRes
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.app.R
import org.openfilemanager.ops.history.OperationHistoryEntry
import org.openfilemanager.ops.history.OperationOutcomeState
import org.openfilemanager.app.ui.components.EmptyState
import org.openfilemanager.core.OpKind
import org.openfilemanager.ui.common.LocalSnack
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.SnackKind
import org.openfilemanager.ui.components.show
import org.openfilemanager.ui.theme.Dim

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OperationHistoryScreen(
    store: org.openfilemanager.ops.history.OperationHistoryStore,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val snack = LocalSnack.current
    val scope = rememberCoroutineScope()
    var listing by remember { mutableStateOf<List<OperationHistoryEntry>?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }

    LaunchedEffect(refreshKey) {
        listing = null
        listing = withContext(AppDispatchers.io) { store.entries() }
    }

    val clearedText = stringResource(R.string.ui_op_history_cleared)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.ui_op_history)) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.ui_back)) } },
                actions = {
                    IconButton(onClick = { confirmClear = true }) {
                        Icon(Icons.Outlined.DeleteSweep, stringResource(R.string.ui_op_history_clear))
                    }
                }
            )
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val current = listing
            when {
                current == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                current.isEmpty() -> EmptyState(
                    Icons.Outlined.History,
                    stringResource(R.string.ui_op_history_empty),
                    Modifier.align(Alignment.Center)
                )
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    itemsIndexed(current.asReversed()) { _, entry ->
                        HistoryEntryRow(entry)
                    }
                }
            }
        }
    }

    if (confirmClear) {
        OfmDialog(
            title = stringResource(R.string.ui_op_history_clear_title),
            onDismiss = { confirmClear = false },
            text = { Text(stringResource(R.string.ui_op_history_clear_body)) },
            confirm = DialogAction(stringResource(R.string.ui_op_history_clear), {
                confirmClear = false
                scope.launch {
                    withContext(AppDispatchers.io) { store.clear() }
                    refreshKey++
                    snack.show(clearedText, SnackKind.SUCCESS)
                }
            }, destructive = true),
            dismiss = DialogAction(stringResource(R.string.ui_cancel), { confirmClear = false })
        )
    }
}

private fun kindOfName(name: String?): OpKind? =
    name?.let { n -> runCatching { OpKind.valueOf(n) }.getOrNull() }

private fun outcomeLabelRes(state: OperationOutcomeState): Int = when (state) {
    OperationOutcomeState.COMPLETED -> R.string.ui_op_history_outcome_completed
    OperationOutcomeState.PARTIAL -> R.string.ui_op_history_outcome_partial
    OperationOutcomeState.FAILED -> R.string.ui_op_history_outcome_failed
    OperationOutcomeState.CANCELLED -> R.string.ui_op_history_outcome_cancelled
}

@Composable
private fun HistoryEntryRow(entry: OperationHistoryEntry) {
    val kind = kindOfName(entry.kind)
    val kindLabel = stringResource(kindLabelRes(kind))
    val outcomeLabel = stringResource(outcomeLabelRes(entry.state))
    Column(Modifier.fillMaxWidth().padding(horizontal = Dim.Gutter + 4.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(kindIcon(kind), kindLabel, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(kindLabel, style = MaterialTheme.typography.titleSmall)
                Text(
                    outcomeLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (entry.state == OperationOutcomeState.FAILED) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.ui_recovery_center_counts, entry.ok, entry.failed, entry.skipped),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            DateUtils.getRelativeTimeSpanString(entry.finishedAt).toString(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}
