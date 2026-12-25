package org.openfilemanager.reader

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.core.pdf.PdfEncryptedException
import org.openfilemanager.core.pdf.PdfOutlineEntry
import org.openfilemanager.core.pdf.PdfTextDocument

data class PdfHit(val page: Int, val offset: Int, val snippet: String)

data class PdfPageSelection(val text: String, val hlStart: Int, val hlEnd: Int)

enum class PdfSearchOutcome { DONE, NO_TEXT, UNREADABLE, LIMIT }

class PdfTextIndex private constructor(private val doc: PdfTextDocument) {

    private val texts = HashMap<Int, String>()
    private var cachedChars = 0L
    private var sawUnmapped = false

    suspend fun outline(): List<PdfOutlineEntry> = withContext(AppDispatchers.io) {
        try {
            doc.outline()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun normalized(page: Int): String {
        synchronized(texts) { texts[page]?.let { return it } }
        val pt = doc.pageText(page)
        if (pt.skippedUnmapped) sawUnmapped = true
        val t = pt.text.replace('\n', ' ')
        synchronized(texts) {
            if (cachedChars + t.length <= MAX_CACHED_CHARS) { texts[page] = t; cachedChars += t.length }
        }
        return t
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    suspend fun search(query: String, onUpdate: suspend (hits: List<PdfHit>, scanned: Int) -> Unit): PdfSearchOutcome =
        withContext(AppDispatchers.io) {
            val q = query.trim().replace(Regex("\\s+"), " ")
            if (q.isEmpty()) return@withContext PdfSearchOutcome.DONE
            val hits = ArrayList<PdfHit>()
            var anyText = false
            var limited = false
            var lastReport = System.nanoTime()
            val total = doc.pageCount
            for (page in 0 until total) {
                currentCoroutineContext().ensureActive()
                val text = try {
                    normalized(page)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ""
                }
                if (text.isNotBlank()) anyText = true
                var from = 0
                while (!limited) {
                    val at = text.indexOf(q, from, ignoreCase = true)
                    if (at < 0) break
                    if (hits.size >= MAX_HITS) { limited = true; break }
                    hits.add(PdfHit(page, at, snippet(text, at, q.length)))
                    from = at + q.length
                }
                val now = System.nanoTime()
                if (limited || now - lastReport > 150_000_000L || page == total - 1) {
                    lastReport = now
                    onUpdate(hits.toList(), page + 1)
                }
                if (limited) break
            }
            when {
                limited -> PdfSearchOutcome.LIMIT
                !anyText && sawUnmapped -> PdfSearchOutcome.UNREADABLE
                !anyText -> PdfSearchOutcome.NO_TEXT
                else -> PdfSearchOutcome.DONE
            }
        }

    suspend fun band(hit: PdfHit): DoubleArray? = withContext(AppDispatchers.io) {
        try {
            doc.pageText(hit.page).lineBand(hit.offset)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    suspend fun pageSelection(page: Int, yFrac: Double?): PdfPageSelection? = withContext(AppDispatchers.io) {
        try {
            val pt = doc.pageText(page)
            val r = if (yFrac != null) pt.lineRange(yFrac) else null
            PdfPageSelection(pt.text, r?.get(0) ?: -1, r?.get(1) ?: -1)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    fun close() { doc.close() }

    private fun snippet(text: String, at: Int, len: Int): String {
        val from = (at - 24).coerceAtLeast(0)
        val to = (at + len + 40).coerceAtMost(text.length)
        return text.substring(from, to).trim()
    }

    companion object {
        private const val MAX_HITS = 1000
        private const val MAX_CACHED_CHARS = 12_000_000L

        suspend fun open(file: File): PdfTextIndex? = withContext(AppDispatchers.io) {
            try {
                PdfTextIndex(PdfTextDocument.open(file))
            } catch (e: CancellationException) {
                // Cancellation must propagate: swallowing it here would turn a
                // cancelled coroutine into a silent "null document".
                throw e
            } catch (e: PdfEncryptedException) {
                null
            } catch (e: Exception) {
                null
            } catch (e: OutOfMemoryError) {
                null
            }
        }
    }
}
