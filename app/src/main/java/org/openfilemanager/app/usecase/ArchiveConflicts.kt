package org.openfilemanager.app.usecase

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.openfilemanager.core.ConflictDecision
import org.openfilemanager.core.ConflictRequest
import org.openfilemanager.ops.PendingConflict

/**
 * Name clashes raised while editing an archive. Kept apart from the file-operation
 * conflict in OpsCenter so a background operation cannot overwrite or dismiss it.
 */
object ArchiveConflicts {
    private val gate = Mutex()
    private val current = MutableStateFlow<PendingConflict?>(null)
    val pending: StateFlow<PendingConflict?> = current.asStateFlow()

    suspend fun ask(request: ConflictRequest): ConflictDecision = gate.withLock {
        val deferred = CompletableDeferred<ConflictDecision>()
        current.value = PendingConflict(request, deferred)
        try {
            deferred.await()
        } finally {
            current.value = null
        }
    }
}
