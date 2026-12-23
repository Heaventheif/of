package org.openfilemanager.core

import java.io.EOFException
import java.io.InputStream

internal fun InputStream.readUpTo(buf: ByteArray, off: Int, len: Int): Int {
    var total = 0
    while (total < len) {
        val n = read(buf, off + total, len - total)
        if (n < 0) break
        total += n
    }
    return total
}

internal fun InputStream.readUpTo(len: Int): ByteArray {
    val buf = ByteArray(len)
    val n = readUpTo(buf, 0, len)
    return if (n == len) buf else buf.copyOf(n)
}

internal fun InputStream.skipFully(n: Long) {
    var left = n
    while (left > 0) {
        val skipped = skip(left)
        if (skipped > 0) { left -= skipped; continue }
        if (read() < 0) throw EOFException("truncated")
        left--
    }
}
