package org.openfilemanager.app.platform

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * P0-C: directory scans must stop when the owning coroutine is cancelled.
 * Exercises listStreaming() — the exact code StorageRepository.list() runs
 * on AppDispatchers.io — against real temp directories on the JVM.
 */
class DirectoryScanCancellationTest {

    /** Fixture: `count` files, enough for several 256-entry checkpoints. */
    private fun bigDir(count: Int = 5_000): java.nio.file.Path {
        val d = Files.createTempDirectory("scan-cancel")
        repeat(count) { Files.write(d.resolve("f%05d".format(it)), ByteArray(2)) }
        return d
    }

    @Test
    fun `cancellation during a large scan propagates and is not an IoError`() = runTest {
        val dir = bigDir()
        val job = async { listStreaming(dir, 4_000, null, true, kotlin.coroutines.coroutineContext) }
        // Let the scan pass several 256-entry checkpoints, then cancel.
        Thread.sleep(150)
        job.cancel()
        assertFailsWith<CancellationException> { job.await() }
    }

    @Test
    fun `cancelled scan yields no successful partial result`() = runTest {
        val dir = bigDir()
        val job = async { listStreaming(dir, 4_000, null, true, kotlin.coroutines.coroutineContext) }
        Thread.sleep(150)
        job.cancel()
        val thrown = runCatching { job.await() }.exceptionOrNull()
        assertTrue(thrown is CancellationException, "must throw CancellationException, got $thrown")
    }

    @Test
    fun `completed scan under the cap returns Ok and not truncated`() = runTest {
        val dir = bigDir(count = 100)
        val r = listStreaming(dir, 1_000, null, true, kotlin.coroutines.coroutineContext)
        val ok = r as ListingResult.Ok
        assertEquals(100, ok.entries.size)
        assertTrue(!ok.truncated)
    }

    @Test
    fun `resource cleanup - a second scan after cancellation succeeds`() = runTest {
        // use{} closes the stream the moment cancellation propagates; a
        // follow-up scan of the same directory must not be wedged.
        val dir = bigDir(count = 2_000)
        val first = async { listStreaming(dir, 500, null, true, kotlin.coroutines.coroutineContext) }
        Thread.sleep(80)
        first.cancel()
        runCatching { first.await() }
        val second = listStreaming(dir, 500, null, true, EmptyCoroutineContext)
        assertTrue(second is ListingResult.Ok, "second scan after cancel works (stream was closed)")
    }
}
