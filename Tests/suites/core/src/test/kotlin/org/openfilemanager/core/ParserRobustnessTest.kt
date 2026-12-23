package org.openfilemanager.core

import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.openfilemanager.core.pdf.PdfBudgetException
import org.openfilemanager.core.pdf.PdfEncryptedException
import org.openfilemanager.core.pdf.PdfFormatException
import org.openfilemanager.core.pdf.PdfResourceBudget
import org.openfilemanager.core.pdf.PdfTextDocument
import org.openfilemanager.core.pptx.MiniXml
import org.openfilemanager.core.pptx.PptxException
import org.openfilemanager.core.pptx.PptxReader

/**
 * Malformed-input robustness tests for the JVM parsers (PDF, MiniXml/PPTX):
 * truncation, bogus xref, nesting/count budgets, zip-bomb part and total
 * guards, plus a seeded mutation fuzz over a valid PDF. The DOCX reader is
 * delegated to mammoth.js inside a WebView and cannot be exercised on the JVM.
 */
class ParserRobustnessTest {

    // ------------------------------------------------------------------ PDF

    @Test
    fun `pdf with truncated xref table is rejected`() {
        val bytes = PdfBuilder().build()
        val cut = bytes.copyOf(bytes.size - 40) // lands inside the xref table
        assertFailsWith<PdfFormatException> { PdfTextDocument.open(cut) }
    }

    @Test
    fun `forged over-2GiB startxref is rejected as out of range`() {
        val b = PdfBuilder()
        b.build()
        // 5 GiB startxref: must fail as a format error, not wrap through
        // Int truncation into some readable offset.
        val forged = b.build(startxrefOffset = 5L * 1024L * 1024L * 1024L)
        assertFailsWith<PdfFormatException> { PdfTextDocument.open(forged) }
    }

    @Test
    fun `pdf with garbage startxref offset is rejected`() {
        val b = PdfBuilder()
        b.build() // populate the object offsets
        // Point startxref at the font dict object: not an xref table, not an
        // xref stream -> deterministic parse failure instead of a hang.
        val bogus = b.build(startxrefOffset = b.offsetOf(5).toLong())
        assertFailsWith<PdfFormatException> { PdfTextDocument.open(bogus) }
    }

    @Test
    fun `encrypted pdf is refused`() {
        val bytes = PdfBuilder().build(trailerExtra = " /Encrypt 5 0 R")
        assertFailsWith<PdfEncryptedException> { PdfTextDocument.open(bytes) }
    }

    @Test
    fun `stream budget excess throws the declared budget exception`() {
        val bytes = PdfBuilder().build()
        PdfTextDocument.open(bytes, PdfResourceBudget(maxTotalStreamBytes = 16)).use { doc ->
            assertFailsWith<PdfBudgetException> { doc.pageText(0) }
        }
    }

    @Test
    fun `pdf with lying stream length yields a page instead of a crash`() {
        val bytes = PdfBuilder().build(declaredLengthOverride = 5000)
        PdfTextDocument.open(bytes).use { doc ->
            assertEquals(1, doc.pageCount)
            doc.pageText(0) // must not throw on the short stream
        }
    }

    @Test
    fun `stream length at Int max falls back to endstream scanning`() {
        // L16: start + length must be computed in Long; no Int overflow and no
        // out-of-range indexing. The page still parses through the endstream scan.
        val bytes = PdfBuilder().build(declaredLengthOverride = Int.MAX_VALUE)
        PdfTextDocument.open(bytes).use { doc ->
            assertEquals(1, doc.pageCount)
            doc.pageText(0)
        }
    }

    @Test
    fun `negative stream length falls back to endstream scanning`() {
        val bytes = PdfBuilder().build(declaredLengthOverride = -5)
        PdfTextDocument.open(bytes).use { doc ->
            assertEquals(1, doc.pageCount)
            doc.pageText(0)
        }
    }

    @Test
    fun `seeded mutations of a valid pdf never leak unexpected exceptions`() {
        val base = PdfBuilder().build()
        for (seed in 1..300) {
            fuzzOnce(base, seed)
        }
    }

    private fun fuzzOnce(base: ByteArray, seed: Int) {
        val rnd = java.util.Random(seed.toLong() * 7919L)
        val mutated = base.copyOf().also { buf ->
            repeat(rnd.nextInt(3) + 1) { buf[rnd.nextInt(buf.size)] = rnd.nextInt(256).toByte() }
        }
        try {
            PdfTextDocument.open(mutated).use { doc ->
                if (doc.pageCount > 0) doc.pageText(0)
                doc.outline()
            }
        } catch (e: Exception) {
            val ok = e is PdfFormatException || e is PdfEncryptedException
            assertTrue(ok, "seed $seed leaked ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private class PdfBuilder {
        val out = java.io.ByteArrayOutputStream()
        val offsets = IntArray(6)

        fun offsetOf(obj: Int): Int = offsets[obj]

        fun build(
            content: String = "BT /F1 12 Tf 72 720 Td (hello) Tj ET",
            trailerExtra: String = "",
            startxrefOffset: Long? = null,
            declaredLengthOverride: Int? = null
        ): ByteArray {
            out.reset()
            val csb = content.toByteArray(Charsets.ISO_8859_1)
            fun w(s: String) { out.write(s.toByteArray(Charsets.ISO_8859_1)) }
            w("%PDF-1.4\n")
            offsets[1] = out.size(); w("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
            offsets[2] = out.size(); w("2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n")
            offsets[3] = out.size()
            w("3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] " +
                "/Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>\nendobj\n")
            offsets[4] = out.size()
            w("4 0 obj\n<< /Length ${declaredLengthOverride ?: csb.size} >>\nstream\n")
            out.write(csb)
            w("\nendstream\nendobj\n")
            offsets[5] = out.size()
            w("5 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n")
            val xrefPos = out.size()
            w("xref\n0 6\n")
            w("0000000000 65535 f \n")
            for (i in 1..5) w("%010d 00000 n \n".format(offsets[i]))
            w("trailer\n<< /Size 6 /Root 1 0 R$trailerExtra >>\nstartxref\n")
            w("${startxrefOffset ?: xrefPos.toLong()}\n%%EOF\n")
            return out.toByteArray()
        }
    }

    // -------------------------------------------------------------- MiniXml

    @Test
    fun `minixml rejects nesting beyond the depth budget`() {
        val xml = "<a>".repeat(320) + "deep" + "</a>".repeat(320)
        assertFailsWith<PptxException> { MiniXml.parse(xml) }
    }

    @Test
    fun `minixml rejects more than 100k elements`() {
        val xml = "<a/>".repeat(100_001)
        assertFailsWith<PptxException> { MiniXml.parse(xml) }
    }

    @Test
    fun `minixml rejects a tag body larger than 1 MiB`() {
        val xml = "<a " + "x".repeat((1 shl 20) + 16) + "=\"y\">t</a>"
        assertFailsWith<PptxException> { MiniXml.parse(xml) }
    }

    @Test
    fun `minixml survives unterminated and mismatched fragments`() {
        for (xml in listOf(
            "<a><b>text</a>", // mismatched close walks up
            "<a", // unterminated open tag
            "<a attr=\"unclosed", // unterminated attribute value
            "<a><![CDATA[never closed", // unterminated CDATA
            "<!-- unterminated comment", // unterminated comment
            "</orphan>" // close without open
        )) {
            MiniXml.parse(xml) // must not throw
        }
    }

    @Test
    fun `minixml decodes numeric and named entities`() {
        assertEquals("A", MiniXml.decode("&#x41;"))
        assertEquals("A", MiniXml.decode("&#65;"))
        assertEquals("&", MiniXml.decode("&amp;"))
        assertEquals("<b>", MiniXml.decode("&lt;b&gt;"))
        assertEquals("\uFFFD", MiniXml.decode("&#xZZ;"))
        // Unknown entities stay literal instead of eating the text.
        assertEquals("&unknown;", MiniXml.decode("&unknown;"))
    }

    // ---------------------------------------------------------------- PPTX

    @Test
    fun `minimal pptx parses via the slide-part fallback and finds text`() {
        val slide = "<p:sld show=\"1\"><p:cSld><p:spTree><p:sp><p:txBody>" +
            "<a:p><a:r><a:t>Hello bomb text</a:t></a:r></a:p>" +
            "</p:txBody></p:sp></p:spTree></p:cSld></p:sld>"
        val file = tempFile("minimal.pptx")
        writeZip(file, mapOf(
            "[Content_Types].xml" to { it.write(TYPES_XML.toByteArray()) },
            "ppt/slides/slide1.xml" to { it.write(slide.toByteArray()) }
        ))
        val pres = PptxReader.parse(file)
        assertEquals(1, pres.slides.size)
        assertEquals(listOf(0), pres.find("hello bomb"))
    }

    @Test
    fun `pptx slide part above the per-part budget is rejected before inflation`() {
        // 25 MiB of compressible text: a few KiB on disk, so the guard must
        // be on the entry size, not the file size.
        val file = bombZip(mapOf("ppt/slides/slide1.xml" to 25))
        val e = assertFailsWith<PptxException> { PptxReader.parse(file) }
        assertEquals(PptxException.Reason.TOO_LARGE, e.reason)
    }

    @Test
    fun `pptx total text budget across slides is enforced`() {
        // 3 slides x 14 MiB: each part fits the per-part budget, together
        // they exceed MAX_TOTAL_CHARS (40M).
        val file = bombZip(mapOf(
            "ppt/slides/slide1.xml" to 14,
            "ppt/slides/slide2.xml" to 14,
            "ppt/slides/slide3.xml" to 14
        ))
        val e = assertFailsWith<PptxException> { PptxReader.parse(file) }
        assertEquals(PptxException.Reason.TOO_LARGE, e.reason)
    }

    @Test
    fun `physically truncated pptx file is corrupt rather than a crash`() {
        val slide = SLIDE_XML_HEAD + "one" + SLIDE_XML_TAIL
        val file = tempFile("cut.pptx")
        writeZip(file, mapOf(
            "[Content_Types].xml" to { it.write(TYPES_XML.toByteArray()) },
            "ppt/slides/slide1.xml" to { it.write(slide.toByteArray()) }
        ))
        val truncated = file.readBytes().copyOf(file.length().toInt() / 2)
        file.writeBytes(truncated)
        val e = assertFailsWith<PptxException> { PptxReader.parse(file) }
        assertEquals(PptxException.Reason.CORRUPT, e.reason)
    }

    @Test
    fun `pptx magic sniffing routes OLE and non-OOXML files`() {
        val encrypted = tempFile("enc.pptx")
        encrypted.writeBytes(
            byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte()) +
                "x EncryptedPackage x".toByteArray(Charsets.UTF_16LE)
        )
        assertEquals(
            PptxException.Reason.ENCRYPTED,
            assertFailsWith<PptxException> { PptxReader.parse(encrypted) }.reason
        )
        val text = tempFile("plain.txt")
        text.writeBytes("just some text".toByteArray())
        assertEquals(
            PptxException.Reason.NOT_OOXML,
            assertFailsWith<PptxException> { PptxReader.parse(text) }.reason
        )
    }

    // -------------------------------------------------------------- helpers

    private fun writeZip(file: File, entries: Map<String, (OutputStream) -> Unit>) {
        ZipOutputStream(file.outputStream().buffered()).use { zos ->
            for ((name, writer) in entries) {
                zos.putNextEntry(ZipEntry(name))
                writer(zos)
                zos.closeEntry()
            }
        }
    }

    /**
     * Builds slides whose visible text is [mebib] MiB of 'a' each — highly
     * compressible, so the guards must be size-based, not file-size-based.
     */
    private fun bombZip(slides: Map<String, Int>): File {
        val file = tempFile("bomb.pptx")
        val chunk = "a".repeat(CHUNK)
        val entries = LinkedHashMap<String, (OutputStream) -> Unit>()
        entries["[Content_Types].xml"] = { it.write(TYPES_XML.toByteArray()) }
        for ((name, mebib) in slides) {
            entries[name] = { out ->
                out.write(SLIDE_XML_HEAD.toByteArray())
                repeat(mebib) { out.write(chunk.toByteArray()) }
                out.write(SLIDE_XML_TAIL.toByteArray())
            }
        }
        writeZip(file, entries)
        return file
    }

    private fun tempFile(name: String): File =
        java.nio.file.Files.createTempDirectory("ofm-parsers").resolve(name).toFile()

    private companion object {
        const val CHUNK = 1024 * 1024
        const val TYPES_XML = "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>"
        const val SLIDE_XML_HEAD = "<p:sld><p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>"
        const val SLIDE_XML_TAIL = "</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>"
    }
}
