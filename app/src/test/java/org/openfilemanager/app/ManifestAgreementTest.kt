package org.openfilemanager.app

import org.openfilemanager.app.platform.IncomingFiles
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.openfilemanager.app.platform.OfmDocumentsProvider

class ManifestAgreementTest {

    private fun manifestText(): String {
        val candidates = listOf(
            "src/main/AndroidManifest.xml",
            "app/src/main/AndroidManifest.xml",
            "../app/src/main/AndroidManifest.xml"
        )
        val file = candidates.map(::File).firstOrNull { it.isFile }
            ?: error("AndroidManifest.xml not found from ${File("").absolutePath}")
        return file.readText()
    }

    @Test
    fun `manifest does not advertise the unsupported file scheme`() {
        val manifest = manifestText()
        assertFalse(
            manifest.contains("android:scheme=\"file\""),
            "file:// must not be advertised: IncomingFiles rejects file URIs"
        )
        assertTrue(
            manifest.contains("android:scheme=\"content\""),
            "content:// handling must stay advertised and supported"
        )
    }

    @Test
    fun `manifest declares the Android 14 limited media permission`() {
        assertTrue(
            manifestText().contains("READ_MEDIA_VISUAL_USER_SELECTED"),
            "APP-3: limited access needs the VISUAL_USER_SELECTED declaration"
        )
    }

    @Test
    fun `documents provider is declared with the system permission`() {
        val manifest = manifestText()
        assertTrue(manifest.contains("android:name=\".platform.OfmDocumentsProvider\""))
        assertTrue(manifest.contains("android.content.action.DOCUMENTS_PROVIDER"))
        assertTrue(manifest.contains("android.permission.MANAGE_DOCUMENTS"))
    }

    @Test
    fun `file provider paths cover removable volumes`() {
        val candidates = listOf(
            "src/main/res/xml/file_paths.xml",
            "app/src/main/res/xml/file_paths.xml",
            "../app/src/main/res/xml/file_paths.xml"
        )
        val file = candidates.map(::File).firstOrNull { it.isFile }
            ?: error("file_paths.xml not found from ${File("").absolutePath}")
        assertTrue(file.readText().contains("<root-path"), "removable storage needs a root-path entry")
    }

    @Test
    fun `file_paths xml is structurally valid and incoming matches the staging dir`() {
        val candidates = listOf(
            "src/main/res/xml/file_paths.xml",
            "app/src/main/res/xml/file_paths.xml",
            "../app/src/main/res/xml/file_paths.xml"
        )
        val file = candidates.map(::File).firstOrNull { it.isFile }
            ?: error("file_paths.xml not found from ${File("").absolutePath}")
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance()
            .newDocumentBuilder().parse(file)
        val root = doc.documentElement
        assertEquals("paths", root.nodeName, "root element must be <paths>")
        val known = setOf(
            "root-path", "files-path", "cache-path", "external-path",
            "external-files-path", "external-cache-path", "external-media-path"
        )
        val children = root.childNodes
        val entries = ArrayList<Triple<String, String, String>>()
        for (i in 0 until children.length) {
            val n = children.item(i)
            if (n.nodeType != org.w3c.dom.Node.ELEMENT_NODE) continue
            assertTrue(n.nodeName in known, "unknown FileProvider tag <${n.nodeName}>")
            val attrs = n.attributes
            val name = attrs.getNamedItem("name")?.nodeValue
            val path = attrs.getNamedItem("path")?.nodeValue
            assertTrue(!name.isNullOrBlank(), "<${n.nodeName}> needs a name")
            assertTrue(!path.isNullOrBlank(), "<${n.nodeName} name=\"$name\"> needs a path")
            entries += Triple(n.nodeName, name, path)
        }
        assertTrue(entries.isNotEmpty(), "file_paths.xml must declare at least one root")
        // FileProvider matches by string prefix and strips one separator:
        // every directory-scoped root must be a complete directory ("." or
        // ending in '/'), never a prefix of the real directory names.
        for ((tag, name, path) in entries) {
            if (tag in setOf("files-path", "cache-path")) {
                assertTrue(
                    path == "." || path.endsWith("/"),
                    "<$tag name=\"$name\" path=\"$path\"> must be a whole directory" +
                        " ('.' or trailing '/'), not a name prefix"
                )
            }
        }
        val incoming = entries.firstOrNull { it.second == "incoming" }
        assertNotNull(incoming, "the incoming cache-path must exist")
        assertEquals(
            IncomingFiles.STAGING_DIR + "/",
            incoming.third,
            "the incoming cache-path must be exactly the staging directory"
        )
    }

    @Test
    fun `intake policy matches the manifest - content only`() {
        assertTrue(IncomingFiles.isAcceptableScheme("content"))
        assertFalse(IncomingFiles.isAcceptableScheme("file"))
        assertFalse(IncomingFiles.isAcceptableScheme(null))
        assertFalse(IncomingFiles.isAcceptableScheme(""))
        assertFalse(IncomingFiles.isAcceptableScheme("CONTENT"), "scheme matching is exact/lowercase")
    }
}
