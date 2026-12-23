package org.openfilemanager.core

import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

object DocFingerprint {
    private const val CHUNK = 64 * 1024

    /** Number of extra middle chunks sampled for files over 2xCHUNK. */
    private const val MIDDLE_CHUNKS = 3

    /** Middle chunk positions split the head..tail span into this many parts. */
    private const val MIDDLE_SPAN_PARTS = 4L

    fun of(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        RandomAccessFile(file, "r").use { raf ->
            val size = raf.length()
            md.update(size.toString().toByteArray())
            val buf = ByteArray(CHUNK)
            fun feed(offset: Long, len: Int) {
                raf.seek(offset)
                var read = 0
                while (read < len) {
                    val n = raf.read(buf, 0, minOf(buf.size, len - read))
                    if (n < 0) break
                    md.update(buf, 0, n)
                    read += n
                }
            }
            if (size <= 2L * CHUNK) {
                feed(0, size.toInt())
            } else {
                feed(0, CHUNK)
                feed(size - CHUNK, CHUNK)
                // Evenly spaced middle chunks keep files that share their head
                // and tail (for example same-template exports) distinct.
                val inner = size - 2L * CHUNK
                for (i in 1..MIDDLE_CHUNKS) {
                    feed(CHUNK + i * inner / MIDDLE_SPAN_PARTS, CHUNK)
                }
            }
        }
        val hex = md.digest().joinToString("") { "%02x".format(it) }
        return hex.substring(0, 32)
    }
}
