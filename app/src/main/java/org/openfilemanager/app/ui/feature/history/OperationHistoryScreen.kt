package org.openfilemanager.app.ui.feature.history

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.app.R
import org.openfilemanager.app.ui.components.EmptyState
import org.openfilemanager.app.ui.components.OfmTopBar as AppTopBar
import org.openfilemanager.app.ui.components.TopBarAction
import org.openfilemanager.app.ui.components.kindIcon
import org.openfilemanager.app.ui.components.kindLabelRes
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.core.OpKind
import org.openfilemanager.ops.history.OperationHistoryEntry
import org.openfilemanager.ops.history.OperationOutcomeState
import org.openfilemanager.ui.common.LocalSnack
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.OfmCircularProgress
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.OfmDivider
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.SnackKind
import org.openfilemanager.ui.layout.OfmScaffold
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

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
    val clearAction = TopBarAction(Icons.Outlined.DeleteSweep, R.string.ui_op_history_clear) { confirmClear = true }

    OfmScaffold(
        topBar = {
            AppTopBar(
                title = stringResource(R.string.ui_op_history),
                onBack = onBack,
                actions = if (listing.isNullOrEmpty()) emptyList() else listOf(clearAction)
            )
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val current = listing
            when {
                current == null -> OfmCircularProgress(Modifier.align(Alignment.Center))
                current.isEmpty() -> EmptyState(
                    Icons.Outlined.History,
                    stringResource(R.string.ui_op_history_empty),
                    Modifier.align(Alignment.Center)
                )
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Spacing.xl)) {
                    // Keyed from the oldest end, so appending an entry keeps the others' keys.
                    itemsIndexed(current.asReversed(), key = { i, _ -> current.size - i }) { i, entry ->
                        HistoryEntryRow(entry)
                        if (i < current.lastIndex) OfmDivider(color = OfmTheme.colors.borderDecorative)
                    }
                }
            }
        }
    }

    if (confirmClear) {
        OfmDialog(
            title = stringResource(R.string.ui_op_history_clear_title),
            onDismiss = { confirmClear = false },
            text = { OfmText(stringResource(R.string.ui_op_history_clear_body)) },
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
private fun outcomeColor(state: OperationOutcomeState) = when (state) {
    OperationOutcomeState.COMPLETED -> OfmTheme.colors.success
    OperationOutcomeState.PARTIAL -> OfmTheme.colors.warning
    OperationOutcomeState.FAILED -> OfmTheme.colors.danger
    OperationOutcomeState.CANCELLED -> OfmTheme.colors.textSecondary
}

@Composable
private fun HistoryEntryRow(entry: OperationHistoryEntry) {
    val kind = kindOfName(entry.kind)
    val kindLabel = stringResource(kindLabelRes(kind))
    val outcomeLabel = stringResource(outcomeLabelRes(entry.state))
    Column(Modifier.fillMaxWidth().padding(horizontal = Dim.Gutter + Spacing.xs, vertical = Spacing.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OfmIcon(kindIcon(kind), kindLabel, tint = OfmTheme.colors.accent)
            Spacer(Modifier.width(Spacing.md))
            Column(Modifier.weight(1f)) {
                OfmText(kindLabel, style = OfmTheme.typography.itemTitle)
                OfmText(
                    outcomeLabel,
                    style = OfmTheme.typography.supporting,
                    color = outcomeColor(entry.state)
                )
            }
        }
        Spacer(Modifier.height(Spacing.xs))
        OfmText(
            stringResource(R.string.ui_recovery_center_counts, entry.ok, entry.failed, entry.skipped),
            style = OfmTheme.typography.supporting,
            color = OfmTheme.colors.textSecondary
        )
        OfmText(
            DateUtils.getRelativeTimeSpanString(entry.finishedAt).toString(),
            style = OfmTheme.typography.supporting,
            color = OfmTheme.colors.textSecondary
        )
    }
}
