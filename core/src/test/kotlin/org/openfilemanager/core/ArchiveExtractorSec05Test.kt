package org.openfilemanager.core

import java.nio.file.Files
import java.nio.file.Path
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ArchiveExtractorSec05Test {

    private fun buildZip(root: Path, name: String, entries: List<Pair<String, ByteArray>>): Path {
        val f = root.resolve(name)
        java.util.zip.ZipOutputStream(Files.newOutputStream(f)).use { zip ->
            for ((entryName, payload) in entries) {
                zip.putNextEntry(java.util.zip.ZipEntry(entryName))
                zip.write(payload)
                zip.closeEntry()
            }
        }
        return f
    }

    private fun crc32(bytes: ByteArray): Long = java.util.zip.CRC32().apply { update(bytes) }.value

    private fun patchCentralCompressedSize(zip: Path, value: Long = 0L) {
        val bytes = Files.readAllBytes(zip)
        fun le16(pos: Int) = (bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8)
        fun le32(pos: Int): Long =
            (le16(pos).toLong()) or (le16(pos + 2).toLong() shl 16)
        var eocd = -1
        for (i in bytes.size - 22 downTo 0) {
            if (bytes[i] == 0x50.toByte() && bytes[i + 1] == 0x4B.toByte() &&
                bytes[i + 2] == 0x05.toByte() && bytes[i + 3] == 0x06.toByte()
            ) {
                eocd = i
                break
            }
        }
        check(eocd >= 0) { "no EOCD found" }
        var pos = le32(eocd + 16).toInt()
        val cdEnd = pos + le32(eocd + 12).toInt()
        while (pos + 46 <= cdEnd) {
            check(bytes[pos] == 0x50.toByte() && bytes[pos + 1] == 0x4B.toByte() &&
                bytes[pos + 2] == 0x01.toByte() && bytes[pos + 3] == 0x02.toByte()) {
                "bad central signature at $pos"
            }
            for (shift in 0..3) {
                bytes[pos + 20 + shift] = ((value ushr (8 * shift)) and 0xFF).toByte()
            }
            val entrySize = 46 + le16(pos + 28) + le16(pos + 30) + le16(pos + 32)
            pos += entrySize
        }
        Files.write(zip, bytes)
    }

    @Test
    fun `ratio arithmetic saturates instead of overflowing`() {
        assertEquals(11L, RatioGuard.allowedBytes(compressed = 2L, maxRatio = 3L, slack = 5L))
        assertEquals(
            Long.MAX_VALUE,
            RatioGuard.allowedBytes(Long.MAX_VALUE, 200L, 1L shl 20),
            "ratio * compressed must saturate, not wrap negative"
        )
        assertEquals(
            Long.MAX_VALUE,
            RatioGuard.allowedBytes(Long.MAX_VALUE / 200 + 1, 200L, 1L shl 20)
        )
        assertFalse(
            RatioGuard.exceeds(written = Long.MAX_VALUE, compressed = Long.MAX_VALUE, maxRatio = 200L, slack = 1L shl 20),
            "MAX written against MAX compressed is within 200x"
        )
        assertTrue(
            RatioGuard.exceeds(written = Long.MAX_VALUE, compressed = 1L, maxRatio = 200L, slack = 1L shl 20),
            "MAX written against 1 compressed byte exceeds any ratio"
        )
        assertFalse(RatioGuard.exceeds(written = 0L, compressed = 0L, maxRatio = 200L, slack = 0L))
        assertTrue(RatioGuard.exceeds(written = 101L, compressed = 0L, maxRatio = 200L, slack = 100L))
        assertTrue(RatioGuard.exceeds(written = 5L shl 20, compressed = 1024L, maxRatio = 200L, slack = 1L shl 20))
        assertEquals(Long.MAX_VALUE, RatioGuard.saturatedAdd(Long.MAX_VALUE, 5L))
        assertEquals(Long.MAX_VALUE, RatioGuard.saturatedMul(Long.MAX_VALUE, 200L))
    }

    @Test
    fun `valid zip with normal ratio extracts`() {
        val root = Files.createTempDirectory("ofm-sec05-ok")
        val payload = Random(7).nextBytes(300_000)
        val zip = buildZip(root, "ok.zip", listOf(
            "notes.txt" to "hello".toByteArray(),
            "data.bin" to payload
        ))
        val dest = Files.createTempDirectory("ofm-sec05-ok-dest")
        ArchiveExtractor().extract(zip, dest)
        assertEquals("hello", Files.readString(dest.resolve("ok/notes.txt")))
        val written = Files.readAllBytes(dest.resolve("ok/data.bin"))
        assertEquals(payload.size.toLong(), written.size.toLong())
        assertEquals(crc32(payload), crc32(written))
    }

    @Test
    fun `excessive compression ratio is rejected with ArchiveLimitException`() {
        val root = Files.createTempDirectory("ofm-sec05-bomb")
        val zip = buildZip(root, "bomb.zip", listOf("zeros.bin" to ByteArray(5 * 1024 * 1024)))
        val dest = Files.createTempDirectory("ofm-sec05-bomb-dest")
        val ex = assertFailsWith<ArchiveLimitException>(
            "ratio violation must surface as ArchiveLimitException, not a generic IOException"
        ) {
            ArchiveExtractor().extract(zip, dest)
        }
        assertTrue(ex.message!!.contains("ratio"), "specific reason expected: ${ex.message}")
        assertFalse(
            Files.exists(dest.resolve("bomb/zeros.bin")),
            "rejected archive must not be materialized at the final path"
        )
    }

    @Test
    fun `large valid entry with unknown compressed size is not falsely rejected`() {
        val root = Files.createTempDirectory("ofm-sec05-unk-ok")
        val payload = Random(42).nextBytes(20 * 1024 * 1024)
        val zip = buildZip(root, "unknown.zip", listOf("big.bin" to payload))
        patchCentralCompressedSize(zip, 0L)
        val dest = Files.createTempDirectory("ofm-sec05-unk-ok-dest")
        ArchiveExtractor().extract(zip, dest)
        val target = dest.resolve("unknown/big.bin")
        assertTrue(Files.exists(target), "valid large entry must extract")
        assertEquals(payload.size.toLong(), Files.size(target))
        assertEquals(crc32(payload), crc32(Files.readAllBytes(target)))
    }

    @Test
    fun `excessive ratio with unknown compressed size is still rejected specifically`() {
        val root = Files.createTempDirectory("ofm-sec05-unk-bomb")
        val zip = buildZip(root, "unkbomb.zip", listOf("zeros.bin" to ByteArray(40 * 1024 * 1024)))
        patchCentralCompressedSize(zip, 0L)
        val dest = Files.createTempDirectory("ofm-sec05-unk-bomb-dest")
        val ex = assertFailsWith<ArchiveLimitException>(
            "unknown-metadata bomb must still be stopped by the ratio/total guard"
        ) {
            ArchiveExtractor().extract(zip, dest)
        }
        assertTrue(
            ex.message!!.contains("ratio"),
            "expected a ratio-limit reason, got: ${ex.message}"
        )
        assertFalse(Files.exists(dest.resolve("unkbomb/zeros.bin")))
    }

    @Test
    fun `multiple entries whose combined size exceeds the limit are rejected`() {
        val root = Files.createTempDirectory("ofm-sec05-total")
        val chunk = ByteArray(64 * 1024) { (it % 251).toByte() }
        val zip = buildZip(root, "total.zip", listOf(
            "a.bin" to chunk, "b.bin" to chunk, "c.bin" to chunk
        ))
        val dest = Files.createTempDirectory("ofm-sec05-total-dest")
        val extractor = ArchiveExtractor(ExtractLimits(maxTotalBytes = 100L * 1024))
        assertFailsWith<ArchiveLimitException> {
            extractor.extract(zip, dest)
        }
        assertFalse(Files.exists(dest.resolve("total/c.bin")))
    }

    @Test
    fun `corrupted zip is an IOException, not a ratio rejection`() {
        val root = Files.createTempDirectory("ofm-sec05-corrupt")
        val zip = root.resolve("broken.zip")
        val garbage = ByteArray(256) { 0x5A }
        garbage[0] = 0x50; garbage[1] = 0x4B; garbage[2] = 0x03; garbage[3] = 0x04
        Files.write(zip, garbage)
        val dest = Files.createTempDirectory("ofm-sec05-corrupt-dest")
        val ex = assertFailsWith<java.io.IOException> {
            ArchiveExtractor().extract(zip, dest)
        }
        assertFalse(ex is ArchiveLimitException, "corruption must not be misreported as a limit violation: $ex")
    }
}
