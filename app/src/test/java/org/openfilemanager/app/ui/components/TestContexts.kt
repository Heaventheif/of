package org.openfilemanager.app.ui.components

import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Job

/**
 * Test-only coroutine contexts for driving cancellation inside pure JVM
 * logic (treeSizeOf / countChildren) without a real dispatcher.
 *
 * Deterministic: `ctx[Job]` resolves to a REAL kotlinx Job that is active
 * for the first [activeChecks] liveness queries and cancelled afterwards.
 * No threads, no timing.
 */
internal object TestContexts {

    /** A context whose Job is already cancelled: every ensureActive() throws. */
    fun cancelled(): CoroutineContext = EmptyCoroutineContext + Job().also { it.cancel() }

    /** A context that flips to a cancelled Job after [activeChecks] queries. */
    fun cancelAfterChecks(activeChecks: Int): CoroutineContext {
        val active = Job()
        val dead = Job().also { it.cancel() }
        return object : CoroutineContext {
            private var queries = 0
            private fun jobNow(): Job {
                // Count every Job resolution as one liveness observation.
                ++queries
                return if (queries > activeChecks) dead else active
            }
            override fun <E : CoroutineContext.Element> get(key: CoroutineContext.Key<E>): E? {
                @Suppress("UNCHECKED_CAST")
                return if (key === Job.Key) jobNow() as? E else null
            }
            override fun <R> fold(initial: R, operation: (R, CoroutineContext.Element) -> R): R = initial
            override fun plus(context: CoroutineContext): CoroutineContext =
                EmptyCoroutineContext + context + this
            override fun minusKey(key: CoroutineContext.Key<*>): CoroutineContext = this
        }
    }
}

