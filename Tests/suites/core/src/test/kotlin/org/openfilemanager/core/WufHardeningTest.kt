package org.openfilemanager.core

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream

/**
 * JVM regression tests for the WU-F changes that previously had compile
 * verification only: L13 dangling-symlink resolution, L14 archive
 * direct-placement backup registration and L15 symlink-entry refusal.
 */
class WufHardeningTest {

    private fun tempDir(): Path = Files.createTempDirectory("ofm-wuf")

    private fun writeZip(zip: Path, entries: List<Pair<String, ByteArray>>, unixModes: Map<String, Int> = emptyMap()) {
        ZipArchiveOutputStream(Files.newOutputStream(zip)).use { out ->
            for ((name, bytes) in entries) {
                val e = ZipArchiveEntry(name)
                unixModes[name]?.let { e.unixMode = it }
                out.putArchiveEntry(e)
                out.write(bytes)
                out.closeArchiveEntry()
            }
        }
    }

    // -- L13: dangling symlinks -------------------------------------------------------------

    @Test
    fun `dangling symlink target is resolved instead of failing target-inside-source check`() {
        val root = tempDir().toRealPath()
        val src = Files.createDirectories(root.resolve("src"))
        val link = root.resolve("link")
        // The link target does not exist yet; it points inside the source tree.
        Files.createSymbolicLink(link, Path.of("src").resolve("not-yet"))
        val resolved = OpPathValidation.resolveRealPathAllowMissing(link)
        assertEquals(src.resolve("not-yet"), resolved)
        assertFailsWith<TargetInsideSourceException> {
            OpPathValidation.ensureTargetOutsideSources(link, listOf(src))
        }
    }

    @Test
    fun `symlink hop cap stops a dangling symlink chain`() {
        val root = tempDir().toRealPath()
        var prev = root.resolve("end")
        // 20 links exceed the 16-hop cap; each link target is the previous (missing) path.
        repeat(20) { i ->
            val link = root.resolve("l$i")
            Files.createSymbolicLink(link, prev.fileName)
            prev = link
        }
        val head = root.resolve("l19")
        assertFailsWith<IOException> { OpPathValidation.resolveRealPathAllowMissing(head) }
    }

    // -- L14: direct-placement REPLACE backups ----------------------------------------------

    @Test
    fun `direct placement replace registers the backup for recovery`() {
        val root = tempDir()
        val zip = root.resolve("a.zip")
        writeZip(zip, listOf("a.txt" to "new".toByteArray()))
        val dest = Files.createDirectories(root.resolve("dest"))
        Files.writeString(dest.resolve("a.txt"), "old")
        val backups = ReplaceBackupStore(root.resolve("rb"))

        val report = ArchiveExtractor(
            limits = ExtractLimits(),
            charset = Charsets.UTF_8,
            replaceBackups = backups,
            replaceOpId = "opL14"
        ).extract(
            zip, dest,
            placeSelectedDirectly = listOf("a.txt"),
            conflictPolicy = ConflictPolicy.REPLACE
        )

        assertEquals("new", Files.readString(dest.resolve("a.txt")), report.toString())
        val records = backups.recordsFor("opL14")
        assertEquals(1, records.size, "the replaced original must be registered for recovery")
        val backup = Path.of(records[0].backup)
        assertTrue(Files.exists(backup), "registered backup must stay on disk")
        assertEquals("old", Files.readString(backup))
    }

    @Test
    fun `direct placement without a backup store leaves no backup file`() {
        val root = tempDir()
        val zip = root.resolve("b.zip")
        writeZip(zip, listOf("b.txt" to "new".toByteArray()))
        val dest = Files.createDirectories(root.resolve("dest"))
        Files.writeString(dest.resolve("b.txt"), "old")

        ArchiveExtractor(ExtractLimits(), Charsets.UTF_8).extract(
            zip, dest,
            placeSelectedDirectly = listOf("b.txt"),
            conflictPolicy = ConflictPolicy.REPLACE
        )

        assertEquals("new", Files.readString(dest.resolve("b.txt")))
        val leftovers = Files.list(dest).use { s -> s.filter { it.fileName.toString().startsWith(".fm-replaced-") }.count() }
        assertEquals(0, leftovers, "unregistered backup is removed after success")
    }

    // -- L15: symlink entries are refused by extractOne -------------------------------------

    @Test
    fun `extractOne refuses a stored unix symlink entry`() {
        val root = tempDir()
        val zip = root.resolve("link.zip")
        val linkMode = 0xA1FF // S_IFLNK | 0777
        writeZip(
            zip,
            listOf(
                "link" to "/etc/passwd".toByteArray(),
                "file.txt" to "hello".toByteArray()
            ),
            unixModes = mapOf("link" to linkMode)
        )
        val dest = root.resolve("out").resolve("link")
        val err = assertFailsWith<IOException> { ZipRewriter.extractOne(zip, "link", dest) }
        assertTrue(err.message?.contains("symlink") == true, "unexpected message: ${err.message}")
        assertTrue(!Files.exists(dest), "the link target must never be materialized")

        val okDest = root.resolve("out").resolve("file.txt")
        ZipRewriter.extractOne(zip, "file.txt", okDest)
        assertEquals("hello", Files.readString(okDest))
    }
}
