package org.openfilemanager.core

import org.apache.commons.compress.archivers.ArchiveEntry
import org.apache.commons.compress.archivers.ArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.UUID

fun interface EntryFilter {
    fun matches(entryName: String): Boolean

    companion object {
        val ALL: EntryFilter = EntryFilter { true }

        fun only(selected: Set<String>): EntryFilter = EntryFilter { name ->
            val clean = normalizeSelectedName(name)
            selected.any { sel ->
                val s = normalizeSelectedName(sel)
                clean == s || clean.startsWith("$s/")
            }
        }

        private fun normalizeSelectedName(name: String): String =
            name.replace('\\', '/').trimEnd('/')
    }
}

class UnsafeEntryException(message: String) : IOException(message)

class ArchiveLimitException(message: String) : IOException(message)

data class ExtractLimits(
    val maxEntries: Int = 100_000,
    val maxRatio: Long = 200,
    val maxTotalBytes: Long = Long.MAX_VALUE,
    val maxDepth: Int = 64,
    val xzMemoryLimitKb: Int = 256 * 1024,
    val ratioSlackBytes: Long = 1L shl 20,
    val maxTotalRatio: Long = maxRatio
) {
    companion object {
        fun relaxed(maxTotalBytes: Long): ExtractLimits = ExtractLimits(
            maxTotalBytes = maxTotalBytes,
            maxRatio = 2000,
            maxTotalRatio = 2000,
            ratioSlackBytes = 64L * 1024 * 1024
        )
    }
}

internal object RatioGuard {

    fun saturatedAdd(a: Long, b: Long): Long {
        if (a <= 0L) return b.coerceAtLeast(0L)
        if (b <= 0L) return a
        return if (b > Long.MAX_VALUE - a) Long.MAX_VALUE else a + b
    }

    fun saturatedMul(a: Long, b: Long): Long {
        val x = a.coerceAtLeast(0L)
        val y = b.coerceAtLeast(0L)
        if (x == 0L || y == 0L) return 0L
        return if (x > Long.MAX_VALUE / y) Long.MAX_VALUE else x * y
    }

    fun allowedBytes(compressed: Long, maxRatio: Long, slack: Long): Long =
        saturatedAdd(slack.coerceAtLeast(0L), saturatedMul(compressed, maxRatio))

    fun exceeds(written: Long, compressed: Long, maxRatio: Long, slack: Long): Boolean =
        written > allowedBytes(compressed, maxRatio, slack)
}

data class ExtractReport(
    val finalPath: Path,
    val entries: Int,
    val bytes: Long,
    val skipped: List<String>,
    val written: Int = 0
)

object SafeResolve {
    private val WIN_DRIVE = Regex("^[A-Za-z]:")

    fun resolve(root: Path, entryName: String, maxDepth: Int = 64): Path {
        if (entryName.isEmpty() || '\u0000' in entryName) throw UnsafeEntryException("bad entry name")
        val clean = entryName.replace('\\', '/')
        if (clean.startsWith("/") || WIN_DRIVE.containsMatchIn(clean)) throw UnsafeEntryException("absolute path: $entryName")
        val parts = clean.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty()) throw UnsafeEntryException("empty path: $entryName")
        if (parts.any { it == ".." }) throw UnsafeEntryException("path traversal: $entryName")
        if (parts.size > maxDepth) throw UnsafeEntryException("path too deep: $entryName")
        parts.forEach { part ->
            NameRules.problem(part, strictFat = false)?.let { throw UnsafeEntryException("invalid component ($it): $entryName") }
        }
        val base = root.normalize()
        var target = base
        for (part in parts) target = target.resolve(part)
        val normalized = target.normalize()
        if (normalized == base || !normalized.startsWith(base)) throw UnsafeEntryException("Zip Slip: $entryName")
        return normalized
    }

    fun isRootMarker(entryName: String): Boolean {
        if ('\u0000' in entryName) return false
        val clean = entryName.replace('\\', '/')
        if (clean.startsWith("/") || WIN_DRIVE.containsMatchIn(clean)) return false
        return clean.split('/').all { it.isEmpty() || it == "." }
    }
}

class ArchiveExtractor(
    private val limits: ExtractLimits = ExtractLimits(),
    private val charset: Charset = Charsets.UTF_8
) {
    companion object {
        private const val READ_AHEAD_ALLOWANCE_BYTES = 64L * 1024
    }
    private fun probeCaseSensitive(dir: Path): Boolean {
        val base = ".fm-case-probe-" + UUID.randomUUID().toString().take(8)
        val a = dir.resolve(base)
        val b = dir.resolve(base.uppercase(java.util.Locale.ROOT))
        return try {
            Files.createFile(a)
            try {
                Files.createFile(b)
                true
            } catch (e: FileAlreadyExistsException) {
                false
            }
        } catch (e: IOException) {
            false
        } finally {
            runCatching { Files.deleteIfExists(a) }
            runCatching { Files.deleteIfExists(b) }
        }
    }

    fun extract(
        archive: Path,
        destinationDir: Path,
        onProgress: (entries: Int, bytes: Long) -> Unit = { _, _ -> },
        checkCancelled: () -> Unit = {},
        filter: EntryFilter = EntryFilter.ALL,
        finalNameOverride: String? = null,
        onEntryWritten: (String) -> Unit = {},
        placeSelectedDirectly: Collection<String>? = null
    ): ExtractReport {
        val kind = ArchiveFormat.detect(archive)
        val archiveName = archive.fileName.toString()
        val isSingleFile = kind == ArchiveFormat.Kind.GZ || kind == ArchiveFormat.Kind.XZ
        val naturalName = if (isSingleFile) ArchiveFormat.singleFileName(archiveName) else ArchiveFormat.folderName(archiveName)
        val direct = placeSelectedDirectly != null && !isSingleFile
        val finalName = finalNameOverride ?: naturalName
        if (!direct) NameRules.problem(finalName, strictFat = false)?.let { throw UnsafeEntryException("invalid output name ($it): $finalName") }
        val finalPath = if (direct) destinationDir else destinationDir.resolve(finalName)
        if (!direct && Files.exists(finalPath, LinkOption.NOFOLLOW_LINKS)) throw FileAlreadyExistsException(finalPath.toString())

        Files.createDirectories(destinationDir)
        val tmp = destinationDir.resolve(".fm-extract-" + UUID.randomUUID().toString().take(8))
        Files.createDirectory(tmp)
        try {
            val root = tmp.toRealPath()
            val archiveBytes = runCatching { Files.size(archive) }.getOrDefault(0L)
            val session = Session(root, probeCaseSensitive(tmp), onProgress, checkCancelled, filter, onEntryWritten, archiveBytes)
            Files.newInputStream(archive).use { fileStream ->
                val counting = CountingInputStream(fileStream)
                session.counting = counting
                val raw = BufferedInputStream(counting, 64 * 1024)
                when (kind) {
                    ArchiveFormat.Kind.ZIP -> extractZipCentral(archive, session, raw)
                    ArchiveFormat.Kind.TAR -> TarArchiveInputStream(raw, charset.name()).use { tar ->
                        session.copyEntries(tar) { tar.nextEntry }
                    }
                    ArchiveFormat.Kind.TAR_GZ -> TarArchiveInputStream(gzStream(raw), charset.name()).use { tar ->
                        session.copyEntries(tar) { tar.nextEntry }
                    }
                    ArchiveFormat.Kind.TAR_XZ -> TarArchiveInputStream(
                        xzStream(raw, limits.xzMemoryLimitKb),
                        charset.name()
                    ).use { tar -> session.copyEntries(tar) { tar.nextEntry } }
                    ArchiveFormat.Kind.GZ -> gzStream(raw).use { session.copySingle(it, finalName) }
                    ArchiveFormat.Kind.XZ -> xzStream(raw, limits.xzMemoryLimitKb).use { session.copySingle(it, finalName) }
                }
            }
            AtomicIO.fsyncTree(tmp)
            if (direct) {
                placeDirectly(root, destinationDir, placeSelectedDirectly!!)
            } else if (isSingleFile) {
                AtomicIO.moveNoReplace(root.resolve(finalName), finalPath)
            } else if (filter === EntryFilter.ALL) {
                AtomicIO.moveNoReplace(unwrapRoot(tmp, naturalName), finalPath)
            } else {
                AtomicIO.moveNoReplace(tmp, finalPath)
            }
            return ExtractReport(finalPath, session.entries, session.total, session.skipped.toList(), session.written)
        } finally {
            runCatching { AtomicIO.deleteTree(tmp) }
        }
    }

    private fun extractZipCentral(archive: Path, session: Session, raw: InputStream) {
        when (val verdict = ZipCentralDirectoryCheck.check(archive, limits.maxEntries)) {
            is ZipCentralDirectoryCheck.Verdict.OverLimit ->
                throw ArchiveLimitException("too many entries (> ${limits.maxEntries})")
            is ZipCentralDirectoryCheck.Verdict.CentralDirectoryTooLarge ->
                throw ArchiveLimitException("central directory exceeds ${verdict.cap} bytes")
            is ZipCentralDirectoryCheck.Verdict.Inconsistent ->
                throw IOException("zip ${verdict.problem}")
            is ZipCentralDirectoryCheck.Verdict.Unreadable ->
                throw IOException("unreadable zip: ${verdict.reason}")
            else -> {}
        }
        org.apache.commons.compress.archivers.zip.ZipFile.builder()
            .setPath(archive)
            .setCharset(charset)
            .setUseUnicodeExtraFields(true)
            .get().use { zip ->
                val entriesList = zip.entries.asSequence().toList()
                val needsStreaming = entriesList.any { entry ->
                    !entry.isDirectory &&
                        !SafeResolve.isRootMarker(entry.name) &&
                        !session.isLinkOrSpecial(entry) &&
                        session.filter.matches(entry.name) &&
                        zip.canReadEntryData(entry) &&
                        entry.compressedSize <= 0L &&
                        // A stored empty file (size 0, compressed 0) has fully known sizes in the
                        // central directory; it must not downgrade the whole archive to streaming.
                        entry.size != 0L
                }
                if (needsStreaming) {
                    extractZipStreaming(raw, session)
                    return
                }
                for (entry in entriesList) {
                    session.checkCancelled()
                    if (++session.entries > limits.maxEntries) throw ArchiveLimitException("too many entries (> ${limits.maxEntries})")
                    if (SafeResolve.isRootMarker(entry.name)) continue
                    val selected = session.filter.matches(entry.name)
                    if (session.isLinkOrSpecial(entry)) {
                        if (selected) session.skipped += entry.name
                        continue
                    }
                    if (!selected) continue
                    val target = SafeResolve.resolve(session.root, entry.name, limits.maxDepth)
                    if (entry.isDirectory) {
                        Files.createDirectories(target)
                        continue
                    }
                    session.checkDuplicate(entry.name, target)
                    if (!zip.canReadEntryData(entry)) {
                        session.skipped += entry.name
                        continue
                    }
                    target.parent?.let { Files.createDirectories(it) }
                    zip.getInputStream(entry).use { input ->
                        session.writeFile(
                            input, target,
                            expectedSize = entry.size, expectedCrc = entry.crc,
                            knownCompressedSize = entry.compressedSize
                        )
                    }
                    session.written++
                    session.onProgress(session.written, session.total)
                    session.onEntryWritten(entry.name)
                }
            }
    }

    private fun extractZipStreaming(raw: InputStream, session: Session) {
        org.apache.commons.compress.archivers.zip.ZipArchiveInputStream(raw, charset.name(), true).use { zipIn ->
            while (true) {
                session.checkCancelled()
                val entry = zipIn.nextEntry ?: break
                if (++session.entries > limits.maxEntries) throw ArchiveLimitException("too many entries (> ${limits.maxEntries})")
                if (SafeResolve.isRootMarker(entry.name)) continue
                val selected = session.filter.matches(entry.name)
                if (session.isLinkOrSpecial(entry)) {
                    if (selected) session.skipped += entry.name
                    continue
                }
                if (!selected) continue
                val target = SafeResolve.resolve(session.root, entry.name, limits.maxDepth)
                if (entry.isDirectory) {
                    Files.createDirectories(target)
                    continue
                }
                session.checkDuplicate(entry.name, target)
                if (!zipIn.canReadEntryData(entry)) {
                    session.skipped += entry.name
                    continue
                }
                target.parent?.let { Files.createDirectories(it) }
                val startCompressed = zipIn.compressedCount
                session.writeFile(
                    zipIn, target,
                    expectedSize = -1L, expectedCrc = -1L,
                    compressedBasis = { zipIn.compressedCount - startCompressed }
                )
                session.written++
                session.onProgress(session.written, session.total)
                session.onEntryWritten(entry.name)
            }
        }
    }

    private fun gzStream(raw: InputStream): InputStream =
        GzipCompressorInputStream.builder()
            .setInputStream(raw)
            .setDecompressConcatenated(true)
            .get()

    private fun xzStream(raw: InputStream, memoryLimitKb: Int): InputStream =
        XZCompressorInputStream.builder()
            .setInputStream(raw)
            .setDecompressConcatenated(true)
            .setMemoryLimitKiB(memoryLimitKb)
            .get()

    private fun placeDirectly(root: Path, dest: Path, selected: Collection<String>) {
        val names = selected.map { it.replace('\\', '/').trim('/') }
            .filter { it.isNotEmpty() }.distinct().sortedBy { n -> n.count { it == '/' } }
        val moved = ArrayList<Pair<Path, Path>>()
        try {
            for (sel in names) {
                val src = root.resolve(sel).normalize()
                if (!src.startsWith(root)) continue
                if (!Files.exists(src, LinkOption.NOFOLLOW_LINKS)) continue
                val base = src.fileName.toString()
                val dot = base.lastIndexOf('.').takeIf { it > 0 && !Files.isDirectory(src, LinkOption.NOFOLLOW_LINKS) }
                val stem = if (dot != null) base.substring(0, dot) else base
                val ext = if (dot != null) base.substring(dot) else ""
                var name = base
                var i = 1
                while (i <= 100_000 && Files.exists(dest.resolve(name), LinkOption.NOFOLLOW_LINKS)) { name = "$stem ($i)$ext"; i++ }
                val target = dest.resolve(name)
                AtomicIO.moveNoReplace(src, target)
                moved.add(src to target)
            }
        } catch (t: Throwable) {
            for ((srcBack, target) in moved.asReversed()) {
                runCatching { AtomicIO.moveNoReplace(target, srcBack) }
            }
            throw t
        }
    }

    /**
     * Streaming single-root detection (P2, round 3): consumes the top-level
     * listing WITHOUT materializing it (the old Files.list().toList() built
     * the full array); all that matters is whether there is EXACTLY one
     * entry and what it is. Short-circuits at the second entry. The stream
     * is closed by use{} on every path.
     */
    private fun unwrapRoot(tmp: Path, finalName: String): Path {
        var only: Path? = null
        var count = 0
        java.nio.file.Files.newDirectoryStream(tmp).use { s ->
            val iter = s.iterator()
            while (iter.hasNext()) {
                val next = iter.next()
                count++
                if (count > 1) { only = null; break }
                only = next
            }
        }
        if (count != 1) return tmp
        val single = only ?: return tmp
        return if (Files.isDirectory(single) && single.fileName.toString().equals(finalName, ignoreCase = true)) single else tmp
    }

    private inner class Session(
        val root: Path,
        val caseSensitive: Boolean,
        val onProgress: (Int, Long) -> Unit,
        val checkCancelled: () -> Unit,
        val filter: EntryFilter,
        val onEntryWritten: (String) -> Unit,
        val archiveBytes: Long = 0L
    ) {
        var counting: CountingInputStream = CountingInputStream(java.io.ByteArrayInputStream(ByteArray(0)))
        var entries = 0
        var written = 0
        var total = 0L
        val skipped = ArrayList<String>()
        private val seen = HashSet<String>()
        private val buffer = ByteArray(64 * 1024)

        fun <E : ArchiveEntry> copyEntries(stream: ArchiveInputStream<E>, next: () -> ArchiveEntry?) {
            while (true) {
                checkCancelled()
                val entry = next() ?: break
                if (++entries > limits.maxEntries) throw ArchiveLimitException("too many entries (> ${limits.maxEntries})")
                if (SafeResolve.isRootMarker(entry.name)) continue
                val selected = filter.matches(entry.name)
                if (isLinkOrSpecial(entry)) {
                    if (selected) skipped += entry.name
                    continue
                }
                if (!selected) continue
                val target = SafeResolve.resolve(root, entry.name, limits.maxDepth)
                if (entry.isDirectory) {
                    Files.createDirectories(target)
                    continue
                }
                checkDuplicate(entry.name, target)
                if (!stream.canReadEntryData(entry)) {
                    skipped += "${entry.name} (unsupported or encrypted entry)"
                    continue
                }
                target.parent?.let { Files.createDirectories(it) }
                writeFile(stream, target)
                written++
                onProgress(written, total)
                onEntryWritten(entry.name)
            }
        }

        fun checkDuplicate(entryName: String, target: Path) {
            val rel = root.relativize(target).toString()
            if (!seen.add(if (caseSensitive) rel else rel.lowercase(java.util.Locale.ROOT))) {
                throw UnsafeEntryException("duplicate entry: $entryName")
            }
        }

        fun copySingle(input: InputStream, name: String) {
            entries = 1
            writeFile(input, root.resolve(name))
            written = 1
            onProgress(written, total)
            onEntryWritten(name)
        }

        private fun writeFile(input: InputStream, target: Path) {
            writeFile(input, target, expectedSize = -1L, expectedCrc = -1L)
        }

        fun writeFile(
            input: InputStream,
            target: Path,
            expectedSize: Long,
            expectedCrc: Long,
            knownCompressedSize: Long? = null,
            compressedBasis: (() -> Long)? = null
        ) {
            val known = knownCompressedSize?.takeIf { it > 0L }
            if (expectedSize > 0L && known != null &&
                RatioGuard.exceeds(expectedSize, known, limits.maxRatio, limits.ratioSlackBytes)
            ) {
                throw ArchiveLimitException(
                    "declared size $expectedSize exceeds ratio limit (compressed $known) for ${target.fileName}"
                )
            }
            val startRaw = counting.count
            var written = 0L
            val crc = if (expectedCrc >= 0) java.util.zip.CRC32() else null
            Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { out ->
                while (true) {
                    checkCancelled()
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n == 0) continue
                    if (n.toLong() > limits.maxTotalBytes - total) {
                        throw ArchiveLimitException("total size limit exceeded")
                    }
                    out.write(buffer, 0, n)
                    crc?.update(buffer, 0, n)
                    written += n
                    total += n
                    val basis = when {
                        known != null -> known
                        compressedBasis != null -> compressedBasis().coerceAtLeast(0L)
                        else -> RatioGuard.saturatedAdd(
                            (counting.count - startRaw).coerceAtLeast(0L),
                            READ_AHEAD_ALLOWANCE_BYTES
                        )
                    }
                    if (RatioGuard.exceeds(written, basis, limits.maxRatio, limits.ratioSlackBytes)) {
                        throw ArchiveLimitException("compression ratio limit exceeded: ${target.fileName}")
                    }
                    if (archiveBytes > 0L &&
                        RatioGuard.exceeds(total, archiveBytes, limits.maxTotalRatio, limits.ratioSlackBytes)
                    ) {
                        throw ArchiveLimitException("cumulative compression ratio limit exceeded")
                    }
                }
            }
            if (expectedSize >= 0 && written != expectedSize) {
                throw IOException("size mismatch for ${target.fileName}: expected $expectedSize, got $written")
            }
            if (crc != null && expectedCrc >= 0 && crc.value != expectedCrc) {
                throw IOException("CRC32 mismatch for ${target.fileName}")
            }
        }

        fun isLinkOrSpecial(entry: ArchiveEntry): Boolean = when (entry) {
            is TarArchiveEntry -> entry.isSymbolicLink || entry.isLink ||
                entry.isCharacterDevice || entry.isBlockDevice || entry.isFIFO
            is ZipArchiveEntry -> entry.isUnixSymlink
            else -> false
        }
    }

    internal class CountingInputStream(source: InputStream) : FilterInputStream(source) {
        var count = 0L
            private set

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) count = RatioGuard.saturatedAdd(count, 1L)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) count = RatioGuard.saturatedAdd(count, n.toLong())
            return n
        }

        override fun skip(n: Long): Long {
            val s = super.skip(n)
            if (s > 0) count = RatioGuard.saturatedAdd(count, s)
            return s
        }
    }
}
