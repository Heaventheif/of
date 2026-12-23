package org.openfilemanager.core

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileSourceTest {

    @Test
    fun `local file source exposes path metadata and streams`() {
        val dir = Files.createTempDirectory("ofm-source").toFile()
        val file = File(dir, "note.txt").apply { writeText("hello") }
        val source = LocalFileSource(file)

        assertEquals("file:${file.absolutePath}", source.identity)
        assertEquals("note.txt", source.displayName)
        assertEquals("text/plain", source.mimeType)
        assertNull(source.sourceUri)
        assertEquals(file.absolutePath, source.localPath)
        assertEquals(5L, source.sizeBytes())
        assertTrue(source.lastModified()!! > 0L)
        assertTrue(source.canRead())
        assertTrue(source.canWrite())
        assertFalse(source.requiresLocalCopyForRandomAccess())

        assertEquals("hello", source.openInputStream().use { it.readBytes().decodeToString() })
        source.openOutputStream().use { it.write("world".toByteArray()) }
        assertEquals("world", file.readText())
    }

    @Test
    fun `missing file reports no size and keeps its identity`() {
        val dir = Files.createTempDirectory("ofm-source-missing").toFile()
        val missing = File(dir, "gone.bin")
        val source = LocalFileSource(missing)

        assertNull(source.sizeBytes())
        assertFalse(source.canRead())
        assertEquals(missing.absolutePath, source.localPath)
    }
}
