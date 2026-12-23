package org.openfilemanager.core.pdf

import java.util.concurrent.atomic.AtomicLong

internal class PdfResourceBudget(
    val maxStreamBytes: Int = DEFAULT_MAX_STREAM_BYTES,
    val maxTotalStreamBytes: Long = DEFAULT_MAX_TOTAL_STREAM_BYTES,
    val maxFilterChain: Int = DEFAULT_MAX_FILTER_CHAIN,
    val maxXrefEntries: Int = DEFAULT_MAX_XREF_ENTRIES,
    val maxObjectsPerStream: Int = DEFAULT_MAX_OBJECTS_PER_STREAM,
    val maxCachedObjects: Int = DEFAULT_MAX_CACHED_OBJECTS,
    val maxPageContentBytes: Int = DEFAULT_MAX_PAGE_CONTENT_BYTES
) {
    private val totalStreamBytes = AtomicLong(0L)

    fun chargeDecoded(stream: PdfStream, decodedBytes: Int) {
        val now = totalStreamBytes.addAndGet(maxOf(decodedBytes, stream.length).toLong())
        if (now > maxTotalStreamBytes) {
            throw PdfBudgetException("document decoded-stream budget exceeded ($now > $maxTotalStreamBytes bytes)")
        }
    }

    companion object {
        const val DEFAULT_MAX_STREAM_BYTES = 64 shl 20

        const val DEFAULT_MAX_TOTAL_STREAM_BYTES = 256L shl 20

        const val DEFAULT_MAX_FILTER_CHAIN = 8

        const val DEFAULT_MAX_XREF_ENTRIES = 500_000

        const val DEFAULT_MAX_OBJECTS_PER_STREAM = 16_384

        const val DEFAULT_MAX_CACHED_OBJECTS = 100_000

        const val DEFAULT_MAX_PAGE_CONTENT_BYTES = 32 shl 20

    }
}

class PdfBudgetException(message: String) : PdfFormatException(message)
