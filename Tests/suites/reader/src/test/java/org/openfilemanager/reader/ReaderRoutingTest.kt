package org.openfilemanager.reader

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pure routing rules for the built-in reader: extension-driven, so behaviour
 * must not depend on the file existing or its content.
 */
class ReaderRoutingTest {

    @Test
    fun `pdf and docx map to their formats`() {
        assertEquals(ReaderFormat.PDF, ReaderRouting.formatOf("report.PDF"))
        assertEquals(ReaderFormat.DOCX, ReaderRouting.formatOf("notes.docx"))
        assertNull(ReaderRouting.formatOf("image.png"), "png is not a built-in reader format")
        assertNull(ReaderRouting.formatOf("noext"), "extension-less files have no format")
    }

    @Test
    fun `file overloads use the file name`() {
        assertEquals(ReaderFormat.PDF, ReaderRouting.formatOf(File("/any/path/x.pdf")))
        assertNull(ReaderRouting.formatOf(File("/any/path/x.txt")))
    }

    @Test
    fun `presentation and legacy doc detection is case-insensitive`() {
        assertTrue(ReaderRouting.isPresentation("deck.PpTx"))
        assertTrue(ReaderRouting.isLegacyDoc("old.DOC"))
        assertFalse(ReaderRouting.isPresentation("deck.pdf"))
        assertFalse(ReaderRouting.isLegacyDoc("new.docx"))
    }

    @Test
    fun `built-in reader covers mapped formats plus pptx and doc`() {
        assertTrue(ReaderRouting.isBuiltInReader("a.pdf"))
        assertTrue(ReaderRouting.isBuiltInReader("a.docx"))
        assertTrue(ReaderRouting.isBuiltInReader("a.pptx"))
        assertTrue(ReaderRouting.isBuiltInReader("a.doc"))
        assertFalse(ReaderRouting.isBuiltInReader("a.txt"))
        assertFalse(ReaderRouting.isBuiltInReader("a"))
    }

    @Test
    fun `extension-less provider names route by mime type`() {
        assertTrue(ReaderRouting.isBuiltInReader("noext", "application/pdf"))
        assertTrue(ReaderRouting.isBuiltInReader("noext", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        assertTrue(ReaderRouting.isBuiltInReader("noext", "application/vnd.openxmlformats-officedocument.presentationml.presentation"))
        assertFalse(ReaderRouting.isBuiltInReader("noext", "image/png"))
        assertFalse(ReaderRouting.isBuiltInReader("noext", null))
    }
}
