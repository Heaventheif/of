package org.openfilemanager.app.platform

import java.io.File

/**
 * Tiny cache for the (IPC-heavy) storage roots listing. [invalidate] is
 * called on storage volume state changes (mount/unmount/eject).
 *
 * P1 fix: an invalidate() that arrived while a load was in flight used to be
 * overwritten when that (older) load finished and wrote its result back.
 *
 * All state is guarded by one monitor. The expensive [load] runs OUTSIDE the
 * monitor. The load path claims a generation, loads, then re-acquires the
 * monitor and publishes only if the generation is still current — so an
 * invalidate() that lands mid-load bumps the generation and the stale
 * result is dropped instead of written back.
 *
 * Concurrent misses dedupe onto one load: a second caller arriving while a
 * load is in flight waits on the monitor (releasing it), then either reuses
 * the published result or — if that load was invalidated — loads itself.
 */
class StorageRootsCache(private val load: () -> List<File>) {

    private val monitor = Object()
    private var cached: List<File>? = null
    private var generation = 0L
    private var inFlight = false

    fun get(): List<File> {
        while (true) {
            // Generation claimed by this caller when it becomes the loader;
            // meaningless (0) in the waiter branch.
            var myGeneration = 0L
            val waiter = synchronized(monitor) {
                val hit = cached
                if (hit != null) return hit
                if (inFlight) {
                    // Wait for the in-flight load; the monitor is released
                    // while waiting, so invalidate() can proceed meanwhile.
                    try {
                        while (inFlight) monitor.wait()
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return emptyList()
                    }
                    true // loop: re-check the (possibly fresh) cache
                } else {
                    myGeneration = ++generation
                    inFlight = true
                    false
                }
            }
            if (waiter) continue
            // The slow load runs OUTSIDE the monitor.
            val loaded: List<File>
            try {
                loaded = load()
            } catch (t: Throwable) {
                // A throwing loader must never leave inFlight stuck true
                // (every later get() would wait forever) and must release
                // all waiters. The exception propagates to this caller; the
                // cache stays empty for the next attempt.
                synchronized(monitor) {
                    inFlight = false
                    generation++
                    monitor.notifyAll()
                }
                throw t
            }
            synchronized(monitor) {
                inFlight = false
                monitor.notifyAll()
                if (generation == myGeneration) {
                    // Defensive copy, unmodifiable: the loader's list must not
                    // stay mutable through the reference handed to callers.
                    val published = java.util.Collections.unmodifiableList(ArrayList(loaded))
                    cached = published
                    return published
                }
                // An invalidate() landed while this (older) load ran: its
                // result is stale. Fall through and load afresh.
            }
        }
    }

    fun invalidate() {
        synchronized(monitor) {
            cached = null
            // Any in-flight load sees a mismatched generation and drops its
            // result; a load that already published is simply cleared.
            ++generation
            // If a load is in flight, wake the waiters now: they will loop,
            // see no cached value and no inFlight only once the loader
            // finishes, then load fresh themselves if still needed.
            if (inFlight) monitor.notifyAll()
        }
    }
}
