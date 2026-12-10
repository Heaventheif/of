package org.openfilemanager.app.usecase

import org.openfilemanager.app.platform.AppLog
import org.openfilemanager.core.JournalRenameAdapter
import org.openfilemanager.core.OpJournal
import org.openfilemanager.core.OpState
import org.openfilemanager.core.RenameEngine
import org.openfilemanager.core.RenameOutcome
import org.openfilemanager.core.RenameStep
import java.nio.file.Path
import java.util.UUID

internal object RenameJournalMessages {
    const val BULK_RENAME = "BULK_RENAME"
    const val BULK_RENAME_UNDO = "BULK_RENAME_UNDO"
    const val BULK_RENAME_ROLLED_BACK = "BULK_RENAME_ROLLED_BACK"
}

class RenameCoordinator(private val journal: OpJournal) {

    fun execute(
        dir: Path,
        renames: List<Pair<String, String>>,
        opId: String = UUID.randomUUID().toString().take(8)
    ): RenameOutcome {
        val steps = RenameEngine.plan(dir, renames, opId)
        return runJournaled(steps, opId, kindLabel = RenameJournalMessages.BULK_RENAME)
    }

    fun executeUndo(
        done: List<RenameStep>,
        opId: String = UUID.randomUUID().toString().take(8)
    ): RenameOutcome =
        runJournaled(RenameEngine.undoSteps(done), opId, kindLabel = RenameJournalMessages.BULK_RENAME_UNDO)

    private fun runJournaled(steps: List<RenameStep>, opId: String, kindLabel: String): RenameOutcome {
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
                journal.finishOp(opId, OpState.FINISHED, outcome.steps.size, 0, 0, kindLabel)
            }
            is RenameOutcome.Failure -> {
                if (outcome.rolledBack) {
                    AppLog.e(
                        "rename",
                        "bulk rename rolled back: ${outcome.cause.message ?: outcome.cause.javaClass.simpleName}",
                        outcome.cause
                    )
                    try {
                        journal.finishOp(
                            opId, OpState.FAILED, 0, steps.size, 0,
                            RenameJournalMessages.BULK_RENAME_ROLLED_BACK
                        )
                    } catch (_: Exception) {
                        runCatching { journal.remove(opId) }
                    }
                }
            }
        }
        return outcome
    }
}
