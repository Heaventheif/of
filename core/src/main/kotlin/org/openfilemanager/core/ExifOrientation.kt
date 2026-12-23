package org.openfilemanager.core

import java.nio.file.Files
import java.nio.file.Path

object ExifOrientation {

    fun read(file: Path): Int {
        Files.newInputStream(file).use { input -> return read(input) }
    }

    fun read(input: java.io.InputStream): Int {
        val head = ByteArray(2)
        if (input.readUpTo(head, 0, 2) < 2 || head[0] != 0xFF.toByte() || head[1] != 0xD8.toByte()) return 1
        var scanned = 0L
        while (true) {
            if (scanned > MAX_SCAN_BYTES) return 1
            val m0 = input.read()
            if (m0 != 0xFF) return 1
            var marker = input.read()
            if (marker == -1) return 1
            while (marker == 0xFF) marker = input.read()
            if (marker == -1) return 1
            when {
                marker == 0xD8 || (marker in 0xD0..0xD7) || marker == 0x01 -> continue
                marker == 0xDA -> return 1
            }
            val lenHi = input.read()
            val lenLo = input.read()
            if (lenHi == -1 || lenLo == -1) return 1
            val len = ((lenHi and 0xFF) shl 8) or (lenLo and 0xFF)
            if (len < 2) return 1
            scanned += len
            if (marker != 0xE1) {
                runCatching { input.skipFully((len - 2).toLong()) }
                    .onFailure { return 1 }
                continue
            }
            val payload = input.readUpTo(len - 2)
            if (payload.size < len - 2) return 1
            if (hasExifHeader(payload)) {
                val orientation = orientationFromExif(payload)
                if (orientation > 1) return orientation
            }
        }
    }

    private const val MAX_SCAN_BYTES = 8L * 1024 * 1024

    internal fun hasExifHeader(payload: ByteArray): Boolean {
        if (payload.size < 6) return false
        return payload[0] == 0x45.toByte() && payload[1] == 0x78.toByte() &&
            payload[2] == 0x69.toByte() && payload[3] == 0x66.toByte() &&
            payload[4] == 0x00.toByte() && payload[5] == 0x00.toByte()
    }

    internal fun orientationFromExif(payload: ByteArray): Int {
        val exifHeader = byteArrayOf(0x45, 0x78, 0x69, 0x66, 0x00, 0x00)
        if (payload.size < exifHeader.size + 8) return 1
        for (i in exifHeader.indices) if (payload[i] != exifHeader[i]) return 1
        val tiff = payload.size - exifHeader.size
        val bigEndian = payload[exifHeader.size] == 0x4D.toByte() && payload[exifHeader.size + 1] == 0x4D.toByte()
        fun u16(off: Int): Int {
            val p = exifHeader.size + off
            if (p < 0 || p + 1 >= payload.size) return 0
            return if (bigEndian) ((payload[p].toInt() and 0xFF) shl 8) or (payload[p + 1].toInt() and 0xFF)
            else ((payload[p + 1].toInt() and 0xFF) shl 8) or (payload[p].toInt() and 0xFF)
        }

        fun u32(off: Int): Int {
            val p = exifHeader.size + off
            if (p < 0 || p + 3 >= payload.size) return 0
            return if (bigEndian)
                ((payload[p].toInt() and 0xFF) shl 24) or ((payload[p + 1].toInt() and 0xFF) shl 16) or
                    ((payload[p + 2].toInt() and 0xFF) shl 8) or (payload[p + 3].toInt() and 0xFF)
            else
                ((payload[p + 3].toInt() and 0xFF) shl 24) or ((payload[p + 2].toInt() and 0xFF) shl 16) or
                    ((payload[p + 1].toInt() and 0xFF) shl 8) or (payload[p].toInt() and 0xFF)
        }

        val ifdOffset = u32(4)
        // A malformed IFD offset (negative when the high bit is set, or
        // pointing past the payload) must degrade to "no orientation", never
        // index the payload out of bounds.
        if (ifdOffset < 0 || ifdOffset >= tiff) return 1
        val count = u16(ifdOffset)
        for (i in 0 until count) {
            val entry = ifdOffset + 2 + i * 12
            if (entry < 0 || entry + 12 > tiff) break
            if (u16(entry) == 0x0112) {
                val value = u16(entry + 8)
                return if (value in 1..8) value else 1
            }
        }
        return 1
    }

    fun rotationDegrees(orientation: Int): Int = when (orientation) {
        3, 4 -> 180
        5, 6 -> 90
        7, 8 -> 270
        else -> 0
    }
}
