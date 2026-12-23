package org.openfilemanager.app.usecase

import org.openfilemanager.app.platform.AppLog
import org.openfilemanager.core.JournalRenameAdapter
import org.openfilemanager.core.OpJournal
import org.openfilemanager.core.OpMessage
import org.openfilemanager.core.OpState
import org.openfilemanager.core.RenameEngine
import org.openfilemanager.core.RenameOutcome
import org.openfilemanager.core.RenameStep
import java.nio.file.Path
import java.util.UUID

class RenameCoordinator(
    private val journal: OpJournal,
    // Bulk renames deliver their feedback synchronously via snackbar
    // (UiEvent.RenameDone / sayResult), so their journal result must be
    // acknowledged immediately to prevent a post-restart replay.
    private val acknowledgeDeliveredResult: (String) -> Unit = {}
) {

    fun execute(
        dir: Path,
        renames: List<Pair<String, String>>,
        opId: String = UUID.randomUUID().toString().take(8)
    ): RenameOutcome {
        val steps = RenameEngine.plan(dir, renames, opId)
        return runJournaled(steps, opId, message = OpMessage.BulkRename)
    }

    fun executeUndo(
        done: List<RenameStep>,
        opId: String = UUID.randomUUID().toString().take(8)
    ): RenameOutcome =
        runJournaled(RenameEngine.undoSteps(done), opId, message = OpMessage.BulkRenameUndo)

    private fun runJournaled(steps: List<RenameStep>, opId: String, message: OpMessage): RenameOutcome {
        if (steps.isEmpty()) return RenameOutcome.Success(emptyList())

        val adapter = JournalRenameAdapter(journal, opId, steps)
        try {
            adapter.begin()
        } catch (t: Exception) {
            return RenameOutcome.Failure(t, rolledBack = true)
        }

        val outcome = RenameEngine.execute(steps, adapter)
        when (outcome) {
            is RenameOutcome.Success -> runCatching {
                journal.finishOp(opId, OpState.FINISHED, outcome.steps.size, 0, 0, message.encode())
            }.onSuccess { acknowledgeDeliveredResult(opId) }
            is RenameOutcome.Failure -> {
                if (outcome.rolledBack) {
                    AppLog.e(
                        "rename",
                        "bulk rename rolled back: ${outcome.cause.message ?: outcome.cause.javaClass.simpleName}",
                        outcome.cause
                    )
                    val finished = runCatching {
                        journal.finishOp(
                            opId, OpState.FAILED, 0, steps.size, 0,
                            OpMessage.BulkRenameRolledBack.encode()
                        )
                    }
                    if (finished.isFailure) {
                        runCatching { journal.remove(opId) }
                    } else {
                        acknowledgeDeliveredResult(opId)
                    }
                }
            }
        }
        return outcome
    }
}
