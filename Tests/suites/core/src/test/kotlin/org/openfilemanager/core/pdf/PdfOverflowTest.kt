package org.openfilemanager.core.pdf

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * Regression tests for integer overflow in PdfFile xref and object-stream
 * decoding: Long arithmetic plus range checks before narrowing to Int.
 */
class PdfOverflowTest {

    private fun pdf(xrefSection: String): ByteArray {
        val header = "%PDF-1.5\n"
        val offset = header.length
        return (header + xrefSection.replace("OFFSET", offset.toString())).toByteArray(Charsets.ISO_8859_1)
    }

    @Test
    fun `readXrefTable rejects a negative entry count`() {
        val bytes = pdf(
            "xref\n0 -5\ntrailer\n<< /Root 1 0 R /Size 1 >>\nstartxref\nOFFSET\n%%EOF\n"
        )
        assertFailsWith<PdfFormatException> { PdfFile(ByteBuffer.wrap(bytes)) }
    }

    @Test
    fun `readXrefTable rejects an oversized entry count`() {
        val bytes = pdf(
            "xref\n0 999999999\ntrailer\n<< /Root 1 0 R /Size 1 >>\nstartxref\nOFFSET\n%%EOF\n"
        )
        assertFailsWith<PdfFormatException> { PdfFile(ByteBuffer.wrap(bytes)) }
    }

    @Test
    fun `readXrefTable near Int max does not overflow object numbers`() {
        val bytes = pdf(
            "xref\n2147483647 2\n" +
                "0000000000 65535 f \n" +
                "0000000000 65535 f \n" +
                "trailer\n<< /Root 1 0 R /Size 1 >>\nstartxref\nOFFSET\n%%EOF\n"
        )
        val file = PdfFile(ByteBuffer.wrap(bytes))
        assertEquals(null, file.obj(2147483647))
    }

    @Test
    fun `object stream entry with overflowing First plus offset is ignored`() {
        val data = "1 2147483647\n<< /Type /Catalog >>".toByteArray(Charsets.ISO_8859_1)
        val out = ByteArrayOutputStream()
        fun w(s: String) { out.write(s.toByteArray(Charsets.ISO_8859_1)) }
        w("%PDF-1.5\n")
        val objStmOffset = out.size()
        w("5 0 obj\n<< /Type /ObjStm /N 1 /First ${"1 2147483647\n".length} /Length ${data.size} >>\nstream\n")
        out.write(data)
        w("\nendstream\nendobj\n")
        val xrefOffset = out.size()
        val rowLen = 7
        val rows = 11
        val xrefData = ByteArray(rows * rowLen)
        fun row(index: Int, type: Int, f2: Int, f3: Int) {
            val p = index * rowLen
            xrefData[p] = type.toByte()
            xrefData[p + 1] = (f2 ushr 24).toByte()
            xrefData[p + 2] = (f2 ushr 16).toByte()
            xrefData[p + 3] = (f2 ushr 8).toByte()
            xrefData[p + 4] = f2.toByte()
            xrefData[p + 5] = (f3 ushr 8).toByte()
            xrefData[p + 6] = f3.toByte()
        }
        row(1, 2, 5, 0) // object 1 lives in object stream 5, slot 0
        row(5, 1, objStmOffset, 0)
        w("10 0 obj\n<< /Type /XRef /Size 11 /W [1 4 2] /Root 1 0 R /Length ${xrefData.size} >>\nstream\n")
        out.write(xrefData)
        w("\nendstream\nendobj\n")
        w("startxref\n$xrefOffset\n%%EOF\n")
        val file = PdfFile(ByteBuffer.wrap(out.toByteArray()))
        assertNull(file.obj(1), "an out-of-range object-stream offset must be ignored")
    }
}
