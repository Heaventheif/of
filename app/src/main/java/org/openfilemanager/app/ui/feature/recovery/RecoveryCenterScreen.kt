@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package org.openfilemanager.app.ui.feature.recovery

import org.openfilemanager.ui.components.DialogMessage
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.text.style.TextOverflow
import org.openfilemanager.ui.uiStartAlign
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
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import org.openfilemanager.app.ops.FileOperationService
import org.openfilemanager.app.platform.AppLog
import org.openfilemanager.app.recovery.RecoveryCenterModel
import org.openfilemanager.app.ui.components.EmptyState
import org.openfilemanager.app.ui.components.OfmTopBar
import org.openfilemanager.app.ui.components.kindIcon
import org.openfilemanager.app.ui.components.kindLabelRes
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.core.OpKind
import org.openfilemanager.core.OpRecord
import org.openfilemanager.ops.RecoveryOutcome
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.common.LocalSnack
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.OfmCircularProgress
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.OfmDivider
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.OfmTextButton
import org.openfilemanager.ui.components.SnackKind
import org.openfilemanager.ui.layout.OfmScaffold
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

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

    OfmScaffold(
        topBar = {
            OfmTopBar(title = stringResource(R.string.ui_recovery_center), onBack = onBack)
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val current = listing
            when {
                current == null -> Column(
                    Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    OfmCircularProgress()
                    Spacer(Modifier.height(Spacing.md))
                    OfmText(
                        stringResource(R.string.ui_recovery_center_loading),
                        style = OfmTheme.typography.body,
                        color = OfmTheme.colors.textSecondary
                    )
                }
                current.error != null -> Column(
                    Modifier.align(Alignment.Center).padding(Spacing.xl),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    OfmText(
                        stringResource(R.string.ui_recovery_center_error),
                        style = OfmTheme.typography.body,
                        color = OfmTheme.colors.textSecondary
                    )
                    Spacer(Modifier.height(Spacing.md))
                    OfmTextButton({ refreshKey++ }) { OfmText(stringResource(R.string.ui_recovery_center_retry)) }
                }
                // A failed scan must stay visible (with Retry) even when nothing was found.
                current.ops.isEmpty() && recoveryStatus !is RecoveryOutcome.Failed -> EmptyState(
                    Icons.Outlined.Restore,
                    stringResource(R.string.ui_recovery_center_empty),
                    Modifier.align(Alignment.Center)
                )
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Spacing.xl)) {
                    val failedStatus = recoveryStatus as? RecoveryOutcome.Failed
                    if (failedStatus != null) {
                        item(key = "recovery-scan-failure") {
                            Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.sm)) {
                                OfmText(
                                    stringResource(
                                        R.string.recovery_failed,
                                        failedStatus.cause.message ?: failedStatus.cause.javaClass.simpleName
                                    ),
                                    style = OfmTheme.typography.body,
                                    color = OfmTheme.colors.danger
                                )
                                OfmTextButton({
                                    refreshKey++
                                    opsCenter.requestRecoveryCheck()
                                }) { OfmText(stringResource(R.string.ui_recovery_center_retry)) }
                            }
                        }
                    }
                    itemsIndexed(current.ops, key = { _, op -> op.id }) { index, op ->
                        val route = remember(op.id) { model.routeOf(op) }
                        RecoveryEntryRow(
                            op = op,
                            route = route,
                            busy = busyFor == op.id,
                            onResume = { decide(op, resume = true) },
                            onRollBack = { decide(op, resume = false) },
                            onDismissRequest = { confirmDismissFor = op }
                        )
                        if (index < current.ops.lastIndex) OfmDivider(color = OfmTheme.colors.borderDecorative)
                    }
                }
            }
        }
    }

    confirmDismissFor?.let { op ->
        OfmDialog(
            title = stringResource(R.string.ui_recovery_center_dismiss_title),
            onDismiss = { confirmDismissFor = null },
            text = {
                DialogMessage(
                    stringResource(kindLabelRes(op.kind)) + "\n" +
                        stringResource(R.string.ui_recovery_center_counts, op.ok, op.failed, op.skipped) + "\n\n" +
                        stringResource(R.string.ui_recovery_center_dismiss_body)
                )
            },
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
    Column(Modifier.fillMaxWidth().padding(horizontal = Dim.Gutter + Spacing.xs, vertical = Spacing.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OfmIcon(kindIcon(op.kind), kindLabel, tint = OfmTheme.colors.accent)
            Spacer(Modifier.width(Spacing.md))
            Column(Modifier.weight(1f)) {
                OfmText(kindLabel, style = OfmTheme.typography.itemTitle)
                OfmText(
                    stringResource(
                        R.string.ui_recovery_center_from_to,
                        BidiText.wrap(route.first),
                        BidiText.wrap(route.second)
                    ),
                    textAlign = uiStartAlign(),
                    modifier = Modifier.fillMaxWidth(),
                    style = OfmTheme.typography.supporting,
                    color = OfmTheme.colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.height(Spacing.xs))
        OfmText(
            stringResource(R.string.ui_recovery_center_counts, op.ok, op.failed, op.skipped),
            style = OfmTheme.typography.supporting,
            color = OfmTheme.colors.textSecondary
        )
        OfmText(
            DateUtils.getRelativeTimeSpanString(op.createdAt).toString(),
            style = OfmTheme.typography.supporting,
            color = OfmTheme.colors.textSecondary
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            OfmTextButton(onResume, enabled = !busy) { OfmText(stringResource(resumeLabelRes(op.kind))) }
            OfmTextButton(onRollBack, enabled = !busy) { OfmText(stringResource(rollBackLabelRes(op.kind))) }
            OfmTextButton(onDismissRequest, enabled = !busy, color = OfmTheme.colors.danger) {
                OfmText(stringResource(R.string.ui_recovery_center_dismiss))
            }
        }
    }
}
