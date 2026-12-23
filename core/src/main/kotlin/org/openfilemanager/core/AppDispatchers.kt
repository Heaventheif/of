package org.openfilemanager.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * The only place production code touches `Dispatchers.*` directly.
 * `main`/`mainImmediate` are getters so that merely
 * loading this object on a plain JVM (tests) does not require a Main
 * dispatcher provider.
 */
object AppDispatchers {
    val io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(4)

    /**
     * Dedicated, bounded lane for reads of untrusted content (streams handed
     * over by other apps through ContentProviders). A misbehaving sender can
     * block its reader thread indefinitely, so these reads must never occupy
     * the general-purpose [io] lane used by the rest of the app.
     */
    val untrustedIo: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(2)

    val compute: CoroutineDispatcher = Dispatchers.Default

    val default: CoroutineDispatcher
        get() = Dispatchers.Default

    val main: CoroutineDispatcher
        get() = Dispatchers.Main

    val mainImmediate: CoroutineDispatcher
        get() = Dispatchers.Main.immediate
}
