package org.openfilemanager.core

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SplitZipExtractTest {

    private fun tempDir(): Path = Files.createTempDirectory("ofm-splitzip")

    private fun splitArchive(dir: Path): Path {
        val bytes = ByteArrayOutputStream().also { bos ->
            ZipOutputStream(bos).use { z ->
                z.putNextEntry(ZipEntry("hello.txt"))
                z.write("hello split zip".repeat(200).toByteArray())
                z.closeEntry()
            }
        }.toByteArray()
        val cut = bytes.size / 2
        Files.write(dir.resolve("data.z01"), bytes.copyOfRange(0, cut))
        val last = dir.resolve("data.zip")
        Files.write(last, bytes.copyOfRange(cut, bytes.size))
        return last
    }

    private fun findExtracted(dest: Path): Path? =
        Files.walk(dest).use { s -> s.filter { it.fileName.toString() == "hello.txt" }.findFirst().orElse(null) }

    @Test
    fun `split zip extracts under the space-bound limits the app passes`() {
        val src = tempDir()
        val dest = tempDir()
        val zip = splitArchive(src)
        val usable = dest.toFile().usableSpace
        val report = SplitZip.extract(zip, dest, ExtractLimits(maxTotalBytes = usable))
        assertEquals(1, report.written)
        val out = findExtracted(dest)
        assertTrue(out != null, "extracted file must exist")
        assertEquals("hello split zip".repeat(200), Files.readString(out!!))
    }

    @Test
    fun `split zip extracts under default limits`() {
        val src = tempDir()
        val dest = tempDir()
        val zip = splitArchive(src)
        val report = SplitZip.extract(zip, dest, ExtractLimits())
        assertEquals(1, report.written)
    }

    @Test
    fun `space check and extraction work when destination does not exist yet`() {
        val src = tempDir()
        val parent = tempDir()
        val dest = parent.resolve("new/nested/out")
        val zip = splitArchive(src)
        val usable = SplitZip.usableSpaceOfNearestExisting(dest)
        assertTrue(usable > 0L, "usable space must come from the nearest existing ancestor")
        val report = SplitZip.extract(zip, dest, ExtractLimits(maxTotalBytes = usable))
        assertEquals(1, report.written)
        val out = findExtracted(dest)
        assertTrue(out != null, "extracted file must exist in the newly created destination")
    }
}
