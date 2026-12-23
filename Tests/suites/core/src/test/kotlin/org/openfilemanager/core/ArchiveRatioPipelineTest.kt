package org.openfilemanager.core

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ArchiveRatioPipelineTest {

    private fun buildZip(
        root: java.nio.file.Path,
        name: String,
        entries: List<Pair<String, ByteArray>>
    ): java.nio.file.Path {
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

    private fun bigRepeat(kb: Int): ByteArray = ByteArray(kb * 1024) { (it % 251).toByte() }

    @Test
    fun `normal zip with multiple entries extracts`() {
        val root = Files.createTempDirectory("ofm-rp1")
        val zip = buildZip(root, "normal.zip", listOf(
            "a.txt" to "alpha".toByteArray(),
            "b/c.txt" to "beta".toByteArray(),
            "d.bin" to bigRepeat(64)
        ))
        val dest = Files.createTempDirectory("ofm-rp1-dest")
        val extractor = ArchiveExtractor()
        extractor.extract(zip, dest)
        assertEquals("alpha", Files.readString(dest.resolve("normal/a.txt")))
        assertEquals("beta", Files.readString(dest.resolve("normal/b/c.txt")))
        assertEquals(64 * 1024, Files.size(dest.resolve("normal/d.bin")).toLong())
    }

    @Test
    fun `later highly compressed entry after an earlier large entry is NOT given a weakened limit`() {
        val root = Files.createTempDirectory("ofm-rp2")
        val hugeFirst = bigRepeat(2048)
        val lie = bigRepeat(64)
        val declared = 4L * 1024 * 1024 * 1024
        val crc = java.util.zip.CRC32().apply { update(lie) }
        val out = java.io.ByteArrayOutputStream()
        fun w(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
        fun le32(v: Long) {
            for (i in 0 until 4) out.write(((v ushr (8 * i)) and 0xff).toInt().toByte().toInt())
        }
        fun le16(v: Int) {
            for (i in 0 until 2) out.write(((v ushr (8 * i)) and 0xff).toByte().toInt())
        }
        val name1 = "big.bin".toByteArray(Charsets.ISO_8859_1)
        val name2 = "latebomb.bin".toByteArray(Charsets.ISO_8859_1)
        val comp1: ByteArray
        val df = java.util.zip.Deflater()
        df.setInput(hugeFirst)
        df.finish()
        val buf1 = java.io.ByteArrayOutputStream()
        val tmp = ByteArray(64 * 1024)
        while (!df.finished()) { val n = df.deflate(tmp); buf1.write(tmp, 0, n) }
        comp1 = buf1.toByteArray()
        val crc1 = java.util.zip.CRC32().apply { update(hugeFirst) }
        val offsets = ArrayList<Int>()
        offsets.add(out.size())
        w("PK\u0003\u0004"); le16(20); le16(0); le16(8)
        le16(0); le16(0)
        le32(crc1.value); le32(comp1.size.toLong()); le32(hugeFirst.size.toLong())
        le16(name1.size); le16(0); out.write(name1); out.write(comp1)
        offsets.add(out.size())
        w("PK\u0003\u0004"); le16(20); le16(0); le16(0)
        le16(0); le16(0)
        le32(crc.value); le32(lie.size.toLong()); le32(declared)
        le16(name2.size); le16(0); out.write(name2); out.write(lie)
        val cdStart = out.size()
        for ((i, off) in offsets.withIndex()) {
            val nm = if (i == 0) name1 else name2
            val crcV = if (i == 0) crc1.value else crc.value
            val compV = if (i == 0) comp1.size.toLong() else lie.size.toLong()
            val uncV = if (i == 0) hugeFirst.size.toLong() else declared
            w("PK\u0001\u0002"); le16(20); le16(20); le16(0)
            if (i == 0) le16(8) else le16(0)
            le16(0); le16(0)
            le32(crcV); le32(compV); le32(uncV)
            le16(nm.size); le16(0); le16(0); le16(0); le16(0); le16(0)
            le32(off.toLong()); out.write(nm)
        }
        w("PK\u0005\u0006"); le16(0); le16(0); le16(2); le16(2)
        le32((out.size() - cdStart).toLong()); le32(cdStart.toLong()); le16(0)
        val zipPath = root.resolve("late.zip")
        Files.write(zipPath, out.toByteArray())

        val dest = Files.createTempDirectory("ofm-rp2-dest")
        val extractor = ArchiveExtractor()
        var rejected = false
        try {
            extractor.extract(zipPath, dest)
            val target = dest.resolve("late/latebomb.bin")
            if (Files.exists(target)) {
                assertTrue(Files.size(target) < 1024 * 1024, "no way a 4 GiB write happened: ${Files.size(target)}")
            } else {
                rejected = true
            }
        } catch (e: ArchiveLimitException) {
            rejected = true
        } catch (e: java.io.IOException) {
            rejected = true
        }
        assertTrue(rejected, "late bomb after a large entry must be rejected per-entry")
    }

    @Test
    fun `zip with many small entries extracts under the entry-count limit`() {
        val root = Files.createTempDirectory("ofm-rp3")
        val entries = (1..200).map { "f$it.txt" to "x$it".toByteArray() }
        val zip = buildZip(root, "many.zip", entries)
        val dest = Files.createTempDirectory("ofm-rp3-dest")
        ArchiveExtractor().extract(zip, dest)
        assertEquals("x42", Files.readString(dest.resolve("many/f42.txt")))
        assertEquals(200, Files.list(dest.resolve("many")).use { it.count() })
    }

    @Test
    fun `misleading declared size is rejected`() {
        val root = Files.createTempDirectory("ofm-rp4")
        val lie = bigRepeat(64)
        val declared = 4L * 1024 * 1024 * 1024
        val crc = java.util.zip.CRC32().apply { update(lie) }
        val out = java.io.ByteArrayOutputStream()
        fun w(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
        fun le32(v: Long) { for (i in 0 until 4) out.write(((v ushr (8 * i)) and 0xff).toInt().toByte().toInt()) }
        fun le16(v: Int) { for (i in 0 until 2) out.write(((v ushr (8 * i)) and 0xff).toInt().toByte().toInt()) }
        val nm = "bomb.bin".toByteArray(Charsets.ISO_8859_1)
        w("PK\u0003\u0004"); le16(20); le16(0); le16(0)
        le16(0); le16(0)
        le32(crc.value); le32(lie.size.toLong()); le32(declared)
        le16(nm.size); le16(0); out.write(nm); out.write(lie)
        val cdStart = out.size()
        w("PK\u0001\u0002"); le16(20); le16(20); le16(0); le16(0)
        le16(0); le16(0)
        le32(crc.value); le32(lie.size.toLong()); le32(declared)
        le16(nm.size); le16(0); le16(0); le16(0); le16(0); le16(0)
        le32(0); out.write(nm)
        w("PK\u0005\u0006"); le16(0); le16(0); le16(1); le16(1)
        le32((out.size() - cdStart).toLong()); le32(cdStart.toLong()); le16(0)
        val zipPath = root.resolve("lie.zip")
        Files.write(zipPath, out.toByteArray())

        val dest = Files.createTempDirectory("ofm-rp4-dest")
        var rejected = false
        try {
            ArchiveExtractor().extract(zipPath, dest)
            val t = dest.resolve("lie/bomb.bin")
            if (Files.exists(t)) assertTrue(Files.size(t) < 1024 * 1024, "not a 4 GiB write")
            else rejected = true
        } catch (e: ArchiveLimitException) { rejected = true
        } catch (e: java.io.IOException) { rejected = true }
        assertTrue(rejected, "misleading declared size must be rejected")
    }

    @Test
    fun `traversal attempts are blocked by the pipeline`() {
        val root = Files.createTempDirectory("ofm-rp5")
        val zip = buildZip(root, "trav.zip", listOf(
            "../escape.txt" to "nope".toByteArray(),
            "ok.txt" to "yes".toByteArray()
        ))
        val dest = Files.createTempDirectory("ofm-rp5-dest")
        assertFailsWith<UnsafeEntryException> {
            ArchiveExtractor().extract(zip, dest)
        }
        val zip2 = buildZip(root, "trav2.zip", listOf("ok.txt" to "yes".toByteArray()))
        val dest2 = Files.createTempDirectory("ofm-rp5b-dest")
        ArchiveExtractor().extract(zip2, dest2)
        assertEquals("yes", Files.readString(dest2.resolve("trav2/ok.txt")))
        assertTrue(!Files.exists(dest.resolve("escape.txt")), "no parent-dir escape")
    }

    @Test
    fun `cancellation during extraction stops and does not report success`() {
        val root = Files.createTempDirectory("ofm-rp6")
        val entries = (1..50).map { "f$it.bin" to bigRepeat(32) }
        val zip = buildZip(root, "cancel.zip", entries)
        val dest = Files.createTempDirectory("ofm-rp6-dest")
        var count = 0
        val cancelled = org.openfilemanager.core.ArchiveExtractor()
        try {
            cancelled.extract(
                zip, dest,
                onEntryWritten = { count++ },
                checkCancelled = { if (count >= 5) throw org.openfilemanager.core.OperationCancelledException() }
            )
            assertTrue(false, "cancellation must propagate")
        } catch (e: org.openfilemanager.core.OperationCancelledException) {
            assertEquals(true, count < 50, "cancelled early, not after all 50: $count")
        }
    }
}
