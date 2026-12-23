package org.openfilemanager.core

import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression coverage for the EXIF orientation parser bounds (Phase 4
 * hardening): malformed IFD offsets, out-of-range counts, truncated payloads
 * and seeded mutations must always degrade to orientation 1 - never crash,
 * never read out of bounds, never loop unbounded.
 */
class ExifOrientationTest {

    /** TIFF header + one IFD entry carrying the orientation tag. */
    private fun exifPayload(
        orientation: Int,
        bigEndian: Boolean,
        ifdOffset: Int? = 8,
        entryCount: Int? = 1,
        declaredCount: Int? = null,
        firstEntryTag: Int = 0x0112,
        truncateTo: Int? = null
    ): ByteArray {
        val tiff = java.io.ByteArrayOutputStream()
        fun u16(v: Int) {
            if (bigEndian) { tiff.write((v ushr 8) and 0xFF); tiff.write(v and 0xFF) }
            else { tiff.write(v and 0xFF); tiff.write((v ushr 8) and 0xFF) }
        }
        fun u32(v: Int) {
            if (bigEndian) { u16((v ushr 16) and 0xFFFF); u16(v and 0xFFFF) }
            else { u16(v and 0xFFFF); u16((v ushr 16) and 0xFFFF) }
        }
        // Byte order mark + magic 0x002A + IFD offset placeholder.
        if (bigEndian) tiff.write("MM".toByteArray()) else tiff.write("II".toByteArray())
        u16(0x002A)
        u32(ifdOffset ?: 8)
        // IFD (assumed to sit at offset 8 for the well-formed cases). The
        // first entry can carry a dummy tag so bounds checks are exercised
        // before the orientation entry is reached.
        u16(declaredCount ?: entryCount ?: 1)
        repeat(entryCount ?: 1) { index ->
            u16(if (index == 0) firstEntryTag else 0x0112) // tag
            u16(3)      // SHORT
            u32(1)      // count
            u16(orientation)
            u16(0)      // value padding
        }
        u32(0) // next IFD
        val tiffBytes = tiff.toByteArray()
        val out = java.io.ByteArrayOutputStream()
        out.write("Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1))
        out.write(tiffBytes)
        val payload = out.toByteArray()
        return if (truncateTo != null) payload.copyOf(truncateTo.coerceAtMost(payload.size)) else payload
    }

    private fun jpegWith(payload: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(0xFF); out.write(0xD8)               // SOI
        out.write(0xFF); out.write(0xE1)               // APP1
        val len = payload.size + 2
        out.write((len ushr 8) and 0xFF); out.write(len and 0xFF)
        out.write(payload)
        return out.toByteArray()
    }

    private fun read(bytes: ByteArray): Int =
        ExifOrientation.read(ByteArrayInputStream(bytes))

    @Test
    fun `non-jpeg input returns default orientation`() {
        assertEquals(1, read("not a jpeg at all".toByteArray()))
        assertEquals(1, read(ByteArray(0)))
    }

    @Test
    fun `jpeg without exif app1 returns default orientation`() {
        val jpeg = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),             // SOI
            0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10, // APP0, len 16
            0x4A, 0x46, 0x49, 0x46, 0x00,             // "JFIF\0"
            1, 1, 1, 0, 0, 1, 0, 1, 0, 0
        )
        assertEquals(1, read(jpeg))
    }

    @Test
    fun `valid orientation is parsed in both byte orders`() {
        assertEquals(6, read(jpegWith(exifPayload(6, bigEndian = true))))
        assertEquals(8, read(jpegWith(exifPayload(8, bigEndian = false))))
        assertEquals(1, read(jpegWith(exifPayload(1, bigEndian = true))))
    }

    @Test
    fun `negative ifd offset degrades to default instead of crashing`() {
        // 0xFFFFFFF0 read as a signed int is negative; before the fix this
        // indexed the payload at a negative offset (ArrayIndexOutOfBounds).
        val payload = exifPayload(6, bigEndian = true, ifdOffset = -0x10)
        assertEquals(1, read(jpegWith(payload)))
    }

    @Test
    fun `ifd offset past the payload degrades to default`() {
        assertEquals(1, read(jpegWith(exifPayload(6, bigEndian = true, ifdOffset = 0x7FFF00))))
        assertEquals(1, read(jpegWith(exifPayload(6, bigEndian = false, ifdOffset = 100_000))))
    }

    @Test
    fun `entry count larger than the payload degrades to default`() {
        // Declared count 50; the real second entry (the orientation tag) is
        // cut off mid-entry by the truncation, so the bounds check must break
        // the loop before the orientation value is ever read.
        assertEquals(
            1,
            read(jpegWith(exifPayload(6, bigEndian = true, entryCount = 2, declaredCount = 50, firstEntryTag = 0x0100, truncateTo = 30)))
        )
    }

    @Test
    fun `orientation value outside the valid 1-8 range is ignored`() {
        assertEquals(1, read(jpegWith(exifPayload(9, bigEndian = true))))
        assertEquals(1, read(jpegWith(exifPayload(0, bigEndian = false))))
    }

    @Test
    fun `truncated exif payload degrades to default`() {
        // Cuts that remove or damage the orientation value: payload offsets
        // 6..25 cover the TIFF header, the count and the single entry.
        for (cut in listOf(6, 7, 10, 14, 20, 25)) {
            assertEquals(1, read(jpegWith(exifPayload(6, bigEndian = true, truncateTo = cut))), "cut at $cut")
        }
        // A short APP1 length (payload not fully delivered) also degrades.
        val full = exifPayload(6, bigEndian = true)
        val jpeg = jpegWith(full)
        val short = jpeg.copyOf(jpeg.size - 4)
        assertEquals(1, read(short))
    }

    @Test
    fun `seeded mutations of a valid exif jpeg never throw or escape the valid range`() {
        val base = jpegWith(exifPayload(6, bigEndian = true))
        val rnd = java.util.Random(42L)
        repeat(500) {
            val mutated = base.copyOf()
            repeat(4) {
                mutated[rnd.nextInt(mutated.size)] = rnd.nextInt(256).toByte()
            }
            val orientation = read(mutated) // must not throw
            assertTrue(orientation in 1..8, "orientation must stay in 1..8, got $orientation")
        }
    }
}
