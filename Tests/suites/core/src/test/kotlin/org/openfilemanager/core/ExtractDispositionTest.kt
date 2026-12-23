package org.openfilemanager.core

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.outputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlin.test.assertIs

/**
 * Regression tests for the explicit extraction outcome classification
 * (ExtractDisposition) and the placeDirectly skipped-parent leakage.
 */
class ExtractDispositionTest {

    private val tmp: Path = Files.createTempDirectory("disposition")

    private fun zip(name: String, entries: Map<String, ByteArray>): Path {
        val f = tmp.resolve(name)
        ZipOutputStream(f.outputStream().buffered()).use { z ->
            entries.forEach { (n, c) ->
                z.putNextEntry(ZipEntry(n))
                z.write(c)
                z.closeEntry()
            }
        }
        return f
    }

    @Test
    fun `written payload reports WRITTEN`() {
        val a = zip("w.zip", mapOf("a.txt" to "x".toByteArray()))
        val r = ArchiveExtractor().extract(a, tmp)
        assertEquals(ExtractDisposition.WRITTEN, r.disposition)
    }

    @Test
    fun `directory-only archive reports DIRECTORIES_ONLY with structure created`() {
        val a = zip("dirs.zip", mapOf("top/" to ByteArray(0)))
        val r = ArchiveExtractor().extract(a, tmp)
        assertEquals(ExtractDisposition.DIRECTORIES_ONLY, r.disposition)
        assertTrue(Files.isDirectory(tmp.resolve("dirs")))
    }

    @Test
    fun `empty archive reports EMPTY_ARCHIVE`() {
        val a = zip("e.zip", emptyMap())
        val r = ArchiveExtractor().extract(a, tmp)
        assertEquals(ExtractDisposition.EMPTY_ARCHIVE, r.disposition)
    }

    @Test
    fun `filtered single-file gz reports ALL_FILTERED and no output`() {
        val gz = tmp.resolve("only.gz")
        java.util.zip.GZIPOutputStream(gz.outputStream().buffered()).use { it.write("data".toByteArray()) }
        val r = ArchiveExtractor().extract(
            gz, tmp, filter = EntryFilter.only(setOf("never-matches"))
        )
        assertEquals(ExtractDisposition.ALL_FILTERED, r.disposition)
        assertEquals(0, r.written)
        assertEquals(0, r.skipped.size)
        assertFalse(Files.exists(tmp.resolve("only")))
    }

    @Test
    fun `placeDirectly skips descendants of a skipped directory`() {
        val a = zip("sel.zip", mapOf("dir/f.txt" to "x".toByteArray(), "keep.txt" to "y".toByteArray()))
        val dest = Files.createDirectory(tmp.resolve("out"))
        // Existing "dir" conflicts under SKIP policy; "dir/f.txt" must NOT be
        // scattered into dest root as "f.txt".
        Files.createDirectories(dest.resolve("dir"))
        val r = ArchiveExtractor().extract(
            a, dest, placeSelectedDirectly = listOf("dir", "dir/f.txt"), conflictPolicy = ConflictPolicy.SKIP
        )
        assertFalse(Files.exists(dest.resolve("f.txt")), "descendant of skipped dir must not leak into dest root")
        assertTrue("dir/f.txt" in r.skipped, "the descendant itself is reported skipped")
    }

    @Test
    fun `direct placement that skips an existing directory is not DIRECTORIES_ONLY`() {
        val a = zip("seldir.zip", mapOf("dir/" to ByteArray(0)))
        val dest = Files.createDirectory(tmp.resolve("out-skip-dir"))
        Files.createDirectories(dest.resolve("dir"))
        val r = ArchiveExtractor().extract(
            a, dest, placeSelectedDirectly = listOf("dir"), conflictPolicy = ConflictPolicy.SKIP
        )
        assertTrue("dir" in r.skipped)
        assertFalse(r.disposition == ExtractDisposition.DIRECTORIES_ONLY,
            "destinationDir already existed; a skipped directory was not placed")
        assertEquals(ExtractDisposition.ALL_SKIPPED, r.disposition)
    }

    @Test
    fun `direct placement of a real directory still reports DIRECTORIES_ONLY`() {
        val a = zip("newdir.zip", mapOf("dir/" to ByteArray(0)))
        val dest = Files.createDirectory(tmp.resolve("out-place-dir"))
        val r = ArchiveExtractor().extract(
            a, dest, placeSelectedDirectly = listOf("dir"), conflictPolicy = ConflictPolicy.SKIP
        )
        assertEquals(ExtractDisposition.DIRECTORIES_ONLY, r.disposition)
        assertTrue(Files.isDirectory(dest.resolve("dir")))
    }
}
