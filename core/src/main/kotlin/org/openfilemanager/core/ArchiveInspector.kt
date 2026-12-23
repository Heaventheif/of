package org.openfilemanager.core

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.BasicFileAttributes

data class ArchiveEntryInfo(
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val compressedSize: Long,
    val modifiedAt: Long,
    val isLink: Boolean,
    val unsafe: Boolean
)

data class ArchiveListing(
    val entries: List<ArchiveEntryInfo>,
    val truncated: Boolean,
    val scanned: Int
)

object ArchiveInspector {

    private val probeRoot: Path = Paths.get("/")

    fun list(
        archive: Path,
        charset: Charset = Charsets.UTF_8,
        maxEntries: Int = 5_000,
        maxStreamBytes: Long = DEFAULT_MAX_STREAM_BYTES
    ): ArchiveListing {
        require(maxEntries > 0) { "maxEntries must be positive" }
        require(maxStreamBytes > 0L) { "maxStreamBytes must be positive" }
        return when (ArchiveFormat.detect(archive)) {
            ArchiveFormat.Kind.ZIP -> listZip(archive, charset, maxEntries)
            ArchiveFormat.Kind.TAR -> listTar(plain(archive), charset, maxEntries, maxStreamBytes)
            ArchiveFormat.Kind.TAR_GZ -> listTar(gz(archive), charset, maxEntries, maxStreamBytes)
            ArchiveFormat.Kind.TAR_XZ -> listTar(xz(archive), charset, maxEntries, maxStreamBytes)
            ArchiveFormat.Kind.GZ, ArchiveFormat.Kind.XZ -> listSingle(archive)
        }
    }

    private fun listZip(archive: Path, charset: Charset, maxEntries: Int): ArchiveListing {
        when (val verdict = ZipCentralDirectoryCheck.check(archive, maxEntries)) {
            is ZipCentralDirectoryCheck.Verdict.OverLimit ->
                throw ArchiveLimitException("too many entries (> $maxEntries)")
            is ZipCentralDirectoryCheck.Verdict.CentralDirectoryTooLarge ->
                throw ArchiveLimitException(
                    "central directory exceeds ${verdict.cap} bytes"
                )
            is ZipCentralDirectoryCheck.Verdict.Inconsistent ->
                throw ArchiveLimitException("zip ${verdict.problem}")
            else -> {}
        }
        ZipFile.builder().setPath(archive).setCharset(charset).setUseUnicodeExtraFields(true).get().use { zip ->
            val all = zip.entries
            val entries = ArrayList<ArchiveEntryInfo>(minOf(maxEntries, 256))
            var scanned = 0
            var truncated = false
            while (all.hasMoreElements()) {
                val e = all.nextElement()
                scanned++
                if (entries.size >= maxEntries) { truncated = true; break }
                entries += info(e.name, e.isDirectory, e.size, e.compressedSize, e.time, e.isUnixSymlink)
            }
            return ArchiveListing(entries, truncated, scanned)
        }
    }

    private fun listTar(
        open: InputStream,
        charset: Charset,
        maxEntries: Int,
        maxStreamBytes: Long
    ): ArchiveListing {
        open.use { raw ->
            val bounded = PreviewLimitInputStream(raw, maxStreamBytes)
            TarArchiveInputStream(BufferedInputStream(bounded, 64 * 1024), charset.name()).use { tar ->
                val entries = ArrayList<ArchiveEntryInfo>(minOf(maxEntries, 256))
                var scanned = 0
                var truncated = false
                while (true) {
                    val e = tar.nextEntry ?: break
                    scanned++
                    if (entries.size >= maxEntries) { truncated = true; break }
                    entries += info(
                        e.name, e.isDirectory, e.size, -1L, e.modTime.time,
                        e.isSymbolicLink || e.isLink || e.isCharacterDevice || e.isBlockDevice || e.isFIFO
                    )
                }
                return ArchiveListing(entries, truncated, scanned)
            }
        }
    }

    private fun listSingle(archive: Path): ArchiveListing {
        val attrs = Files.readAttributes(archive, BasicFileAttributes::class.java)
        val entry = ArchiveEntryInfo(
            name = ArchiveFormat.singleFileName(archive.fileName.toString()),
            isDirectory = false,
            size = -1L,
            compressedSize = attrs.size(),
            modifiedAt = attrs.lastModifiedTime().toMillis(),
            isLink = false,
            unsafe = false
        )
        return ArchiveListing(listOf(entry), truncated = false, scanned = 1)
    }

    private fun info(
        name: String,
        isDirectory: Boolean,
        size: Long,
        compressedSize: Long,
        modifiedAt: Long,
        isLink: Boolean
    ): ArchiveEntryInfo {
        if (SafeResolve.isRootMarker(name)) {
            return ArchiveEntryInfo(
                name = name,
                isDirectory = true,
                size = 0L,
                compressedSize = if (compressedSize < 0) -1L else compressedSize,
                modifiedAt = if (modifiedAt < 0) -1L else modifiedAt,
                isLink = isLink,
                unsafe = false
            )
        }
        val unsafe = try {
            SafeResolve.resolve(probeRoot, name)
            false
        } catch (e: UnsafeEntryException) {
            true
        }
        return ArchiveEntryInfo(
            name = name,
            isDirectory = isDirectory,
            size = if (size < 0) -1L else size,
            compressedSize = if (compressedSize < 0) -1L else compressedSize,
            modifiedAt = if (modifiedAt < 0) -1L else modifiedAt,
            isLink = isLink,
            unsafe = unsafe
        )
    }

    private fun plain(archive: Path): InputStream = Files.newInputStream(archive)

    private fun gz(archive: Path): InputStream =
        GzipCompressorInputStream.builder()
            .setInputStream(BufferedInputStream(Files.newInputStream(archive), 64 * 1024))
            .setDecompressConcatenated(true)
            .get()

    private fun xz(archive: Path): InputStream =
        XZCompressorInputStream.builder()
            .setInputStream(BufferedInputStream(Files.newInputStream(archive), 64 * 1024))
            .setDecompressConcatenated(true)
            .setMemoryLimitKiB(PREVIEW_XZ_MEMORY_LIMIT_KB)
            .get()

    internal class PreviewLimitInputStream(
        source: InputStream,
        private val maxBytes: Long
    ) : FilterInputStream(source) {
        private var consumed = 0L
        private val skipBuffer = ByteArray(8 * 1024)

        private fun remaining(): Long = maxBytes - consumed

        override fun read(): Int {
            if (remaining() <= 0L) {
                val probe = `in`.read()
                if (probe >= 0) throw ArchiveLimitException("archive preview scan exceeds $maxBytes bytes")
                return -1
            }
            val value = `in`.read()
            if (value >= 0) consumed++
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (offset < 0 || length < 0 || offset + length > buffer.size) {
                throw IndexOutOfBoundsException("offset=$offset length=$length size=${buffer.size}")
            }
            val remaining = remaining()
            if (remaining <= 0L) {
                val probe = ByteArray(1)
                val n = `in`.read(probe, 0, 1)
                if (n > 0) throw ArchiveLimitException("archive preview scan exceeds $maxBytes bytes")
                return -1
            }
            val allowed = minOf(remaining, length.toLong()).toInt()
            val count = `in`.read(buffer, offset, allowed)
            if (count > 0) consumed += count
            return count
        }

        override fun skip(count: Long): Long {
            if (count <= 0L) return 0L
            var skipped = 0L
            while (skipped < count) {
                val read = read(skipBuffer, 0, minOf(skipBuffer.size.toLong(), count - skipped).toInt())
                if (read < 0) break
                skipped += read
            }
            return skipped
        }
    }

    private const val PREVIEW_XZ_MEMORY_LIMIT_KB = 256 * 1024
    private const val DEFAULT_MAX_STREAM_BYTES = 512L * 1024L * 1024L
}
