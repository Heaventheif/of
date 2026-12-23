package org.openfilemanager.core

import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Bounded-failure regression coverage for the legacy .doc (CFB) extractor:
 * invalid containers must fail with [DocFormatException] of a specific
 * reason - never with an unbounded read, an out-of-bounds crash or a hang -
 * and honest inputs keep working.
 */
class DocTextExtractorTest {

    private val SIGNATURE = byteArrayOf(
        0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(),
        0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte()
    )

    private fun u16(v: Int) = byteArrayOf((v and 0xFF).toByte(), ((v ushr 8) and 0xFF).toByte())
    private fun u32(v: Int) = byteArrayOf(
        (v and 0xFF).toByte(), ((v ushr 8) and 0xFF).toByte(),
        ((v ushr 16) and 0xFF).toByte(), ((v ushr 24) and 0xFF).toByte()
    )

    /**
     * Minimal OLE/CFB container: 512-byte header, sector size 512, one FAT
     * sector, one directory sector, and any number of payload sectors. FAT
     * chains are supplied by the caller as (sector -> next) pairs.
     */
    private fun cfb(
        fat: Map<Int, Int>,
        dirStart: Int = 1,
        directory: ByteArray,
        extraSectors: Map<Int, ByteArray> = emptyMap()
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val header = ByteArray(512)
        SIGNATURE.copyInto(header)
        u16(9).copyInto(header, 0x1E)   // sector shift: 512
        u16(6).copyInto(header, 0x20)   // mini sector shift: 64
        u32(1).copyInto(header, 0x2C)   // number of FAT sectors
        u32(dirStart).copyInto(header, 0x30)
        u32(0x1000).copyInto(header, 0x38) // mini stream cutoff
        u32(-2).copyInto(header, 0x3C)  // mini FAT start: none
        u32(-2).copyInto(header, 0x44)  // DIFAT continuation: none
        u32(0).copyInto(header, 0x4C)   // DIFAT[0]: FAT lives in sector 0
        out.write(header)
        // Sector 0: the FAT itself.
        val fatSector = ByteArray(512)
        fat.entries.forEach { (s, next) ->
            u32(next).copyInto(fatSector, s * 4)
        }
        out.write(fatSector)
        // Sector 1: the directory.
        val dirSector = ByteArray(512)
        directory.copyInto(dirSector)
        out.write(dirSector)
        // Further sectors, addressed absolutely.
        val maxSector = (fat.keys + extraSectors.keys + dirStart).max()
        val sectors = ByteArray(((maxSector + 1) - 2).coerceAtLeast(0) * 512)
        extraSectors.forEach { (s, bytes) ->
            bytes.copyInto(sectors, (s - 2) * 512)
        }
        out.write(sectors)
        return out.toByteArray()
    }

    /** One 128-byte directory entry. */
    private fun dirEntry(
        name: String,
        type: Int,
        startSector: Int,
        size: Int
    ): ByteArray {
        val e = ByteArray(128)
        val nameBytes = name.toByteArray(Charsets.UTF_16LE)
        nameBytes.copyInto(e)
        u16(nameBytes.size + 2).copyInto(e, 0x40) // name length incl. NUL
        e[0x42] = type.toByte()
        u32(startSector).copyInto(e, 0x74)
        u32(size).copyInto(e, 0x78)
        return e
    }

    private val rootEntry
        get() = dirEntry("Root Entry", 5, -2, 0)

    @Test
    fun `non-OLE data is rejected as NOT_OLE`() {
        assertFailsWith<DocFormatException>("reason must be NOT_OLE") {
            DocTextExtractor.extract(ByteArray(2048) { it.toByte() })
        }.let { assertEquals(DocFormatException.Reason.NOT_OLE, it.reason) }
    }

    @Test
    fun `short data is rejected as NOT_OLE`() {
        assertFailsWith<DocFormatException> { DocTextExtractor.extract(ByteArray(16)) }
            .let { assertEquals(DocFormatException.Reason.NOT_OLE, it.reason) }
    }

    @Test
    fun `oversized file is refused before reading its contents`() {
        val big = File.createTempFile("ofm-doc-too-large", ".doc")
        try {
            // Sparse file: length is past MAX_FILE but nothing is written.
            java.io.RandomAccessFile(big, "rw").use { it.setLength(25L * 1024 * 1024 + 1) }
            val ex = assertFailsWith<DocFormatException> { DocTextExtractor.extract(big) }
            assertEquals(DocFormatException.Reason.TOO_LARGE, ex.reason)
        } finally {
            big.delete()
        }
    }

    @Test
    fun `cyclic FAT chain is rejected as CORRUPT, not an infinite loop`() {
        // Sector 2 points to sector 3, sector 3 back to 2: the visited
        // tracker must reject the cycle instead of looping forever.
        val data = cfb(
            fat = mapOf(2 to 3, 3 to 2),
            directory = rootEntry + dirEntry("WordDocument", 2, 2, 2048)
        )
        val ex = assertFailsWith<DocFormatException> { DocTextExtractor.extract(data) }
        assertEquals(DocFormatException.Reason.CORRUPT, ex.reason)
    }

    @Test
    fun `chain pointing past the file end is rejected as CORRUPT`() {
        // The entry starts at sector 2 but the container has no sector 2 at
        // all: complete-range validation must reject the truncated chain.
        val data = cfb(
            fat = mapOf(2 to -2),
            directory = rootEntry + dirEntry("WordDocument", 2, 2, 512)
        )
        val ex = assertFailsWith<DocFormatException> { DocTextExtractor.extract(data) }
        assertEquals(DocFormatException.Reason.CORRUPT, ex.reason)
    }

    @Test
    fun `special sector marker used as a FAT index is rejected`() {
        // FREESECT (-1) as the next pointer is structural, never data.
        val data = cfb(
            fat = mapOf(2 to -1),
            directory = rootEntry + dirEntry("WordDocument", 2, 2, 512)
        )
        val ex = assertFailsWith<DocFormatException> { DocTextExtractor.extract(data) }
        assertEquals(DocFormatException.Reason.CORRUPT, ex.reason)
    }

    @Test
    fun `FAT entry forging a huge sector id is rejected as CORRUPT`() {
        // Next pointer 0x7FFFFFF0: with Int math (id + 1) * 512 overflows
        // negative; the Long-math sectorOffset plus the range check must
        // reject it as CORRUPT rather than reading a wrapped offset.
        val data = cfb(
            fat = mapOf(2 to 0x7FFFFFF0.toInt()),
            directory = rootEntry + dirEntry("WordDocument", 2, 2, 512)
        )
        val ex = assertFailsWith<DocFormatException> { DocTextExtractor.extract(data) }
        assertEquals(DocFormatException.Reason.CORRUPT, ex.reason)
    }

    @Test
    fun `ole container without a WordDocument stream is UNSUPPORTED`() {
        val data = cfb(
            fat = mapOf(0 to -3, 1 to -2), // sector 0 = FAT, sector 1 = dir end
            directory = rootEntry
        )
        val ex = assertFailsWith<DocFormatException> { DocTextExtractor.extract(data) }
        assertEquals(DocFormatException.Reason.UNSUPPORTED, ex.reason)
    }

    @Test
    fun `invalid sector size in the header is CORRUPT`() {
        val data = cfb(
            fat = mapOf(0 to -3, 1 to -2),
            directory = rootEntry
        )
        // Sector shift 10 -> 1024-byte sectors: rejected by the CFB guard.
        u16(10).copyInto(data, 0x1E)
        val ex = assertFailsWith<DocFormatException> { DocTextExtractor.extract(data) }
        assertEquals(DocFormatException.Reason.CORRUPT, ex.reason)
    }

    @Test
    fun `cyclic directory sector chain is CORRUPT, not a hang`() {
        // Directory chain 1 -> 2 -> 1: the visited-set guard must abort.
        val data = cfb(
            fat = mapOf(0 to -3, 1 to 2, 2 to 1),
            directory = rootEntry
        )
        val ex = assertFailsWith<DocFormatException> { DocTextExtractor.extract(data) }
        assertEquals(DocFormatException.Reason.CORRUPT, ex.reason)
    }

    @Test
    fun `directory sector past the end of the file degrades safely`() {
        val data = cfb(
            fat = mapOf(0 to -3),
            dirStart = 500, // far beyond the file
            directory = rootEntry
        )
        val ex = assertFailsWith<DocFormatException> { DocTextExtractor.extract(data) }
        assertEquals(DocFormatException.Reason.CORRUPT, ex.reason)
    }

    @Test
    fun `negative WordDocument stream size is rejected as UNSUPPORTED`() {
        val word = dirEntry("WordDocument", 2, 2, -1)
        val data = cfb(
            fat = mapOf(0 to -3, 1 to -2, 2 to -2),
            directory = rootEntry + word
        )
        val ex = assertFailsWith<DocFormatException> { DocTextExtractor.extract(data) }
        assertEquals(DocFormatException.Reason.UNSUPPORTED, ex.reason)
    }

    @Test
    fun `word document with a bogus fib signature is UNSUPPORTED`() {
        // Stream size (0x1000) takes the normal (non-mini) path; the chain
        // delivers only sector 2, and its first u16 is not 0xA5EC, so the
        // FIB check refuses it.
        val wordStream = ByteArray(512)
        u16(0x1234).copyInto(wordStream)
        val word = dirEntry("WordDocument", 2, 2, 0x1000)
        val data = cfb(
            fat = mapOf(0 to -3, 1 to -2, 2 to -2),
            directory = rootEntry + word,
            extraSectors = mapOf(2 to wordStream)
        )
        val ex = assertFailsWith<DocFormatException> { DocTextExtractor.extract(data) }
        assertEquals(DocFormatException.Reason.UNSUPPORTED, ex.reason)
    }

    @Test
    fun `seeded mutations of a container never escape with unexpected exceptions`() {
        val wordStream = ByteArray(512)
        u16(0xA5EC).copyInto(wordStream)
        val word = dirEntry("WordDocument", 2, 2, 0x1000)
        val base = cfb(
            fat = mapOf(0 to -3, 1 to -2, 2 to -2),
            directory = rootEntry + word,
            extraSectors = mapOf(2 to wordStream)
        )
        val rnd = java.util.Random(1234L)
        repeat(300) {
            val mutated = base.copyOf()
            repeat(6) { mutated[rnd.nextInt(mutated.size)] = rnd.nextInt(256).toByte() }
            try {
                DocTextExtractor.extract(mutated) // any outcome is fine
            } catch (e: DocFormatException) {
                // Bounded, typed failure: exactly what the contract promises.
                assertTrue(e.reason.name in setOf("NOT_OLE", "UNSUPPORTED", "TOO_LARGE", "CORRUPT", "ENCRYPTED"))
            }
            // Anything else (OOM, AIOOBE, hang) fails the test.
        }
    }
}
