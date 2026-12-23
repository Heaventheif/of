package org.openfilemanager.app.platform

import java.io.File
import java.nio.file.Files
import org.openfilemanager.core.FileKind
import org.openfilemanager.core.FileKinds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pure contracts of the documents provider and the incoming-file naming:
 * create-parent guard (H3), children-URI parser (M2), MIME-aware kinds and
 * staging name sanitization (WU-D).
 */
class DocumentsProviderContractTest {

    @Test
    fun `create parent must be a real directory outside protected subtrees`() {
        val root = Files.createTempDirectory("ofm-docs-root").toFile()
        val dir = File(root, "folder").apply { mkdirs() }
        assertTrue(createParentAllowed(dir, listOf(root.absolutePath)))
        assertFalse(createParentAllowed(File(root, "missing"), listOf(root.absolutePath)),
            "a non-directory parent is refused")
        val protected = File(root, "Android/data/com.example").apply { mkdirs() }
        assertFalse(createParentAllowed(protected, listOf(root.absolutePath)),
            "Android/data is refused")
        val link = File(root, "link")
        val linked = runCatching { Files.createSymbolicLink(link.toPath(), dir.toPath()) }.isSuccess
        if (linked) {
            assertFalse(createParentAllowed(link, listOf(root.absolutePath)),
                "a symlinked parent is refused even when it points at a real directory")
        }
    }

    @Test
    fun `children uri parser accepts document and tree child shapes`() {
        assertEquals("primary:notes", parseChildrenUriPath(listOf("document", "primary:notes", "children")))
        assertEquals("primary:notes", parseChildrenUriPath(listOf("tree", "primary:", "document", "primary:notes", "children")))
        assertNull(parseChildrenUriPath(listOf("document", "primary:notes")))
        assertNull(parseChildrenUriPath(listOf("children", "primary:notes")))
        assertNull(parseChildrenUriPath(listOf("document", "x", "y", "children")))
        assertNull(parseChildrenUriPath(listOf("tree", "primary:", "document", "primary:notes")))
        assertNull(parseChildrenUriPath(listOf("tree", "primary:", "document", "primary:notes", "other")))
    }

    @Test
    fun `file kinds fall back to mime only when the extension is unknown`() {
        assertEquals(FileKind.PDF, FileKinds.of("noext", "application/pdf"))
        assertEquals(FileKind.DOCUMENT, FileKinds.of("noext", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        assertEquals(FileKind.PRESENTATION, FileKinds.of("noext", "application/vnd.openxmlformats-officedocument.presentationml.presentation"))
        assertEquals(FileKind.ARCHIVE, FileKinds.of("noext", "application/zip"))
        assertEquals(FileKind.IMAGE, FileKinds.of("noext", "image/png"))
        assertEquals(FileKind.AUDIO, FileKinds.of("noext", "audio/mpeg"))
        assertEquals(FileKind.VIDEO, FileKinds.of("noext", "video/mp4"))
        assertEquals(FileKind.TEXT, FileKinds.of("noext", "text/plain"))
        assertEquals(FileKind.OTHER, FileKinds.of("noext", null))
        // A known extension always wins over a conflicting provider MIME; an
        // unknown extension still falls back to the MIME type.
        assertEquals(FileKind.PDF, FileKinds.of("report.pdf", "application/zip"))
        assertEquals(FileKind.PDF, FileKinds.of("data.bin", "application/pdf"))
    }

    @Test
    fun `staging names strip control and bidi characters and path separators`() {
        val cleaned = IncomingFiles.stagedNameFor("bad\u0000\u202Ename/with\\sep", "text/plain")
        assertFalse(cleaned.contains('\u0000'))
        assertFalse(cleaned.contains('\u202E'))
        assertFalse(cleaned.contains('/'))
        assertFalse(cleaned.contains('\\'))
        assertTrue(cleaned.endsWith(".txt"), "MIME infers the missing extension: $cleaned")
        assertEquals("report.pdf", IncomingFiles.stagedNameFor("report.pdf", "application/pdf"),
            "an existing extension is kept and none is added")
        assertEquals("file", IncomingFiles.stagedNameFor("..", null))
        assertEquals("file", IncomingFiles.stagedNameFor("", null))
        assertEquals("photo.jpg", IncomingFiles.stagedNameFor("photo", "image/jpeg"))
        assertEquals("noext", IncomingFiles.stagedNameFor("noext", "application/x-unknown"))
    }

    @Test
    fun `staging names are bounded in characters and utf8 bytes while keeping the extension`() {
        val long = "a".repeat(300)
        val name = IncomingFiles.stagedNameFor(long, "application/pdf")
        assertTrue(name.length <= 120)
        assertTrue(name.toByteArray(Charsets.UTF_8).size <= 200)
        assertTrue(name.endsWith(".pdf"), "the extension survives truncation: $name")

        val wide = "\u0645".repeat(300) // 2 UTF-8 bytes each
        val wideName = IncomingFiles.stagedNameFor(wide, "image/png")
        assertTrue(wideName.toByteArray(Charsets.UTF_8).size <= 200)
        assertTrue(wideName.endsWith(".png"))
    }

    @Test
    fun `staging names truncate huge suffixes and keep unicode boundaries intact`() {
        val hugeSuffix = "file." + "x".repeat(400)
        val cut = IncomingFiles.stagedNameFor(hugeSuffix, null)
        assertTrue(cut.length <= 120, "length=${cut.length}")
        assertTrue(cut.toByteArray(Charsets.UTF_8).size <= 200, "bytes=${cut.toByteArray(Charsets.UTF_8).size}")
        assertFalse(cut.endsWith(".") || cut.endsWith(" "))
        assertTrue(cut.startsWith("file."), "stem and start of suffix survive: $cut")

        val emoji = "\uD83D\uDE00".repeat(100)
        val withEmoji = IncomingFiles.stagedNameFor("$emoji." + "y".repeat(300), null)
        assertTrue(withEmoji.length <= 120)
        assertTrue(withEmoji.toByteArray(Charsets.UTF_8).size <= 200)
        assertFalse(withEmoji.endsWith(".") || withEmoji.endsWith(" "))
        var i = 0
        while (i < withEmoji.length) {
            val cp = withEmoji.codePointAt(i)
            assertFalse(cp in 0xD800..0xDFFF, "no unpaired surrogate at index $i")
            i += Character.charCount(cp)
        }

        val spaced = "a.b" + " ".repeat(20) + "c"
        val trimmed = IncomingFiles.stagedNameFor(spaced, null)
        assertFalse(trimmed.endsWith(".") || trimmed.endsWith(" "))
    }

    @Test
    fun `mime extensions cover the built-in reader and archive formats`() {
        assertEquals("pdf", IncomingFiles.extensionForIncomingMime("application/pdf"))
        assertEquals("docx", IncomingFiles.extensionForIncomingMime("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        assertEquals("pptx", IncomingFiles.extensionForIncomingMime("application/vnd.openxmlformats-officedocument.presentationml.presentation"))
        assertEquals("epub", IncomingFiles.extensionForIncomingMime("application/epub+zip"))
        assertNull(IncomingFiles.extensionForIncomingMime("application/octet-stream"))
        assertNull(IncomingFiles.extensionForIncomingMime(null))
    }
}
