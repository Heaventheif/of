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

class ArchiveLimitException(
    message: String,
    reason: Reason = Reason.of(message)
) : IOException(message) {

    /**
     * Typed classification of the limit that was hit. Derived from the message
     * when not passed explicitly, so old serialized/raw messages (which must
     * keep parsing byte-for-byte) still map to a best-effort reason, defaulting
     * to OTHER.
     */
    enum class Reason {
        TOO_MANY_ENTRIES,
        CENTRAL_DIRECTORY_TOO_LARGE,
        RATIO_EXCEEDED,
        TOTAL_SIZE_EXCEEDED,
        UNREADABLE_SPACE,
        OTHER;

        companion object {
            fun of(message: String?): Reason = when {
                message == null -> OTHER
                message.startsWith("too many entries") -> TOO_MANY_ENTRIES
                message.startsWith("central directory exceeds") -> CENTRAL_DIRECTORY_TOO_LARGE
                message.startsWith("declared size") -> RATIO_EXCEEDED
                message.startsWith("compression ratio limit exceeded") -> RATIO_EXCEEDED
                message.startsWith("cumulative compression ratio limit exceeded") -> RATIO_EXCEEDED
                message.startsWith("total size limit exceeded") -> TOTAL_SIZE_EXCEEDED
                // SplitZip throws with this typed token; map it to the same
                // size-limit reason so ArchiveCoordinator surfaces a specific
                // message instead of a generic failure.
                message.startsWith("SPLIT_TOO_LARGE") -> TOTAL_SIZE_EXCEEDED
                else -> OTHER
            }
        }
    }

    val reason: Reason = reason
}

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

/**
 * The compressed-size basis for the per-entry ratio guard. The guard is
 * bounded by BOTH the declared (central-directory) compressed size and the
 * compressed bytes ACTUALLY consumed from the archive channel: a forged
 * (inflated) declared compressedSize must not loosen the guard. When neither
 * is known, falls back to raw bytes read plus the read-ahead allowance.
 * Internal top-level so the decision is unit-testable on the JVM.
 */
internal fun guardBasis(
    knownCompressedSize: Long?,
    actualCompressed: Long?,
    fallbackRaw: Long = 0L,
    readAheadAllowance: Long = ArchiveExtractor.READ_AHEAD_ALLOWANCE_BYTES
): Long = when {
    knownCompressedSize != null && actualCompressed != null ->
        minOf(knownCompressedSize, actualCompressed.coerceAtLeast(0L))
    knownCompressedSize != null -> knownCompressedSize
    actualCompressed != null -> actualCompressed.coerceAtLeast(0L)
    else -> RatioGuard.saturatedAdd(fallbackRaw, readAheadAllowance)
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
    val written: Int = 0,
    /** Explicit outcome classification; see [ExtractDisposition]. */
    val disposition: ExtractDisposition = ExtractDisposition.WRITTEN
)

/**
 * Explicit extraction outcome, replacing success guesses from `finalPath`
 * or counters alone.
 *
 *  - [WRITTEN]: at least one file payload was genuinely written.
 *  - [DIRECTORIES_ONLY]: the archive held directory entries and no file
 *    payloads, and the intended directory structure was actually created
 *    (distinct from an empty archive).
 *  - [EMPTY_ARCHIVE]: the archive contained zero entries at all.
 *  - [ALL_FILTERED]: entries existed (or the single file of a `.gz`/`.xz`
 *    was excluded by the filter) but nothing was written and no intended
 *    output exists.
 *  - [ALL_SKIPPED]: every candidate entry was skipped (conflicts,
 *    symlinks, encryption) — nothing written, no intended output.
 *  - [FAILED]: extraction failed; `finalPath` carries no success meaning.
 */
enum class ExtractDisposition { WRITTEN, DIRECTORIES_ONLY, EMPTY_ARCHIVE, ALL_FILTERED, ALL_SKIPPED, FAILED }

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

private fun isEmptyDirectory(dir: Path): Boolean =
    Files.newDirectoryStream(dir).use { !it.iterator().hasNext() }

/** Entry names under [src], captured before it is moved away. */
private fun entryNamesOf(root: Path, src: Path): List<String> {
    if (!Files.isDirectory(src, LinkOption.NOFOLLOW_LINKS)) {
        return listOf(root.relativize(src).toString().replace(java.io.File.separatorChar, '/'))
    }
    return Files.walk(src).use { stream ->
        stream.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }
            .map { root.relativize(it).toString().replace(java.io.File.separatorChar, '/') }
            .toList()
    }
}

private fun uniqueTarget(dest: Path, base: String, dot: Int?): Path =
    dest.resolve(
        NameRules.uniqueName(base, stripExtension = dot != null) { candidate ->
            Files.exists(dest.resolve(candidate), LinkOption.NOFOLLOW_LINKS)
        }
    )

class ArchiveExtractor(
    private val limits: ExtractLimits = ExtractLimits(),
    private val charset: Charset = Charsets.UTF_8,
    /** When set, direct-placement REPLACE backups are registered so recovery can restore them. */
    private val replaceBackups: ReplaceBackupStore? = null,
    private val replaceOpId: String = ""
) {
    companion object {
        internal const val READ_AHEAD_ALLOWANCE_BYTES = 64L * 1024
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

    @Suppress("CyclomaticComplexMethod", "LongParameterList", "LongMethod")
    fun extract(
        archive: Path,
        destinationDir: Path,
        onProgress: (entries: Int, bytes: Long) -> Unit = { _, _ -> },
        checkCancelled: () -> Unit = {},
        filter: EntryFilter = EntryFilter.ALL,
        finalNameOverride: String? = null,
        onEntryWritten: (String) -> Unit = {},
        placeSelectedDirectly: Collection<String>? = null,
        conflictPolicy: ConflictPolicy = ConflictPolicy.KEEP_BOTH,
        placeConflictResolver: ConflictResolver? = null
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
            session.deferWritten = direct
            val singleSelected = !isSingleFile || filter.matches(finalName)
            Files.newInputStream(archive).use { fileStream ->
                val counting = CountingInputStream(fileStream)
                session.counting = counting
                val raw = BufferedInputStream(counting, 64 * 1024)
                extractByKind(kind, archive, session, raw, SingleFileChoice(singleSelected, finalName))
            }
            AtomicIO.fsyncTree(tmp)
            // Only an actually-produced output justifies claiming finalPath;
            // with nothing written and no directories created the temp dir
            // stays empty and is deleted below, leaving finalPath unclaimed
            // so a coordinator's backup restore can still succeed.
            val hasOutput = session.written > 0 || session.dirsCreated
            var directDirsPlaced = false
            if (direct) {
                directDirsPlaced = placeDirectly(
                    root, destinationDir, placeSelectedDirectly!!, session, conflictPolicy, placeConflictResolver
                )
            } else if (isSingleFile) {
                if (singleSelected) AtomicIO.moveNoReplace(root.resolve(finalName), finalPath)
            } else if (hasOutput) {
                if (filter === EntryFilter.ALL) {
                    AtomicIO.moveNoReplace(unwrapRoot(tmp, naturalName), finalPath)
                } else {
                    AtomicIO.moveNoReplace(tmp, finalPath)
                }
            }
            return ExtractReport(
                finalPath, session.entries, session.total, session.skipped.toList(), session.written,
                classifyDisposition(
                ExtractFacts(
                    written = session.written,
                    entries = session.entries,
                    dirsCreated = session.dirsCreated,
                    filteredOnly = session.filteredOnly,
                    skipped = session.skipped,
                    singleSelected = singleSelected,
                    dirsPlaced = if (direct) directDirsPlaced else session.dirsCreated
                ),
                finalPath
            )
            )
        } finally {
            runCatching { AtomicIO.deleteTree(tmp) }
        }
    }

    /** Per-extract constants the format dispatch needs. */
    private class SingleFileChoice(val singleSelected: Boolean, val finalName: String)

    /** Format dispatch of the archive stream into the session. */
    private fun extractByKind(
        kind: ArchiveFormat.Kind,
        archive: Path,
        session: Session,
        raw: InputStream,
        single: SingleFileChoice
    ) {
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
            ArchiveFormat.Kind.GZ -> gzStream(raw).use {
                // The single payload always counts as the one entry of
                // the archive, selected or not: an excluded payload is
                // ALL_FILTERED, never EMPTY_ARCHIVE.
                session.entries = 1
                if (single.singleSelected) session.copySingle(it, single.finalName) else session.markFiltered()
            }
            ArchiveFormat.Kind.XZ -> xzStream(raw, limits.xzMemoryLimitKb).use {
                session.entries = 1
                if (single.singleSelected) session.copySingle(it, single.finalName) else session.markFiltered()
            }
        }
    }

    /**
     * Classifies the outcome from what genuinely happened: written payloads,
     * created directories, entry count, skips and the filter. Computed only
     * AFTER the intended output exists (or provably never will), so
     * `Files.exists` answers for the real final path.
     */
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
        // The archive is opened through a counting channel so that the ratio
        // guard can be bounded by the ACTUAL compressed bytes consumed per
        // entry, not only by the (untrusted) central-directory sizes. The
        // channel is use{}-wrapped so it is closed even when ZipFile's
        // builder/get() itself fails.
        CountingSeekableByteChannel(Files.newByteChannel(archive, StandardOpenOption.READ)).use { channel ->
            org.apache.commons.compress.archivers.zip.ZipFile.builder()
                .setSeekableByteChannel(channel)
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
                        if (!selected) {
                            // Remember that the filter (not a conflict) excluded the
                            // entry; distinguishes ALL_FILTERED from ALL_SKIPPED.
                            session.filteredOnly = true
                            continue
                        }
                        val target = SafeResolve.resolve(session.root, entry.name, limits.maxDepth)
                        if (entry.isDirectory) {
                            Files.createDirectories(target)
                            session.registerDirectory(target)
                            session.dirsCreated = true
                            continue
                        }
                        session.checkDuplicate(entry.name, target)
                        if (!zip.canReadEntryData(entry)) {
                            session.skipped += entry.name
                            continue
                        }
                        target.parent?.let { Files.createDirectories(it) }
                        val startCompressed = channel.count
                        zip.getInputStream(entry).use { input ->
                            session.writeFile(
                                input, target,
                                expectedSize = entry.size, expectedCrc = entry.crc,
                                knownCompressedSize = entry.compressedSize,
                                compressedBasis = { channel.count - startCompressed }
                            )
                        }
                        if (!session.deferWritten) session.markWritten(entry.name)
                    }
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
                if (!selected) {
                    // Remember that the filter (not a conflict) excluded the
                    // entry; distinguishes ALL_FILTERED from ALL_SKIPPED.
                    session.filteredOnly = true
                    continue
                }
                val target = SafeResolve.resolve(session.root, entry.name, limits.maxDepth)
                if (entry.isDirectory) {
                    Files.createDirectories(target)
                    session.registerDirectory(target)
                    session.dirsCreated = true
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
                    expectedSize = if (entry.size >= 0L) entry.size else -1L,
                    expectedCrc = if (entry.crc >= 0L) entry.crc else -1L,
                    compressedBasis = { zipIn.compressedCount - startCompressed }
                )
                if (!session.deferWritten) session.markWritten(entry.name)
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

    @Suppress("NestedBlockDepth", "LongParameterList")
    private fun placeDirectly(
        root: Path,
        dest: Path,
        selected: Collection<String>,
        session: Session,
        policy: ConflictPolicy,
        resolver: ConflictResolver?
    ): Boolean {
        val names = selected.map { it.replace('\\', '/').trim('/') }
            .filter { it.isNotEmpty() }.distinct().sortedBy { n -> n.count { it == '/' } }
        // (new file, final target, replaced backup)
        val placed = ArrayList<Triple<Path, Path, Path?>>()
        val ctx = DirectPlacement(root, dest, session, policy, resolver, placed)
        try {
            for (sel in names) {
                // A stop request that arrives while items are being placed
                // must abort the placement; the rollback below undoes every
                // item placed so far.
                session.checkCancelled()
                placeOne(ctx, sel, replaceBackups, replaceOpId)
            }
        } catch (t: Throwable) {
            for ((srcBack, target, backup) in placed.asReversed()) {
                runCatching { AtomicIO.moveNoReplace(target, srcBack) }
                if (backup != null) {
                    val restored = runCatching {
                        AtomicIO.moveNoReplace(backup, target)
                        true
                    }.getOrDefault(false)
                    if (restored && replaceOpId.isNotEmpty()) {
                        replaceBackups?.let { store -> runCatching { store.remove(replaceOpId, backup) } }
                    }
                }
            }
            throw t
        }
        // Placement succeeded: replaced originals are deleted unless a backup
        // store registered them; registered backups stay for the recovery
        // reconciliation, which deletes them once the op is FINISHED.
        val registered = replaceBackups != null && replaceOpId.isNotEmpty()
        for ((_, _, backup) in placed) {
            if (backup != null && !registered) runCatching { AtomicIO.deleteTree(backup) }
        }
        return ctx.dirsPlaced
    }

    @Suppress("LongParameterList")
    private class DirectPlacement(
        val root: Path,
        val dest: Path,
        val session: Session,
        val policy: ConflictPolicy,
        val resolver: ConflictResolver?,
        val placed: MutableList<Triple<Path, Path, Path?>>,
        /** `"$sel/"` prefixes of entries that were skipped: descendants of a skipped directory must not be placed. */
        val skippedDirPrefixes: MutableSet<String> = HashSet(),
        /** True only when a real directory entry was placed in the destination. */
        var dirsPlaced: Boolean = false,
        /** Apply-to-all answer for file conflicts, when policy is ASK. */
        var cachedDecision: ConflictDecision? = null,
        /** Apply-to-all answer for folder conflicts, kept apart from files. */
        var cachedFolderDecision: ConflictDecision? = null
    )

    @Suppress("ReturnCount")
    private fun placeOne(
        ctx: DirectPlacement,
        sel: String,
        replaceBackups: ReplaceBackupStore?,
        replaceOpId: String
    ) {
        val src = ctx.root.resolve(sel).normalize()
        // `src == root` (e.g. a "." or empty-normalizing selection) would
        // try to move the whole staging directory into the destination.
        if (src == ctx.root || !src.startsWith(ctx.root) || !Files.exists(src, LinkOption.NOFOLLOW_LINKS)) return
        // A skipped directory keeps its whole subtree skipped: placing a
        // descendant of "dir" after "dir" itself was skipped would scatter
        // its children straight into the destination root.
        if (ctx.skippedDirPrefixes.any { sel.startsWith(it) }) {
            ctx.session.skipped += sel
            return
        }
        val base = src.fileName.toString()
        val isDir = Files.isDirectory(src, LinkOption.NOFOLLOW_LINKS)
        val natural = ctx.dest.resolve(base)
        val entryNames = entryNamesOf(ctx.root, src)
        if (!Files.exists(natural, LinkOption.NOFOLLOW_LINKS)) {
            AtomicIO.moveNoReplace(src, natural)
            markPlaced(ctx, src, natural, null, isDir, entryNames)
            return
        }
        when (effectivePlacePolicy(ctx, src, natural, isDir)) {
            ConflictPolicy.SKIP, ConflictPolicy.ASK -> skipPlacement(ctx, sel, isDir)
            ConflictPolicy.REPLACE -> {
                val backup = ctx.dest.resolve(".fm-replaced-${UUID.randomUUID()}")
                if (!replacePlaced(src, natural, backup, isDir, replaceBackups, replaceOpId)) {
                    skipPlacement(ctx, sel, isDir)
                    return
                }
                markPlaced(ctx, src, natural, backup, isDir, entryNames)
            }
            else -> {
                val dot = base.lastIndexOf('.').takeIf { it > 0 && !isDir }
                val target = uniqueTarget(ctx.dest, base, dot)
                AtomicIO.moveNoReplace(src, target)
                markPlaced(ctx, src, target, null, isDir, entryNames)
            }
        }
    }

    /**
     * Resolves the policy for one conflicting item. With policy ASK the
     * per-item resolver is asked (honoring an earlier apply-to-all answer);
     * with no resolver installed the old SKIP fallback applies, so callers
     * that never install a hook keep their previous behavior.
     */
    private fun effectivePlacePolicy(
        ctx: DirectPlacement,
        src: Path,
        natural: Path,
        isDir: Boolean
    ): ConflictPolicy {
        if (ctx.policy != ConflictPolicy.ASK) return ctx.policy
        val cached = if (isDir) ctx.cachedFolderDecision else ctx.cachedDecision
        return cached?.policy ?: askPlacePolicy(ctx, src, natural, isDir)
    }

    private fun askPlacePolicy(ctx: DirectPlacement, src: Path, natural: Path, isDir: Boolean): ConflictPolicy {
        // Direct placement cannot merge folder contents, so the request never
        // offers MERGE for these conflicts.
        val decision = ctx.resolver?.resolve(ConflictRequest(source = src, target = natural, isDirectory = isDir))
            ?: return ConflictPolicy.SKIP
        if (decision.applyToAll) {
            if (isDir) ctx.cachedFolderDecision = decision else ctx.cachedDecision = decision
        }
        return decision.policy
    }

    private fun skipPlacement(ctx: DirectPlacement, sel: String, isDir: Boolean) {
        ctx.session.skipped += sel
        if (isDir) ctx.skippedDirPrefixes.add("$sel/")
    }

    @Suppress("LongParameterList")
    private fun markPlaced(
        ctx: DirectPlacement,
        src: Path,
        target: Path,
        backup: Path?,
        isDir: Boolean,
        entryNames: List<String>
    ) {
        ctx.placed.add(Triple(src, target, backup))
        if (isDir) ctx.dirsPlaced = true
        entryNames.forEach { ctx.session.markWritten(it) }
    }

    @Suppress("ThrowsCount", "LongParameterList")
    private fun replacePlaced(
        src: Path,
        natural: Path,
        backup: Path,
        isDir: Boolean,
        replaceBackups: ReplaceBackupStore?,
        replaceOpId: String
    ): Boolean {
        if (!isDir && Files.isDirectory(natural, LinkOption.NOFOLLOW_LINKS) && !isEmptyDirectory(natural)) {
            return false
        }
        val store = replaceBackups?.takeIf { replaceOpId.isNotEmpty() }
        val backupId = store?.prepare(replaceOpId, natural, backup)
        try {
            AtomicIO.moveNoReplace(natural, backup)
        } catch (t: Throwable) {
            if (backupId != null) runCatching { store?.remove(replaceOpId, backup) }
            throw t
        }
        if (backupId != null) store?.markBackedUp(backupId)
        try {
            AtomicIO.moveAtomicOrFallback(src, natural, replace = true)
        } catch (t: Throwable) {
            val restored = runCatching {
                AtomicIO.moveNoReplace(backup, natural)
                true
            }.getOrDefault(false)
            if (restored) {
                if (backupId != null) runCatching { store?.remove(replaceOpId, backup) }
            } else {
                t.addSuppressed(IOException("Rollback failed; original content kept at: $backup"))
            }
            throw t
        }
        return true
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
        val matchesFinal = single.fileName.toString().equals(finalName, ignoreCase = true)
        return if (Files.isDirectory(single) && matchesFinal) single else tmp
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
        // Direct placement decides per entry whether it is really written, so
        // extraction must not report entries before that decision.
        var deferWritten = false
        // True when at least one directory entry from the archive was
        // actually created (distinguishes a directory-only archive from an
        // empty one and from filtered/skipped outcomes).
        var dirsCreated = false
        val skipped = ArrayList<String>()
        private val seenFiles = HashSet<String>()
        private val seenDirs = HashSet<String>()
        private val buffer = ByteArray(64 * 1024)

        fun markWritten(name: String) {
            written++
            onProgress(written, total)
            onEntryWritten(name)
        }

        /** Marks that the filter (not a conflict) excluded the only payload. */
        fun markFiltered() {
            filteredOnly = true
        }

        /** True when the only exclusion reason was the filter itself. */
        var filteredOnly = false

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
                if (!selected) {
                    // Remember that the filter (not a conflict) excluded a
                    // payload; distinguishes ALL_FILTERED from ALL_SKIPPED.
                    filteredOnly = true
                    continue
                }
                val target = SafeResolve.resolve(root, entry.name, limits.maxDepth)
                if (entry.isDirectory) {
                    Files.createDirectories(target)
                    registerDirectory(target)
                    dirsCreated = true
                    continue
                }
                checkDuplicate(entry.name, target)
                if (!stream.canReadEntryData(entry)) {
                    skipped += "${entry.name} (unsupported or encrypted entry)"
                    continue
                }
                target.parent?.let { Files.createDirectories(it) }
                writeFile(stream, target)
                if (!deferWritten) markWritten(entry.name)
            }
        }

        fun checkDuplicate(entryName: String, target: Path) {
            val rel = key(root.relativize(target).toString())
            if (rel in seenDirs || !seenFiles.add(rel)) {
                throw UnsafeEntryException("duplicate entry: $entryName")
            }
            val parts = rel.split('/')
            for (i in 1 until parts.size) {
                val ancestor = parts.take(i).joinToString("/")
                if (ancestor in seenFiles) {
                    throw UnsafeEntryException("duplicate entry (file/directory clash): $entryName")
                }
                seenDirs.add(ancestor)
            }
        }

        fun registerDirectory(target: Path) {
            val rel = key(root.relativize(target).toString())
            if (rel in seenFiles) throw UnsafeEntryException("duplicate entry (file/directory clash): $rel")
            seenDirs.add(rel)
        }

        private fun key(rel: String): String =
            if (caseSensitive) rel else rel.lowercase(java.util.Locale.ROOT)

        fun copySingle(input: InputStream, name: String) {
            entries = 1
            writeFile(input, root.resolve(name))
            markWritten(name)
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
                    val basis = guardBasis(
                        knownCompressedSize = known,
                        actualCompressed = compressedBasis?.invoke(),
                        fallbackRaw = (counting.count - startRaw).coerceAtLeast(0L)
                    )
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

    /** Counts bytes actually read from the underlying channel. */
    private class CountingSeekableByteChannel(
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

/**
 * Top-level outcome classification (pure, JVM-testable): written payloads
 * first, then empty archive, then the created directory structure, then
 * filter vs skip.
 */
internal fun classifyDisposition(facts: ExtractFacts, finalPath: Path): ExtractDisposition {
    val dirIntended = facts.dirsPlaced && Files.isDirectory(finalPath, LinkOption.NOFOLLOW_LINKS)
    return when {
        facts.written > 0 -> ExtractDisposition.WRITTEN
        facts.entries == 0 -> ExtractDisposition.EMPTY_ARCHIVE
        !facts.singleSelected && facts.filteredOnly -> ExtractDisposition.ALL_FILTERED
        dirIntended -> ExtractDisposition.DIRECTORIES_ONLY
        facts.filteredOnly && facts.skipped.isEmpty() -> ExtractDisposition.ALL_FILTERED
        facts.skipped.isNotEmpty() -> ExtractDisposition.ALL_SKIPPED
        else -> ExtractDisposition.ALL_FILTERED
    }
}

/** Per-extract counters the outcome classification needs. */
internal data class ExtractFacts(
    val written: Int,
    val entries: Int,
    val dirsCreated: Boolean = false,
    val filteredOnly: Boolean,
    val skipped: List<String>,
    val singleSelected: Boolean,
    /** True only when a directory actually exists in the destination. */
    val dirsPlaced: Boolean = dirsCreated
)
