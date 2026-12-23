package org.openfilemanager.app.ui.feature.recovery

import org.openfilemanager.core.AppDispatchers
import androidx.activity.compose.BackHandler
import org.openfilemanager.app.ui.components.kindIcon
import org.openfilemanager.app.ui.components.kindLabelRes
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.text.format.DateUtils
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.app.platform.AppLog
import org.openfilemanager.app.ops.FileOperationService
import org.openfilemanager.ops.RecoveryOutcome
import org.openfilemanager.app.R
import org.openfilemanager.app.recovery.RecoveryCenterModel
import org.openfilemanager.app.ui.components.EmptyState
import org.openfilemanager.core.OpKind
import org.openfilemanager.core.OpRecord
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.common.LocalSnack
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.SnackKind
import org.openfilemanager.ui.components.show
import org.openfilemanager.ui.theme.Dim

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecoveryCenterScreen(
    opsCenter: org.openfilemanager.ops.OpsCenter,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val snack = LocalSnack.current
    val scope = rememberCoroutineScope()
    val model = remember { RecoveryCenterModel(opsCenter.journal, opsCenter::acknowledgeDeliveredResult) }
    var listing by remember { mutableStateOf<RecoveryCenterModel.Listing?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var busyFor by remember { mutableStateOf<String?>(null) }
    var confirmDismissFor by remember { mutableStateOf<OpRecord?>(null) }
    val recoveryStatus by opsCenter.recoveryStatus.collectAsState()

    LaunchedEffect(refreshKey) {
        listing = null
        val loaded = withContext(AppDispatchers.io) {
            model.load(activeOpIds = opsCenter.activeOps(), serviceBusy = opsCenter.hasActiveServiceWork())
        }
        listing = loaded.copy(ops = loaded.ops.filterNot { opsCenter.isResumeDispatched(it.id) })
    }

    val failedText = stringResource(R.string.ui_recovery_failed)
    val dismissedText = stringResource(R.string.ui_recovery_center_dismissed)
    val resumedText = stringResource(R.string.ui_recovery_center_resumed)
    val rolledBackText = stringResource(R.string.ui_recovery_center_rolled_back)

    fun removeFromView(opId: String) {
        listing = listing?.let { it.copy(ops = it.ops.filterNot { e -> e.id == opId }) }
    }

    fun decide(op: OpRecord, resume: Boolean) {
        if (busyFor != null) return
        busyFor = op.id
        val opId = op.id
        scope.launch {
            val err = withContext(AppDispatchers.io) {
                // Same lock as running operations: recovery decisions must not
                // move files while an operation is between two of its steps.
                opsCenter.withOpLock {
                    if (resume) model.resume(opId) { FileOperationService.enqueue(ctx, it) }
                    else model.rollBack(opId) { FileOperationService.enqueue(ctx, it) }
                }
            }
            busyFor = null
            if (err == null) {
                removeFromView(opId)
                if (resume) opsCenter.markResumeDispatched(opId) else opsCenter.dismissRecoverable(opId)
                opsCenter.requestRecoveryCheck()
                snack.show(if (resume) resumedText else rolledBackText, SnackKind.SUCCESS)
            } else {
                AppLog.e("ops", "recovery-center decision failed for op $opId: $err")
                snack.show(failedText, SnackKind.ERROR)
            }
        }
    }

    fun removeConfirmed(op: OpRecord) {
        if (busyFor != null) return
        busyFor = op.id
        val opId = op.id
        scope.launch {
            val err = withContext(AppDispatchers.io) {
                opsCenter.withOpLock {
                    model.dismiss(opId, confirmed = true) { FileOperationService.enqueue(ctx, it) }
                }
            }
            busyFor = null
            if (err == null) {
                removeFromView(opId)
                opsCenter.dismissRecoverable(opId)
                opsCenter.requestRecoveryCheck()
                snack.show(dismissedText, SnackKind.SUCCESS)
            } else {
                AppLog.e("ops", "recovery-center decision failed for op $opId: $err")
                snack.show(failedText, SnackKind.ERROR)
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.ui_recovery_center)) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.ui_back)) } }
            )
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val current = listing
            when {
                current == null -> Column(
                    Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text(
                        stringResource(R.string.ui_recovery_center_loading),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                current.error != null -> Column(
                    Modifier.align(Alignment.Center).padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        stringResource(R.string.ui_recovery_center_error),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    TextButton({ refreshKey++ }) { Text(stringResource(R.string.ui_recovery_center_retry)) }
                }
                current.ops.isEmpty() -> EmptyState(
                    Icons.Outlined.Restore,
                    stringResource(R.string.ui_recovery_center_empty),
                    Modifier.align(Alignment.Center)
                )
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    val failedStatus = recoveryStatus as? RecoveryOutcome.Failed
                    if (failedStatus != null) {
                        item(key = "recovery-scan-failure") {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                                Text(
                                    stringResource(
                                        R.string.recovery_failed,
                                        failedStatus.cause.message ?: failedStatus.cause.javaClass.simpleName
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                                TextButton({
                                    refreshKey++
                                    opsCenter.requestRecoveryCheck()
                                }) { Text(stringResource(R.string.ui_recovery_center_retry)) }
                            }
                        }
                    }
                    items(current.ops, key = { it.id }) { op ->
                        val route = remember(op.id) { model.routeOf(op) }
                        RecoveryEntryRow(
                            op = op,
                            route = route,
                            busy = busyFor == op.id,
                            onResume = { decide(op, resume = true) },
                            onRollBack = { decide(op, resume = false) },
                            onDismissRequest = { confirmDismissFor = op }
                        )
                    }
                }
            }
        }
    }

    confirmDismissFor?.let { op ->
        OfmDialog(
            title = stringResource(R.string.ui_recovery_center_dismiss_title),
            onDismiss = { confirmDismissFor = null },
            text = { Text(stringResource(R.string.ui_recovery_center_dismiss_body)) },
            confirm = DialogAction(stringResource(R.string.ui_recovery_center_dismiss), {
                confirmDismissFor = null
                removeConfirmed(op)
            }, destructive = true),
            dismiss = DialogAction(stringResource(R.string.ui_cancel), { confirmDismissFor = null })
        )
    }
}

private fun resumeLabelRes(kind: OpKind): Int =
    if (kind == OpKind.RENAME) R.string.ui_recovery_complete_rename else R.string.ui_recovery_resume

private fun rollBackLabelRes(kind: OpKind): Int =
    if (kind == OpKind.RENAME) R.string.ui_recovery_revert_rename else R.string.ui_recovery_cancel

@Composable
private fun RecoveryEntryRow(
    op: OpRecord,
    route: Pair<String, String>,
    busy: Boolean,
    onResume: () -> Unit,
    onRollBack: () -> Unit,
    onDismissRequest: () -> Unit
) {
    val kindLabel = stringResource(kindLabelRes(op.kind))
    Column(Modifier.fillMaxWidth().padding(horizontal = Dim.Gutter + 4.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(kindIcon(op.kind), kindLabel, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(kindLabel, style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(
                        R.string.ui_recovery_center_from_to,
                        BidiText.wrap(route.first),
                        BidiText.wrap(route.second)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.ui_recovery_center_counts, op.ok, op.failed, op.skipped),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            DateUtils.getRelativeTimeSpanString(op.createdAt).toString(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row {
            TextButton(onResume, enabled = !busy) { Text(stringResource(resumeLabelRes(op.kind))) }
            TextButton(onRollBack, enabled = !busy) { Text(stringResource(rollBackLabelRes(op.kind))) }
            TextButton(onDismissRequest, enabled = !busy) { Text(stringResource(R.string.ui_recovery_center_dismiss)) }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}
