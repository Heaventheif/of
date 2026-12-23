package org.openfilemanager.reader

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class PositionPersistCoordinator(
    dispatcher: CoroutineDispatcher,
    private val save: suspend (ReadingPosition) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var persistJob: Job? = null
    private var closed = false

    fun persist(position: ReadingPosition) {
        if (closed) return
        persistJob?.cancel()
        persistJob = scope.launch { save(position) }
    }

    fun close(position: ReadingPosition?) {
        if (closed) return
        closed = true
        val finalJob: Job? = if (position != null) {
            persistJob?.cancel()
            scope.launch { save(position) }
        } else {
            persistJob
        }
        persistJob = null
        if (finalJob == null) {
            scope.coroutineContext[Job]?.cancel()
        } else {
            finalJob.invokeOnCompletion { scope.coroutineContext[Job]?.cancel() }
        }
    }
}
