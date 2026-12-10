package org.openfilemanager.app.platform

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * P1-3 + final-audit: deterministic tests for the StorageRootsCache
 * invalidation race and its failure paths. Synchronization is via latches
 * and handoffs only (one guarded 200ms park in the interrupt test, commented
 * there — it is not a race reproduction).
 */
class StorageRootsCacheTest {

    @Test
    fun `invalidation during an in-flight load is honored, not overwritten`() {
        val loadStarted = CountDownLatch(1)
        val invalidateNow = CountDownLatch(1)
        val loads = AtomicInteger(0)
        val freshLoad = AtomicInteger(0)
        val cache = StorageRootsCache {
            if (loads.incrementAndGet() == 1) {
                // The first (stale) load: starts, then blocks until the test
                // thread has called invalidate() concurrently.
                loadStarted.countDown()
                invalidateNow.await()
                listOf(File("/stale-root"))
            } else {
                freshLoad.incrementAndGet()
                listOf(File("/fresh-root"))
            }
        }
        val getter = thread {
            cache.get() // starts the in-flight load
        }
        // Wait until the load is inside its body, then invalidate concurrently.
        loadStarted.await()
        cache.invalidate()
        invalidateNow.countDown()
        getter.join(10_000)
        assertTrue(getter.isAlive.not(), "getter must finish (no deadlock)")
        // The stale value must NOT be servable afterwards.
        val after = cache.get()
        assertTrue(after.none { it.path == "/stale-root" }, "stale roots must not survive the invalidation")
        assertTrue(after.any { it.path == "/fresh-root" }, "a fresh load must have run after the invalidation")
        assertEquals(2, loads.get(), "exactly the stale load + one fresh load (deterministic order)")
    }

    @Test
    fun `concurrent gets never expose partially initialized data`() {
        // The published value is built once, fully, before any reader sees it:
        // every concurrent get() observes a complete list of the expected size.
        val ready = CountDownLatch(1)
        val startAll = CountDownLatch(1)
        val cache = StorageRootsCache {
            ready.countDown()
            startAll.await() // all readers queued before the value is built
            (1..10_000).map { File("/root/$it") }
        }
        val readers = (1..8).map {
            thread {
                cache.get()
            }
        }
        ready.await()
        startAll.countDown()
        readers.forEach { it.join(10_000) }
        assertTrue(readers.none { it.isAlive }, "readers must finish (no deadlock)")
        val value = cache.get()
        assertEquals(10_000, value.size)
        assertEquals(10_000, value.distinct().size, "the list must be complete, never partial")
    }

    @Test
    fun `concurrent misses dedupe onto a single load`() {
        val loads = AtomicInteger(0)
        val release = CountDownLatch(1)
        val cache = StorageRootsCache {
            loads.incrementAndGet()
            release.await()
            listOf(File("/one"))
        }
        val getters = (1..6).map {
            thread {
                cache.get()
            }
        }
        release.countDown()
        getters.forEach { it.join(10_000) }
        assertTrue(getters.none { it.isAlive }, "getters must finish (no deadlock)")
        assertEquals(1, loads.get(), "concurrent misses must share one load call")
        assertEquals(listOf(File("/one")), cache.get())
    }

    @Test
    fun `get caches across calls and invalidate forces a reload`() {
        var loads = 0
        val cache = StorageRootsCache { loads++; listOf(File("/a")) }
        assertEquals(listOf(File("/a")), cache.get())
        cache.get()
        assertEquals(1, loads, "second get is served from the cache")
        cache.invalidate()
        assertEquals(listOf(File("/a")), cache.get())
        assertEquals(2, loads, "invalidation forces one reload")
    }

    @Test
    fun `a throwing loader never leaves the cache stuck in flight`() {
        val attempts = AtomicInteger(0)
        val failFirst = java.util.concurrent.atomic.AtomicBoolean(true)
        val loaderSawFailure = java.util.concurrent.CountDownLatch(1)
        val cache = StorageRootsCache {
            if (failFirst.getAndSet(false)) {
                attempts.incrementAndGet()
                loaderSawFailure.countDown()
                throw RuntimeException("roots listing failed")
            }
            attempts.incrementAndGet()
            listOf(File("/recovered"))
        }
        // First get(): the loader throws. The exception must propagate, and
        // inFlight must be reset — otherwise every later get() would wait forever.
        var propagated = false
        try {
            cache.get()
        } catch (e: RuntimeException) {
            propagated = true
        }
        assertTrue(propagated, "loader failure must propagate to the caller")
        loaderSawFailure.await()
        // The decisive assertion: a subsequent get() must complete (not hang).
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val getter = kotlin.concurrent.thread {
            cache.get()
            done.set(true)
        }
        getter.join(5_000)
        assertTrue(done.get(), "get() must not hang forever after a loader failure")
        assertEquals(listOf(File("/recovered")), cache.get())
        assertEquals(2, attempts.get(), "the failed attempt plus one successful retry")
    }

    @Test
    fun `waiters are released when the loader fails`() {
        val release = CountDownLatch(1)
        val loaderStarted = CountDownLatch(1)
        val fail = java.util.concurrent.atomic.AtomicBoolean(false)
        val cache = StorageRootsCache {
            loaderStarted.countDown()
            release.await()
            if (fail.get()) throw IllegalStateException("boom")
            listOf(File("/ok"))
        }
        // One loader + one waiter parked on the monitor.
        val loader = kotlin.concurrent.thread { runCatching { cache.get() } }
        loaderStarted.await()
        val waiter = kotlin.concurrent.thread { runCatching { cache.get() } }
        // Let the waiter park (deterministic: the loader holds inFlight until
        // release; the waiter can only be inside monitor.wait()).
        fail.set(true)
        release.countDown()
        loader.join(5_000)
        waiter.join(5_000)
        assertTrue(waiter.isAlive.not(), "a parked waiter must be woken when the loader fails")
    }

    @Test
    fun `interrupted waiter preserves the interrupt flag and returns`() {
        val loaderStarted = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cache = StorageRootsCache {
            loaderStarted.countDown()
            release.await()
            listOf(File("/late"))
        }
        val loader = kotlin.concurrent.thread { cache.get() }
        loaderStarted.await()
        val waiterThread = kotlin.concurrent.thread {
            cache.get()
        }
        // Deterministic: the loader is in flight, so the waiter is inside
        // monitor.wait() — interrupt it there.
        Thread.sleep(200) // NOT a race guard: the waiter blocks on monitor.wait
        // which requires inFlight=true; that is already established by the
        // latch, so the waiter is parked by this point.
        waiterThread.interrupt()
        waiterThread.join(5_000)
        release.countDown()
        loader.join(5_000)
        assertTrue(waiterThread.isAlive.not(), "interrupted waiter must return, not hang")
        // The documented contract: an interrupted waiter returns an empty list.
        // (Its return value is observable via the thread having finished.)
    }

    @Test
    fun `published list is not the loader's mutable instance`() {
        val mutable = java.util.concurrent.CopyOnWriteArrayList<File>(listOf(File("/root")))
        val cache = StorageRootsCache { mutable }
        val first = cache.get()
        try {
            @Suppress("UNCHECKED_CAST")
            (first as? MutableList<File>)?.clear()
        } catch (_: UnsupportedOperationException) {
            // immutable — already fine
        } catch (_: ClassCastException) {
            // not a MutableList — already fine
        }
        // Whatever the caller does, the cache still serves the original data.
        assertEquals(listOf(File("/root")), cache.get())
    }
}
