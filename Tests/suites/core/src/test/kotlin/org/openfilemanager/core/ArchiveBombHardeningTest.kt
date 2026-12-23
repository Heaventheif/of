package org.openfilemanager.core

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.openfilemanager.core.pptx.PptxReader

/**
 * Regression tests for archive-bomb hardening (task A2):
 * forged compressedSize, PPTX central-directory bomb, placeDirectly
 * root/conflict handling, ZipModel.duplicate limits, typed limit reasons.
 */
class ArchiveBombHardeningTest {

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

    /** Rewrites the central-directory compressedSize of ONE named entry. */
    private fun forgeCentralCompressedSize(zip: Path, entryName: String, value: Long) {
        val bytes = Files.readAllBytes(zip)
        fun le16(pos: Int) = (bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8)
        fun le32(pos: Int): Long = le16(pos).toLong() or (le16(pos + 2).toLong() shl 16)
        var eocd = -1
        fun isEocd(i: Int) = bytes[i] == 0x50.toByte() && bytes[i + 1] == 0x4B.toByte() &&
            bytes[i + 2] == 0x05.toByte() && bytes[i + 3] == 0x06.toByte()
        for (i in bytes.size - 22 downTo 0) {
            if (isEocd(i)) { eocd = i; break }
        }
        check(eocd >= 0) { "no EOCD found" }
        var pos = le32(eocd + 16).toInt()
        val cdEnd = pos + le32(eocd + 12).toInt()
        val target = entryName.toByteArray(Charsets.UTF_8)
        while (pos + 46 <= cdEnd) {
            check(bytes[pos] == 0x50.toByte() && bytes[pos + 1] == 0x4B.toByte() &&
                bytes[pos + 2] == 0x01.toByte() && bytes[pos + 3] == 0x02.toByte()) {
                "bad central signature at $pos"
            }
            val nameLen = le16(pos + 28)
            val nameMatches = nameLen == target.size &&
                (0 until target.size).all { bytes[pos + 46 + it] == target[it] }
            if (nameMatches) {
                for (shift in 0..3) {
                    bytes[pos + 20 + shift] = ((value ushr (8 * shift)) and 0xFF).toByte()
                }
                Files.write(zip, bytes)
                return
            }
            pos += 46 + nameLen + le16(pos + 30) + le16(pos + 32)
        }
        error("entry $entryName not found in central directory")
    }

    @Test
    fun `forged inflated compressedSize cannot disable the per-entry ratio guard`() {
        // Direct unit test of the guard basis decision: the basis must be the
        // MINIMUM of the declared and the actually-consumed compressed bytes,
        // so an inflated declared size can never loosen the guard.
        assertEquals(2048L, guardBasis(knownCompressedSize = 1024L * 1024, actualCompressed = 2048L))
        assertEquals(2048L, guardBasis(knownCompressedSize = 2048L, actualCompressed = 1024L * 1024))
        assertEquals(4096L, guardBasis(knownCompressedSize = 4096L, actualCompressed = null))
        assertEquals(8192L, guardBasis(knownCompressedSize = null, actualCompressed = 8192L))
        // A negative actual count (failed counter) must clamp to zero, not go negative.
        assertEquals(0L, guardBasis(knownCompressedSize = 100L, actualCompressed = -5L))
        // Neither known: raw bytes plus the read-ahead allowance.
        assertEquals(1000L + ArchiveExtractor.READ_AHEAD_ALLOWANCE_BYTES, guardBasis(null, null, fallbackRaw = 1000L))
    }

    @Test
    fun `a central directory with a forged inflated compressedSize is rejected fail-safe`() {
        val root = Files.createTempDirectory("ofm-a2-forged")
        // ~2 MiB of incompressible padding keeps the archive (and thus the
        // CUMULATIVE guard) large, so only the per-entry guard can catch the bomb.
        val pad = ByteArray(2 * 1024 * 1024) { ((it * 31 + 7) % 251).toByte() }
        val bomb = ByteArray(20 * 1024 * 1024) // zeros, ~20 KiB deflated
        val zip = buildZip(root, "forged.zip", listOf("pad.bin" to pad, "bomb.bin" to bomb))
        // Forge an absurdly inflated compressedSize. Commons Compress detects
        // that the entry data would overlap the central directory and refuses
        // to open the archive — an honest fail-safe rejection (the point of
        // this test: forged metadata must never lead to unbounded extraction).
        forgeCentralCompressedSize(zip, "bomb.bin", 0xFFFFFFF0L)

        val dest = Files.createTempDirectory("ofm-a2-forged-dest")
        val outcome = runCatching { ArchiveExtractor().extract(zip, dest) }
        assertTrue(outcome.isFailure, "forged central-directory metadata must be rejected")
        val maxWritten = Files.walk(dest).use { s ->
            s.filter { java.nio.file.Files.isRegularFile(it) }
                .mapToLong { java.nio.file.Files.size(it) }
                .max().orElse(0L)
        }
        assertTrue(maxWritten <= pad.size, "no oversized bomb content may be extracted (got $maxWritten bytes)")
    }

    @Test
    fun `pptx reader rejects a central-directory entry-count bomb with a typed exception`() {
        val root = Files.createTempDirectory("ofm-a2-pptx")
        val f = root.resolve("bomb.pptx")
        java.util.zip.ZipOutputStream(Files.newOutputStream(f)).use { zip ->
            // One more than the cap; directory entries keep the file small.
            repeat(PptxReader.MAX_PPTX_ENTRIES + 1) { i ->
                zip.putNextEntry(java.util.zip.ZipEntry("e%06d/".format(i)))
                zip.closeEntry()
            }
        }
        val ex = assertFailsWith<ArchiveLimitException>(
            "PptxReader must run ZipCentralDirectoryCheck before opening the zip"
        ) {
            PptxReader.parse(f.toFile())
        }
        assertEquals(ArchiveLimitException.Reason.TOO_MANY_ENTRIES, ex.reason)
        assertTrue(ex.message!!.startsWith("too many entries"), "message was: ${ex.message}")
    }

    @Test
    fun `placeDirectly rejects root selection and honors ConflictPolicy`() {
        val root = Files.createTempDirectory("ofm-a2-place")

        // src == root (a "." selection) must be ignored, not moved.
        val zipDot = buildZip(root, "dot.zip", listOf("a.txt" to "x".toByteArray()))
        val destDot = Files.createTempDirectory("ofm-a2-dot-dest")
        ArchiveExtractor().extract(
            zipDot, destDot,
            placeSelectedDirectly = listOf("."),
            conflictPolicy = ConflictPolicy.KEEP_BOTH
        )
        assertEquals(0L, Files.list(destDot).use { it.count() }, "nothing may be placed for a root selection")

        val zip = buildZip(root, "sel.zip", listOf("a.txt" to "new".toByteArray()))

        // SKIP: existing destination file is left untouched and surfaced as skipped.
        val destSkip = Files.createTempDirectory("ofm-a2-skip-dest")
        Files.writeString(destSkip.resolve("a.txt"), "old")
        val skipReport = ArchiveExtractor().extract(
            zip, destSkip,
            placeSelectedDirectly = listOf("a.txt"),
            conflictPolicy = ConflictPolicy.SKIP
        )
        assertEquals("old", Files.readString(destSkip.resolve("a.txt")))
        assertTrue("a.txt" in skipReport.skipped, "SKIP must surface the skipped selection")

        // KEEP_BOTH: historical auto-rename behavior.
        val destBoth = Files.createTempDirectory("ofm-a2-both-dest")
        Files.writeString(destBoth.resolve("a.txt"), "old")
        ArchiveExtractor().extract(
            zip, destBoth,
            placeSelectedDirectly = listOf("a.txt"),
            conflictPolicy = ConflictPolicy.KEEP_BOTH
        )
        assertEquals("old", Files.readString(destBoth.resolve("a.txt")))
        assertEquals("new", Files.readString(destBoth.resolve("a (1).txt")))

        // REPLACE: existing destination file is replaced.
        val destReplace = Files.createTempDirectory("ofm-a2-replace-dest")
        Files.writeString(destReplace.resolve("a.txt"), "old")
        ArchiveExtractor().extract(
            zip, destReplace,
            placeSelectedDirectly = listOf("a.txt"),
            conflictPolicy = ConflictPolicy.REPLACE
        )
        assertEquals("new", Files.readString(destReplace.resolve("a.txt")))
        assertFalse(Files.exists(destReplace.resolve("a (1).txt")), "REPLACE must not auto-rename")

        // ASK (unresolvable here) behaves like SKIP, never silently overwrites.
        val destAsk = Files.createTempDirectory("ofm-a2-ask-dest")
        Files.writeString(destAsk.resolve("a.txt"), "old")
        ArchiveExtractor().extract(
            zip, destAsk,
            placeSelectedDirectly = listOf("a.txt"),
            conflictPolicy = ConflictPolicy.ASK
        )
        assertEquals("old", Files.readString(destAsk.resolve("a.txt")))
    }

    @Test
    fun `ZipModel duplicate enforces maxEntries`() {
        val root = Files.createTempDirectory("ofm-a2-dup")
        val zip = buildZip(root, "dup.zip", listOf("a.txt" to "a".toByteArray(), "b.txt" to "b".toByteArray()))
        val load = ZipModel.load(zip, maxEntries = 3)
        val model = load.model ?: error("load failed: ${load.reason}")
        assertEquals(2, model.entries().size)

        // 2 + 1 copy = 3: allowed.
        model.transfer(listOf("a.txt"), "", copy = true)
        assertEquals(3, model.entries().size)

        // 3 + 1 copy = 4 > 3: must be refused (load() must pass its maxEntries
        // cap into the model so duplicate() enforces the caller's limit).
        val ex = assertFailsWith<ZipEditException>("duplicate must enforce maxEntries") {
            model.transfer(listOf("a.txt"), "", copy = true)
        }
        assertEquals(ZipEditException.Reason.UNSUPPORTED, ex.reason)
        assertEquals(3, model.entries().size)
    }

    @Test
    fun `ArchiveLimitException reasons map from messages and explicit constructor`() {
        fun reason(msg: String) = ArchiveLimitException(msg).reason
        assertEquals(ArchiveLimitException.Reason.TOO_MANY_ENTRIES, reason("too many entries (> 100000)"))
        assertEquals(
            ArchiveLimitException.Reason.CENTRAL_DIRECTORY_TOO_LARGE,
            reason("central directory exceeds 67108864 bytes")
        )
        assertEquals(
            ArchiveLimitException.Reason.RATIO_EXCEEDED,
            reason("declared size 999999999 exceeds ratio limit (compressed 1) for bomb.bin")
        )
        assertEquals(ArchiveLimitException.Reason.RATIO_EXCEEDED, reason("compression ratio limit exceeded: bomb.bin"))
        assertEquals(
            ArchiveLimitException.Reason.RATIO_EXCEEDED,
            reason("cumulative compression ratio limit exceeded")
        )
        assertEquals(ArchiveLimitException.Reason.TOTAL_SIZE_EXCEEDED, reason("total size limit exceeded"))
        // Old/raw/localized messages fall back to OTHER, message unchanged.
        val raw = ArchiveLimitException("Cannot read free space (localized)")
        assertEquals(ArchiveLimitException.Reason.OTHER, raw.reason)
        assertEquals("Cannot read free space (localized)", raw.message)
        // Explicit reason wins over the message.
        assertEquals(
            ArchiveLimitException.Reason.UNREADABLE_SPACE,
            ArchiveLimitException("Cannot read free space", ArchiveLimitException.Reason.UNREADABLE_SPACE).reason
        )
        // Backward-compat: message strings are kept EXACTLY stable.
        assertEquals("too many entries (> 5)", ArchiveLimitException("too many entries (> 5)").message)
    }
}
