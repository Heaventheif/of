package org.openfilemanager.app.ui.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import org.openfilemanager.ui.components.OfmIcon
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.app.R
import org.openfilemanager.app.appContainer
import org.openfilemanager.app.ops.FileOperationService
import org.openfilemanager.app.platform.AppLog
import org.openfilemanager.app.ui.components.kindLabelRes
import org.openfilemanager.app.usecase.ArchiveConflicts
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.core.ConflictDecision
import org.openfilemanager.core.ConflictPolicy
import org.openfilemanager.core.OpKind
import org.openfilemanager.ops.OpRecoveryActions
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.common.LocalSnack
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.OfmCheckbox
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.OfmTextButton
import org.openfilemanager.ui.components.SnackKind
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

@Composable
internal fun ConflictHost() {
    val ctx = LocalContext.current
    val fromOps by ctx.appContainer.opsCenter.conflict.collectAsStateWithLifecycle()
    val fromArchive by ArchiveConflicts.pending.collectAsStateWithLifecycle()
    val p = fromOps?.takeIf { !it.deferred.isCompleted }
        ?: fromArchive?.takeIf { !it.deferred.isCompleted }
        ?: return
    // rememberSaveable: the "apply to all" choice must survive rotation
    // while the same conflict dialog is showing.
    var all by rememberSaveable(p.request) { mutableStateOf(false) }
    fun answer(policy: ConflictPolicy) { p.deferred.complete(ConflictDecision(policy, all)) }
    fun dismissOnce() { p.deferred.complete(ConflictDecision(ConflictPolicy.SKIP, false)) }
    val src = BidiText.wrap(p.request.source.fileName?.toString() ?: p.request.source.toString())
    val dst = BidiText.wrap(p.request.target.fileName?.toString() ?: p.request.target.toString())
    OfmDialog(
        title = stringResource(R.string.file_ops_conflict_title),
        onDismiss = { dismissOnce() },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OfmText(stringResource(R.string.file_ops_conflict_message, src, dst))
                Row(
                    Modifier.fillMaxWidth().padding(top = Spacing.sm).heightIn(min = 48.dp)
                        .toggleable(value = all, role = Role.Checkbox, onValueChange = { all = it }),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OfmCheckbox(all, null)
                    OfmText(stringResource(R.string.file_ops_conflict_apply_all), Modifier.padding(start = Spacing.sm))
                }
                if (p.request.isDirectory || p.request.canMerge) {
                    Row(Modifier.padding(vertical = Spacing.sm), verticalAlignment = Alignment.Top) {
                        OfmIcon(Icons.Outlined.WarningAmber, null, tint = OfmTheme.colors.warning)
                        OfmText(
                            stringResource(R.string.file_ops_conflict_replace_folder_warning),
                            color = OfmTheme.colors.warning,
                            modifier = Modifier.padding(start = Spacing.sm).weight(1f)
                        )
                    }
                }
                // Four choices do not fit the dialog's three button slots.
                ConflictChoice(R.string.file_ops_conflict_replace, destructive = true) {
                    answer(ConflictPolicy.REPLACE)
                }
                if (p.request.canMerge) {
                    ConflictChoice(R.string.file_ops_conflict_merge) { answer(ConflictPolicy.MERGE) }
                }
                ConflictChoice(R.string.file_ops_conflict_keep_both) { answer(ConflictPolicy.KEEP_BOTH) }
                ConflictChoice(R.string.file_ops_conflict_skip) { answer(ConflictPolicy.SKIP) }
            }
        }
    )
}

@Composable
private fun ConflictChoice(label: Int, destructive: Boolean = false, onClick: () -> Unit) {
    OfmTextButton(
        stringResource(label), onClick,
        modifier = Modifier.fillMaxWidth(),
        color = if (destructive) OfmTheme.colors.danger else OfmTheme.colors.accent
    )
}

@Composable
internal fun RecoveryHost() {
    val ctx = LocalContext.current
    val container = ctx.appContainer
    val opsCenter = container.opsCenter
    val recoverable by opsCenter.recoverable.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) opsCenter.requestRecoveryCheck()
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val op = recoverable.firstOrNull() ?: return
    var postponed by rememberSaveable(op.id) { mutableStateOf(false) }
    if (postponed) return
    val snack = LocalSnack.current
    val failedMessage = stringResource(R.string.ui_recovery_failed)
    var busy by remember(op.id) { mutableStateOf(false) }

    fun act(resume: Boolean) {
        if (busy) return
        busy = true
        val opId = op.id
        container.processScope.launch {
            var err: String? = null
            try {
                withContext(AppDispatchers.io) {
                    // Same lock as running operations: a user-driven recovery
                    // decision (resume/rollback) must not move files while an
                    // operation is between two of its own steps.
                    opsCenter.withOpLock {
                        err = OpRecoveryActions.resolveForJournal(
                            container.opsCenter.journal, op, resume,
                            resumeRequest = { request ->
                                org.openfilemanager.app.ops.FileOperationService.enqueue(ctx, request)
                            },
                            onResultDelivered = container.opsCenter::acknowledgeDeliveredResult
                        )
                    }
                    if (err == null && resume) container.opsCenter.markResumeDispatched(op.id)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("ops", "recovery decision failed for op ${op.id}", e)
                err = e.message ?: e.javaClass.simpleName
            }
            withContext(AppDispatchers.main) {
                if (err != null) {
                    AppLog.e("ops", "recovery decision failed for op $opId: $err")
                    snack.show(failedMessage, SnackKind.ERROR)
                }
                // Reset busy so the user can retry after a failure instead of
                // the dialog staying permanently disabled.
                busy = false
                opsCenter.dismissRecoverable(opId)
                opsCenter.requestRecoveryCheck()
            }
        }
    }

    val kindLabel = stringResource(kindLabelRes(op.kind))
    val src = BidiText.wrap(op.sources.firstOrNull() ?: op.targetDir)
    val dst = BidiText.wrap(op.targetDir.ifEmpty { op.sources.firstOrNull() ?: "" })
    OfmDialog(
        title = stringResource(R.string.ui_recovery_title),
        onDismiss = { postponed = true },
        neutral = DialogAction(stringResource(R.string.ui_recovery_later), { postponed = true }),
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OfmText(stringResource(R.string.ui_recovery_message, kindLabel, src, dst))
                Spacer(Modifier.height(Spacing.sm))
                OfmText(
                    stringResource(R.string.ui_recovery_counts, op.ok, op.failed, op.skipped),
                    style = OfmTheme.typography.supporting,
                    color = OfmTheme.colors.textSecondary
                )
            }
        },
        confirm = DialogAction(
            stringResource(if (op.kind == OpKind.RENAME) R.string.ui_recovery_complete_rename else R.string.ui_recovery_resume),
            { act(resume = true) },
            enabled = !busy
        ),
        dismiss = DialogAction(
            stringResource(if (op.kind == OpKind.RENAME) R.string.ui_recovery_revert_rename else R.string.ui_recovery_cancel),
            { act(resume = false) },
            enabled = !busy
        )
    )
}
