package org.openfilemanager.reader

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.core.BoundedLruCache

sealed interface PdfOpenResult {
    class Ok(val engine: PdfEngine) : PdfOpenResult
    data object Password : PdfOpenResult
    data object Corrupt : PdfOpenResult
    data object Empty : PdfOpenResult
    data object Unreadable : PdfOpenResult
}

class PdfEngine private constructor(
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer
) {
    val pageCount: Int = renderer.pageCount

    init {
        // Registered weakly so App.onTrimMemory can trim readers that are
        // on screen; see companion.live (M16).
        live.add(java.lang.ref.WeakReference(this))
    }

    private val lock = Mutex()
    private var closed = false
    private val closeScope = CoroutineScope(SupervisorJob() + AppDispatchers.io)

    @Volatile
    var aspects: FloatArray = FloatArray(pageCount)
        private set

    private data class Key(val page: Int, val width: Int)

    private val cache = BoundedLruCache<Key, Bitmap>(
        cacheBudget(),
        weigher = { _, bmp -> bmp.allocationByteCount.toLong() }
    )

    suspend fun scanSizes(onProgress: suspend (FloatArray) -> Unit) = withContext(AppDispatchers.io) {
        val out = FloatArray(pageCount)
        var lastReport = 0L
        for (i in 0 until pageCount) {
            ensureActive()
            val ratio = lock.withLock {
                if (closed) return@withContext
                runCatching { renderer.openPage(i).use { it.width.toFloat() / it.height.toFloat() } }.getOrDefault(DEFAULT_ASPECT)
            }
            out[i] = if (ratio.isFinite() && ratio > 0.05f && ratio < 20f) ratio else DEFAULT_ASPECT
            val now = System.nanoTime()
            if (i == 0 || i == pageCount - 1 || now - lastReport > 250_000_000L) {
                lastReport = now
                val snapshot = out.copyOf()
                for (j in i + 1 until snapshot.size) snapshot[j] = out[0]
                aspects = snapshot
                onProgress(snapshot)
            }
        }
    }

    fun cached(page: Int, width: Int): Bitmap? = cache.get(Key(page, width))?.takeUnless { it.isRecycled }

    suspend fun render(page: Int, widthPx: Int): Bitmap? {
        cached(page, widthPx)?.let { return it }
        return withContext(AppDispatchers.io) {
            lock.withLock {
                if (closed) return@withLock null
                cached(page, widthPx)?.let { return@withLock it }
                try {
                    renderer.openPage(page).use { p ->
                        var w = widthPx.coerceAtLeast(1)
                        var h = (w.toLong() * p.height / p.width).toInt().coerceAtLeast(1)
                        if (w.toLong() * h > MAX_PIXELS) {
                            val k = Math.sqrt(MAX_PIXELS.toDouble() / (w.toLong() * h))
                            w = (w * k).toInt().coerceAtLeast(1); h = (h * k).toInt().coerceAtLeast(1)
                        }
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        cache.put(Key(page, widthPx), bmp)
                        bmp
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                } catch (e: OutOfMemoryError) {
                    cache.trim(0L)
                    null
                }
            }
        }
    }

    fun trimMemory() { cache.trim(0L) }

    fun close() {
        closeScope.launch {
            lock.withLock {
                if (!closed) {
                    closed = true
                    cache.trim(0L)
                    runCatching { renderer.close() }
                    runCatching { pfd.close() }
                }
            }
        }.invokeOnCompletion { closeScope.cancel() }
    }

    companion object {
        internal const val DEFAULT_ASPECT = 0.707f
        private const val MAX_PIXELS = 10_000_000L

        // Weak live engines: onTrimMemory trims the bitmap cache of readers
        // still on screen; closed or dropped engines drop out by themselves
        // and never block GC of the reader (M16).
        private val live = java.util.concurrent.CopyOnWriteArrayList<java.lang.ref.WeakReference<PdfEngine>>()

        /** Trims the page cache of every live reader engine. */
        fun trimAllMemory() {
            val it = live.iterator()
            while (it.hasNext()) {
                val engine = it.next().get()
                if (engine == null) it.remove() else runCatching { engine.trimMemory() }
            }
        }

        private fun cacheBudget(): Long {
            val max = Runtime.getRuntime().maxMemory()
            return (max / 6).coerceIn(24L * 1024 * 1024, 96L * 1024 * 1024)
        }

        suspend fun open(file: File): PdfOpenResult = withContext(AppDispatchers.io) {
            if (!file.exists()) return@withContext PdfOpenResult.Unreadable
            var pfd: ParcelFileDescriptor? = null
            try {
                pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val r = PdfRenderer(pfd)
                if (r.pageCount <= 0) {
                    r.close(); pfd.close()
                    PdfOpenResult.Empty
                } else PdfOpenResult.Ok(PdfEngine(pfd, r))
            } catch (e: SecurityException) {
                runCatching { pfd?.close() }
                PdfOpenResult.Password
            } catch (e: java.io.FileNotFoundException) {
                runCatching { pfd?.close() }
                PdfOpenResult.Unreadable
            } catch (e: IOException) {
                runCatching { pfd?.close() }
                PdfOpenResult.Corrupt
            } catch (e: Exception) {
                runCatching { pfd?.close() }
                PdfOpenResult.Corrupt
            }
        }
    }
}
