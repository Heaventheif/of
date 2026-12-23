package org.openfilemanager.app.recovery

import org.openfilemanager.ops.OpRecoveryActions
import org.openfilemanager.ops.OpRequest
import org.openfilemanager.core.OpJournal
import org.openfilemanager.core.OpKind
import org.openfilemanager.core.OpRecovery
import org.openfilemanager.core.OpRecord

internal class RecoveryCenterModel(
    private val journal: OpJournal,
    private val acknowledgeDeliveredResult: (String) -> Unit = {}
) {

    data class Listing(val ops: List<OpRecord>, val error: String? = null)

    fun load(
        activeOpIds: Set<String> = emptySet(),
        serviceBusy: Boolean = false,
        resumeDispatched: Set<String> = emptySet()
    ): Listing {
        val ops = runCatching { journal.ops() }
            .getOrElse { return Listing(emptyList(), it.message ?: it.javaClass.simpleName) }
        val recoverable = runCatching {
            OpRecovery.recoverableOps(ops, activeOpIds, serviceBusy)
        }.getOrElse { return Listing(emptyList(), it.message ?: it.javaClass.simpleName) }
        return Listing(recoverable.filterNot { it.id in resumeDispatched })
    }

    fun routeOf(op: OpRecord): Pair<String, String> =
        if (op.kind == OpKind.RENAME) {
            val first = runCatching { journal.items(op.id).firstOrNull() }.getOrNull()
            (first?.src ?: "") to (first?.dst ?: "")
        } else {
            (op.sources.firstOrNull() ?: op.targetDir) to op.targetDir
        }

    fun resume(opId: String, resumeRequest: (OpRequest.Resume) -> Boolean): String? =
        resolve(opId, resume = true, resumeRequest)

    fun rollBack(opId: String, resumeRequest: (OpRequest.Resume) -> Boolean): String? =
        resolve(opId, resume = false, resumeRequest)

    fun dismiss(opId: String, confirmed: Boolean, resumeRequest: (OpRequest.Resume) -> Boolean): String? {
        if (!confirmed) return null
        return resolve(opId, resume = false, resumeRequest)
    }

    private fun resolve(opId: String, resume: Boolean, resumeRequest: (OpRequest.Resume) -> Boolean): String? {
        val op = runCatching { journal.op(opId) }.getOrNull()
            ?: return "no journal record for $opId"
        return OpRecoveryActions.resolveForJournal(
            journal, op, resume, resumeRequest,
            onResultDelivered = acknowledgeDeliveredResult
        )
    }
}
