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

    val compute: CoroutineDispatcher = Dispatchers.Default

    val default: CoroutineDispatcher
        get() = Dispatchers.Default

    val main: CoroutineDispatcher
        get() = Dispatchers.Main

    val mainImmediate: CoroutineDispatcher
        get() = Dispatchers.Main.immediate
}
