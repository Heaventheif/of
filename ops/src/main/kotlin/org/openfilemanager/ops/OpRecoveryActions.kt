package org.openfilemanager.ops
import org.openfilemanager.core.OpJournal
import org.openfilemanager.core.OpKind
import org.openfilemanager.core.OpRecovery
import org.openfilemanager.core.OpRecord
import org.openfilemanager.core.OpMessage
import org.openfilemanager.core.OpState
object OpRecoveryActions {

    const val TEMP_MIN_AGE_MS = 60_000L

    fun resolveForJournal(
        journal: OpJournal,
        op: OpRecord,
        resume: Boolean,
        resumeRequest: (OpRequest.Resume) -> Boolean,
        /** Called after a synchronous recovery finished the journal record. */
        onResultDelivered: ((String) -> Unit)? = null
    ): String? {
        val live = journal.op(op.id) ?: return "no journal record for ${op.id}"
        return when {
            op.kind == OpKind.RENAME -> {
                val error = OpRecovery.recoverRename(journal, op.id, complete = resume).errors.firstOrNull()
                // Acknowledge only a rename recovery that genuinely finished:
                // a failed or stranded one stays recoverable, and its result
                // must stay visible instead of being acknowledged away.
                val finished = error == null && journal.op(op.id)?.state == OpState.FINISHED
                if (finished) onResultDelivered?.invoke(op.id)
                error
            }

            resume -> {
                if (live.state != OpState.RUNNING && live.state != OpState.INTERRUPTED) {
                    "operation ${op.id} is already ${live.state.name.lowercase()}"
                } else {
                    runCatching { OpRecovery.cleanupTemps(journal, live, minAgeMs = TEMP_MIN_AGE_MS) }
                    if (resumeRequest(OpRequest.Resume(op.id))) null else "queue failed"
                }
            }

            else -> {
                if (live.state == OpState.RUNNING || live.state == OpState.INTERRUPTED) {
                    runCatching { OpRecovery.cleanupTemps(journal, live, minAgeMs = TEMP_MIN_AGE_MS) }
                    journal.finishOp(
                        op.id, OpState.CANCELLED, live.ok, live.failed, live.skipped,
                        // Typed code in the journal; localized via CoreMessageResolver
                        // (core_op_cancelled) instead of a hard-coded Arabic literal.
                        OpMessage.Cancelled.encode()
                    )
                }
                null
            }
        }
    }
}
