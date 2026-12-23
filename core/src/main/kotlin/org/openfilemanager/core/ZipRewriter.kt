package org.openfilemanager.core

import java.io.BufferedOutputStream
import java.io.IOException
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.zip.ZipEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream

object ZipRewriter {
    private const val SPACE_MARGIN = 32L * 1024 * 1024

    private const val EXTRACT_ONE_MAX_BYTES = 512L shl 20

    private const val EXTRACT_ONE_SLACK_BYTES = 1L shl 20
    private const val EXTRACT_ONE_RATIO = 200L
    private const val MAX_BACKUP_ATTEMPTS = 1000

    fun write(model: ZipModel, isCancelled: () -> Boolean = { false }) {
        val archive = model.archive
        val entries = model.entries()
        if (!model.verifyNamesEncodable(Charsets.UTF_8)) {
            throw IOException("entry names cannot be represented as UTF-8; save refused to avoid corrupting filenames")
        }
        val extra = entries.sumOf { (it.source as? ZipSource.External)?.let { s -> runCatching { Files.size(s.path) }.getOrDefault(0L) } ?: 0L }
        val usable = runCatching { archive.toFile().usableSpace }.getOrDefault(0L)
        if (usable > 0 && usable < Files.size(archive) + extra + SPACE_MARGIN) throw IOException("not enough free space to save")

        val temp = archive.resolveSibling(".fm-tmp-zip-${System.nanoTime()}")
        try {
            org.apache.commons.compress.archivers.zip.ZipFile.builder()
                .setPath(archive)
                .setCharset(model.charset)
                .setUseUnicodeExtraFields(true)
                .get().use { source ->
                ZipArchiveOutputStream(BufferedOutputStream(Files.newOutputStream(temp))).use { rawOut ->
                    rawOut.setEncoding(Charsets.UTF_8.name())
                    rawOut.setUseLanguageEncodingFlag(true)
                    val out = ZipOut(rawOut)
                    for (info in entries) {
                        if (isCancelled()) throw IOException("cancelled")
                        when (val src = info.source) {
                            is ZipSource.Directory -> {
                                val dir = ZipEntry(info.name)
                                if (info.modifiedAt > 0) dir.time = info.modifiedAt
                                out.put(dir, info.unixMode, isDirectory = true)
                                out.close()
                            }
                            is ZipSource.Original -> {
                                val old = source.getEntry(src.name) ?: throw IOException("entry vanished: ${src.name}")
                                val e = ZipEntry(info.name)
                                if (old.time >= 0) e.time = old.time
                                old.comment?.let { e.comment = it }
                                if (old.method == ZipEntry.STORED) {
                                    e.method = ZipEntry.STORED
                                    e.size = old.size; e.compressedSize = old.size; e.crc = old.crc
                                }
                                out.put(e, src.unixMode, isDirectory = false)
                                source.getInputStream(old).use { it.copyTo(out.stream()) }
                                out.close()
                            }
                            is ZipSource.External -> {
                                val e = ZipEntry(info.name)
                                if (info.modifiedAt > 0) e.time = info.modifiedAt
                                out.put(e, info.unixMode, isDirectory = false)
                                Files.newInputStream(src.path).use { it.copyTo(out.stream()) }
                                out.close()
                            }
                        }
                    }
                }
            }
            verify(temp, entries)
            replaceOriginal(temp, archive, entries)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    private class ZipOut(private val raw: ZipArchiveOutputStream) {
        fun put(e: ZipEntry, unixMode: Int, isDirectory: Boolean) {
            val out = org.apache.commons.compress.archivers.zip.ZipArchiveEntry(e.name).apply {
                time = e.time
                e.comment?.let { comment = it }
                if (e.method == ZipEntry.STORED) {
                    method = ZipEntry.STORED
                    size = e.size; compressedSize = e.compressedSize; crc = e.crc
                }
            }
            if (unixMode > 0) {
                val type = if (isDirectory) 0x4000 else 0x8000
                out.setUnixMode(type or (unixMode and 0xFFF))
            }
            raw.putArchiveEntry(out)
        }

        fun stream() = raw
        fun close() = raw.closeArchiveEntry()
    }

    private fun replaceOriginal(temp: Path, archive: Path, entries: List<ZipEntryInfo>) {
        AtomicIO.fsyncFile(temp)
        try {
            Files.move(temp, archive, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            AtomicIO.fsyncDirectory(archive.parent)
            return
        } catch (_: AtomicMoveNotSupportedException) {
        } catch (_: IOException) {
        }
        try {
            Files.move(temp, archive, StandardCopyOption.REPLACE_EXISTING)
            AtomicIO.fsyncDirectory(archive.parent)
            return
        } catch (_: IOException) {
        }
        overwriteWithBackup(temp, archive, entries)
    }

    internal fun overwriteWithBackup(temp: Path, archive: Path, entries: List<ZipEntryInfo>) {
        val backup = uniqueBackup(archive)
        try {
            Files.copy(archive, backup)
            AtomicIO.fsyncFile(backup)
        } catch (t: Throwable) {
            runCatching { Files.deleteIfExists(backup) }
            throw IOException("could not back up the original; it was left untouched", t)
        }
        try {
            copyOver(temp, archive)
            verify(archive, entries)
        } catch (t: Throwable) {
            try {
                copyOver(backup, archive)
            } catch (restore: Throwable) {
                t.addSuppressed(restore)
                throw IOException("save failed and the original could not be restored; backup kept at $backup", t)
            }
            runCatching { Files.deleteIfExists(backup) }
            throw t
        }
        runCatching { Files.deleteIfExists(backup) }
    }

    private fun copyOver(from: Path, to: Path) {
        FileChannel.open(to, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use { ch ->
            Files.newInputStream(from).use { it.copyTo(Channels.newOutputStream(ch)) }
            ch.force(true)
        }
    }

    private fun uniqueBackup(archive: Path): Path {
        for (n in 0 until MAX_BACKUP_ATTEMPTS) {
            val candidate = archive.resolveSibling("${archive.fileName}.${if (n == 0) "" else "$n."}bak")
            if (!Files.exists(candidate)) return candidate
        }
        throw IOException("could not find a free backup name for $archive")
    }

    private fun verify(temp: Path, expected: List<ZipEntryInfo>) {
        java.util.zip.ZipFile(temp.toFile()).use { zf ->
            val names = HashSet<String>()
            val e = zf.entries()
            val buf = ByteArray(64 * 1024)
            while (e.hasMoreElements()) {
                val entry = e.nextElement()
                names += entry.name
                if (entry.isDirectory) continue
                val crc = java.util.zip.CRC32()
                var total = 0L
                zf.getInputStream(entry).use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (entry.size >= 0 && total > entry.size) throw IOException("verification failed")
                        crc.update(buf, 0, n)
                    }
                }
                if (entry.size >= 0 && total != entry.size) throw IOException("verification failed")
                if (entry.crc != -1L && crc.value != entry.crc) throw IOException("verification failed")
            }
            if (names.size != expected.size || expected.any { it.name !in names }) throw IOException("verification failed")
        }
    }

    private class CountingSeekableChannel(
        private val channel: java.nio.channels.SeekableByteChannel
    ) : java.nio.channels.SeekableByteChannel by channel {
        var count = 0L
            private set

        override fun read(dst: java.nio.ByteBuffer): Int {
            val n = channel.read(dst)
            if (n > 0) count = RatioGuard.saturatedAdd(count, n.toLong())
            return n
        }
    }

    @Suppress("LongMethod")
    fun extractOne(
        archive: Path,
        originalName: String,
        dest: Path,
        charset: java.nio.charset.Charset = Charsets.UTF_8
    ) {
        // Commons Compress ZipFile honors the archive's charset (java.util.zip
        // is UTF-8-only and would misread ZipModel-loaded archives with
        // non-UTF-8 entry names).
        CountingSeekableChannel(
            Files.newByteChannel(archive, StandardOpenOption.READ)
        ).use { channel ->
            org.apache.commons.compress.archivers.zip.ZipFile.builder()
                .setSeekableByteChannel(channel)
                .setCharset(charset)
                .setUseUnicodeExtraFields(true)
                .get().use { zf ->
                    extractEntry(zf, channel, originalName, dest)
                }
        }
    }

    @Suppress("CyclomaticComplexMethod", "NestedBlockDepth", "ThrowsCount")
    private fun extractEntry(
        zf: org.apache.commons.compress.archivers.zip.ZipFile,
        channel: CountingSeekableChannel,
        originalName: String,
        dest: Path
    ) {
        val entry = zf.getEntry(originalName)?.takeIf { !it.isDirectory } ?: throw IOException("entry not found")
        // A stored symlink entry must never be materialized as a file with
        // its link-target bytes as content (and a link target is not data).
        if (entry.isUnixSymlink) throw IOException("symlink entry")
        if (entry.size in 1 until Long.MAX_VALUE && entry.size > EXTRACT_ONE_MAX_BYTES) {
            throw IOException("entry too large to open (${entry.size} bytes)")
        }
        dest.parent?.let { Files.createDirectories(it) }
        val tmp = dest.resolveSibling(".fm-view-${java.util.UUID.randomUUID()}")
        val knownCompressed = entry.compressedSize.takeIf { it > 0L }
        val startCompressed = channel.count
        try {
            var written = 0L
            zf.getInputStream(entry).use { ins ->
                Files.newOutputStream(tmp, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { os ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        written += n
                        if (written > EXTRACT_ONE_MAX_BYTES) {
                            throw IOException("entry expands beyond ${EXTRACT_ONE_MAX_BYTES} bytes (zip bomb?)")
                        }
                        // The declared compressed size is untrusted: bound the
                        // ratio by the smaller of declared and actually read.
                        val actual = (channel.count - startCompressed).coerceAtLeast(0L)
                        val basis = guardBasis(knownCompressed, actual)
                        val allowed = RatioGuard.allowedBytes(
                            RatioGuard.saturatedAdd(basis, 64 * 1024),
                            EXTRACT_ONE_RATIO,
                            EXTRACT_ONE_SLACK_BYTES
                        )
                        if (written > allowed) throw IOException("entry expansion ratio beyond limit")
                        os.write(buf, 0, n)
                    }
                }
            }
            if (entry.size in 1 until Long.MAX_VALUE && written != entry.size) {
                throw IOException("entry size mismatch (declared ${entry.size}, got $written)")
            }
            if (Files.exists(dest, LinkOption.NOFOLLOW_LINKS)) {
                AtomicIO.moveAtomicOrFallback(tmp, dest, replace = true)
            } else {
                AtomicIO.moveNoReplace(tmp, dest)
            }
        } catch (t: Throwable) {
            runCatching { Files.deleteIfExists(tmp) }
            throw t
        }
    }
}
