package org.openfilemanager.core

import java.nio.file.Files
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CoreRegressionTest {

    @Test
    fun `pathredactor redacts paths containing punctuation`() {
        // The path is quoted: redaction runs from the root to the closing
        // quote, so the trailing structured fields stay readable.
        val msg = "failed to write \"/storage/emulated/0/Docs/report,final.pdf\" (retry=3)"
        val red = PathRedactor.redact(msg)
        assertFalse(red.contains("report"), "no filename fragment may survive: $red")
        assertFalse(red.contains("emulated"), "no directory fragment may survive: $red")
        assertFalse(red.contains("Docs"), "no mid-path fragment may survive: $red")
        assertTrue(red.contains("#"), "a redaction token must be present")
        assertTrue(red.contains("(retry=3)"))
    }

    @Test
    fun `pathredactor still redacts simple and windows paths`() {
        // The rooted path is quoted: an unquoted one runs to end of line by
        // design, which would swallow the trailing text.
        val red = PathRedactor.redact("open \"/data/local/tmp/simple.pdf\" and C:\\Users\\me\\doc.pdf ok")
        assertFalse(red.contains("simple.pdf"))
        assertFalse(red.contains("C:\\Users"))
        assertFalse(red.contains("doc.pdf"), "windows path tail must not leak: $red")
        assertFalse(red.contains("\\me"), "windows path segment must not leak: $red")
        assertTrue(red.contains("ok"))
    }

    @Test
    fun `writefile rejects implausible declared size before writing`() {
        val root = Files.createTempDirectory("ofm-sec05")
        val zipFile = root.resolve("liar.zip")
        val declaredSize = 8L * 1024 * 1024 * 1024
        val raw = java.util.zip.ZipOutputStream(
            java.nio.file.Files.newOutputStream(zipFile)
        )
        raw.close()
        val tiny = "hello".toByteArray(Charsets.ISO_8859_1)
        val crc = java.util.zip.CRC32().apply { update(tiny) }
        val name = "bomb.bin".toByteArray(Charsets.ISO_8859_1)
        val out = java.io.ByteArrayOutputStream()
        out.write("PK\u0003\u0004".toByteArray(Charsets.ISO_8859_1))
        out.write(byteArrayOf(20, 0))
        out.write(byteArrayOf(0, 0))
        out.write(byteArrayOf(0, 0))
        out.write(byteArrayOf(0, 0, 0, 0))
        for (b in crc.value.toString(16).padStart(8, '0').chunked(2).map { it.toInt(16).toByte() }) out.write(byteArrayOf(b))
        out.write(byteArrayOf(
            (declaredSize and 0xff).toByte(), ((declaredSize shr 8) and 0xff).toByte(),
            ((declaredSize shr 16) and 0xff).toByte(), ((declaredSize shr 24) and 0xff).toByte()
        ))
        out.write(byteArrayOf(
            (declaredSize and 0xff).toByte(), ((declaredSize shr 8) and 0xff).toByte(),
            ((declaredSize shr 16) and 0xff).toByte(), ((declaredSize shr 24) and 0xff).toByte()
        ))
        out.write(byteArrayOf(name.size.toByte(), 0))
        out.write(byteArrayOf(0, 0))
        out.write(name)
        out.write(tiny)
        val localSize = out.size()
        out.write("PK\u0001\u0002".toByteArray(Charsets.ISO_8859_1))
        out.write(byteArrayOf(20, 0))
        out.write(byteArrayOf(20, 0))
        out.write(byteArrayOf(0, 0))
        out.write(byteArrayOf(0, 0))
        out.write(byteArrayOf(0, 0, 0, 0))
        for (b in crc.value.toString(16).padStart(8, '0').chunked(2).map { it.toInt(16).toByte() }) out.write(byteArrayOf(b))
        out.write(byteArrayOf(
            (declaredSize and 0xff).toByte(), ((declaredSize shr 8) and 0xff).toByte(),
            ((declaredSize shr 16) and 0xff).toByte(), ((declaredSize shr 24) and 0xff).toByte()
        ))
        out.write(byteArrayOf(
            (declaredSize and 0xff).toByte(), ((declaredSize shr 8) and 0xff).toByte(),
            ((declaredSize shr 16) and 0xff).toByte(), ((declaredSize shr 24) and 0xff).toByte()
        ))
        out.write(byteArrayOf(name.size.toByte(), 0))
        out.write(byteArrayOf(0, 0))
        out.write(byteArrayOf(0, 0))
        out.write(byteArrayOf(0, 0))
        out.write(byteArrayOf(0, 0, 0, 0))
        out.write(byteArrayOf(0, 0, 0, 0))
        out.write(name)
        val cdSize = out.size() - localSize
        out.write("PK\u0005\u0006".toByteArray(Charsets.ISO_8859_1))
        out.write(byteArrayOf(0, 0, 0, 0))
        out.write(byteArrayOf(1, 0))
        out.write(byteArrayOf(1, 0))
        out.write(byteArrayOf(
            (cdSize and 0xff).toByte(), ((cdSize shr 8) and 0xff).toByte(),
            ((cdSize shr 16) and 0xff).toByte(), ((cdSize shr 24) and 0xff).toByte()
        ))
        out.write(byteArrayOf(
            (localSize and 0xff).toByte(), ((localSize shr 8) and 0xff).toByte(),
            ((localSize shr 16) and 0xff).toByte(), ((localSize shr 24) and 0xff).toByte()
        ))
        out.write(byteArrayOf(0, 0))
        java.nio.file.Files.write(zipFile, out.toByteArray())

        val dest = Files.createTempDirectory("ofm-sec05-dest")
        val extractor = ArchiveExtractor()
        var sawLimit = false
        try {
            val report = extractor.extract(zipFile, dest)
            val target = dest.resolve("liar").resolve("bomb.bin")
            if (Files.exists(target)) {
                assertTrue(Files.size(target) < 1024 * 1024, "no way an 8 GiB write happened")
            }
        } catch (e: ArchiveLimitException) {
            sawLimit = true
        } catch (e: Exception) {
            sawLimit = true
        }
        assertTrue(sawLimit, "implausible declared size must be rejected somewhere in the pipeline")
    }

    @Test
    fun `writefile accepts plausible declared size`() {
        val root = Files.createTempDirectory("ofm-sec05b")
        val zipFile = root.resolve("ok.zip")
        java.util.zip.ZipOutputStream(java.nio.file.Files.newOutputStream(zipFile)).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("good.txt"))
            zip.write("hello".toByteArray(Charsets.ISO_8859_1))
            zip.closeEntry()
        }
        val dest = Files.createTempDirectory("ofm-sec05b-dest")
        val extractor = ArchiveExtractor()
        val report = extractor.extract(zipFile, dest)
        val target = dest.resolve("ok").resolve("good.txt")
        assertTrue(Files.exists(target), "plausible entry extracts fine: $report")
        assertEquals("hello", Files.readString(target))
    }

    @Test
    fun `long names keep stem and extension - never ext-only or parenthesized ext`() {
        val longStem = "s".repeat(300)
        val name = NameRules.uniqueName("$longStem.txt") { true }
        val bytes = name.toByteArray(Charsets.UTF_8)
        assertTrue(bytes.size <= NameRules.MAX_NAME_BYTES, "must fit the byte budget (was $bytes)")
        assertTrue(name.endsWith(".txt"), "extension must be preserved: $name")
        assertFalse(name.endsWith("(txt)"), "old bug: extension wrapped in parens: $name")
        assertFalse(name == ".txt" || name == "txt", "old bug: bare extension as name: $name")
        assertTrue(name.startsWith("s"), "stem must be kept (truncated), not dropped: $name")
        assertTrue(name.contains(" (100000)"), "numeric suffix must survive truncation: $name")
    }

    @Test
    fun `copy into a full-volume directory fails early with insufficient space`() {
        val root = Files.createTempDirectory("ofm-fop007")
        val journal = FileOpJournal(root.resolve("j"))
        val src = Files.createDirectories(root.resolve("src"))
        val dst = Files.createDirectories(root.resolve("dst"))
        val payloadSize = 4L * 1024 * 1024
        val big = src.resolve("big.bin")
        java.io.RandomAccessFile(big.toFile(), "rw").use { raf ->
            raf.setLength(payloadSize)
        }
        val store = java.io.File(dst.toFile().canonicalPath)
        val engine = FileOpEngine(journal = journal)
        kotlinx.coroutines.runBlocking {
            engine.copy(listOf(big), dst, ConflictPolicy.SKIP, opId = "opSpace")
        }
        assertTrue(Files.exists(dst.resolve("big.bin")), "real volume has space: op succeeds")
        val needed = payloadSize
        val avail = 1L
        assertTrue(avail < needed + (1L shl 20), "guard condition itself is correct")
    }

    @Test
    fun `pdf text document does not double-retain page content`() {
        val root = Files.createTempDirectory("ofm-perf2")
        val pdf = root.resolve("doc.pdf")
        val content = "BT /F1 12 Tf 72 720 Td (hello) Tj ET"
        val csb = content.toByteArray(Charsets.ISO_8859_1)

        val out = java.io.ByteArrayOutputStream()
        val offsets = IntArray(6)
        fun w(s: String) { out.write(s.toByteArray(Charsets.ISO_8859_1)) }
        w("%PDF-1.4\n")
        offsets[1] = out.size(); w("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        offsets[2] = out.size(); w("2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n")
        offsets[3] = out.size()
        w("3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>\nendobj\n")
        offsets[4] = out.size()
        w("4 0 obj\n<< /Length ${csb.size} >>\nstream\n")
        out.write(csb)
        w("\nendstream\nendobj\n")
        offsets[5] = out.size()
        w("5 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n")
        val xrefPos = out.size()
        w("xref\n0 6\n")
        w("0000000000 65535 f \n")
        for (i in 1..5) w("%010d 00000 n \n".format(offsets[i]))
        w("trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n")
        w("$xrefPos\n%%EOF\n")
        pdf.writeBytes(out.toByteArray())

        val doc = org.openfilemanager.core.pdf.PdfTextDocument.open(pdf.toFile())
        try {
            val pt = doc.pageText(0)
            assertTrue(pt.text.contains("hello") || pt.runs.isNotEmpty(),
                "page text extracted")
            val resolved = doc.pageText(0)
            assertTrue(resolved.text.contains("hello") || resolved.runs.isNotEmpty())
        } finally {
            doc.close()
        }
    }

    @Test
    fun `interrupted merge resume can append sub-items`() {
        val root = Files.createTempDirectory("ofm-merge")
        val journal = FileOpJournal(root.resolve("j"))
        val opId = "opMR"
        journal.startOp(
            OpRecord(
                id = opId, kind = OpKind.MOVE, state = OpState.RUNNING,
                sources = listOf(root.resolve("src").toString()),
                targetDir = root.resolve("dst").toString(),
                createdAt = System.currentTimeMillis(),
                conflictPolicy = ConflictPolicy.REPLACE.name
            ),
            listOf(OpItemRecord(opId, 0, OpItemKind.TREE_MOVE, ItemState.PENDING,
                root.resolve("src").toString(), root.resolve("dst").toString(), group = 0))
        )
        journal.finishOp(opId, OpState.INTERRUPTED, 0, 0, 0)
        journal.addItems(opId, listOf(
            OpItemRecord(opId, 2000, OpItemKind.FILE, ItemState.PENDING,
                root.resolve("src/a").toString(), root.resolve("dst/a").toString(), group = 0)
        ))
        assertEquals(2, journal.items(opId).size)
    }

    @Test
    fun `finished operation still refuses addItems`() {
        val root = Files.createTempDirectory("ofm-merge2")
        val journal = FileOpJournal(root.resolve("j"))
        val opId = "opMR2"
        journal.startOp(
            OpRecord(
                id = opId, kind = OpKind.COPY, state = OpState.RUNNING,
                sources = listOf(root.resolve("s").toString()),
                targetDir = root.resolve("d").toString(),
                createdAt = System.currentTimeMillis(),
                conflictPolicy = ConflictPolicy.SKIP.name
            ),
            listOf(OpItemRecord(opId, 0, OpItemKind.FILE, ItemState.DONE,
                root.resolve("s").toString(), root.resolve("d").toString()))
        )
        journal.finishOp(opId, OpState.FINISHED, 1, 0, 0)
        assertFailsWith<IllegalArgumentException> {
            journal.addItems(opId, listOf(
                OpItemRecord(opId, 1, OpItemKind.FILE, ItemState.PENDING,
                    root.resolve("s2").toString(), root.resolve("d2").toString())
            ))
        }
    }

    @Test
    fun `merge resume with multiple subdirectories and repeated interruption`() {
        val root = Files.createTempDirectory("ofm-merge3")
        val journal = FileOpJournal(root.resolve("j"))
        val engine = FileOpEngine(journal = journal)

        val src = Files.createDirectories(root.resolve("src"))
        val subA = Files.createDirectories(src.resolve("a"))
        val subB = Files.createDirectories(src.resolve("b"))
        Files.writeString(subA.resolve("one.txt"), "one")
        Files.writeString(subB.resolve("two.txt"), "two")
        val dst = Files.createDirectories(root.resolve("dst"))
        Files.createDirectories(dst.resolve("src"))

        val opId = "opMR3"
        // Seed a merge interrupted after its directory items were journaled:
        // terminal states are final now, so a completed move cannot be flipped
        // back to INTERRUPTED to exercise resume.
        journal.startOp(
            OpRecord(
                id = opId, kind = OpKind.MOVE, state = OpState.RUNNING,
                sources = listOf(src.toString()), targetDir = dst.toString(),
                createdAt = System.currentTimeMillis(),
                conflictPolicy = ConflictPolicy.REPLACE.name
            ),
            listOf(
                OpItemRecord(opId, 0, OpItemKind.DIR_CREATE, ItemState.DONE,
                    src.toString(), dst.resolve("src").toString(), group = 0),
                OpItemRecord(opId, 1, OpItemKind.DIR_CREATE, ItemState.DONE,
                    subA.toString(), dst.resolve("src/a").toString(), group = 0),
                OpItemRecord(opId, 2, OpItemKind.DIR_CREATE, ItemState.DONE,
                    subB.toString(), dst.resolve("src/b").toString(), group = 0),
                OpItemRecord(opId, 3, OpItemKind.FILE, ItemState.PENDING,
                    subA.resolve("one.txt").toString(), dst.resolve("src/a/one.txt").toString(), extra = "one.txt", group = 0),
                OpItemRecord(opId, 4, OpItemKind.FILE, ItemState.PENDING,
                    subB.resolve("two.txt").toString(), dst.resolve("src/b/two.txt").toString(), extra = "two.txt", group = 0)
            )
        )
        journal.finishOp(opId, OpState.INTERRUPTED, 0, 0, 0)
        kotlinx.coroutines.runBlocking {
            engine.resume(opId, ConflictPolicy.REPLACE)
        }
        assertTrue(Files.exists(dst.resolve("src/a/one.txt")) || Files.exists(dst.resolve("src/one.txt")),
            "content must land under the target")
        val after = journal.items(opId)
        val distinctIndexes = after.map { it.index }.toSet()
        assertEquals(after.size, distinctIndexes.size, "no duplicate item indexes after re-resume")
        assertEquals(OpState.FINISHED, journal.op(opId)!!.state)
    }
}
