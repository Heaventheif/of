package org.openfilemanager.core

import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.ArrayList

sealed interface SplitZipCheck {
    data object NotSplit : SplitZipCheck

    data class Split(val parts: List<Path>) : SplitZipCheck

    data class Incomplete(val missing: List<String>) : SplitZipCheck

    data class Invalid(val reason: String) : SplitZipCheck
}

object SplitZip {
    private val SPANNING_MARKER = byteArrayOf(0x50, 0x4B, 0x07, 0x08)
    private val LOCAL_SIG = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

    fun check(zip: Path): SplitZipCheck {
        val name = zip.fileName.toString()
        val stem = name.substringBeforeLast('.', "")
        if (stem.isEmpty()) return SplitZipCheck.NotSplit
        val parent = zip.parent ?: return SplitZipCheck.NotSplit

        // Cheap reject for ordinary archives: no first part means no split set.
        if (!Files.exists(parent.resolve(zName(stem, 1)), LinkOption.NOFOLLOW_LINKS) &&
            !Files.exists(parent.resolve(altName(stem, 1)), LinkOption.NOFOLLOW_LINKS)
        ) return SplitZipCheck.NotSplit

        var maxZ = 0
        for (i in 1..999) {
            if (Files.exists(parent.resolve(zName(stem, i)), LinkOption.NOFOLLOW_LINKS)) maxZ = i
        }
        var maxAlt = 0
        for (i in 1..999) {
            if (Files.exists(parent.resolve(altName(stem, i)), LinkOption.NOFOLLOW_LINKS)) maxAlt = i
        }
        if (maxZ == 0 && maxAlt == 0) return SplitZipCheck.NotSplit
        if (maxZ > 0 && maxAlt > 0) {
            return SplitZipCheck.Invalid("mixed split part naming (.z01 and .001)")
        }

        val parts = ArrayList<Path>()
        val missing = ArrayList<String>()
        for (i in 1..maxZ) {
            val part = parent.resolve(zName(stem, i))
            if (Files.exists(part, LinkOption.NOFOLLOW_LINKS)) parts.add(part)
            else missing.add(part.fileName.toString())
        }
        for (i in 1..maxAlt) {
            val part = parent.resolve(altName(stem, i))
            if (Files.exists(part, LinkOption.NOFOLLOW_LINKS)) parts.add(part)
            else missing.add(part.fileName.toString())
        }
        if (missing.isNotEmpty()) return SplitZipCheck.Incomplete(missing)
        val ordered = parts.sortedBy { partIndex(it) }
        if (ordered.isEmpty()) return SplitZipCheck.NotSplit
        for (part in ordered + listOf(zip)) {
            if (!Files.isRegularFile(part, LinkOption.NOFOLLOW_LINKS)) {
                return SplitZipCheck.Invalid("part is not a regular file: ${part.fileName}")
            }
        }
        if (!startsWithZipStructure(ordered.first())) {
            return SplitZipCheck.Invalid("first part does not start a ZIP archive: ${ordered.first().fileName}")
        }
        return SplitZipCheck.Split(ordered + listOf(zip))
    }

    private fun startsWithZipStructure(firstPart: Path): Boolean = try {
        java.io.FileInputStream(firstPart.toFile()).use { input ->
            val head = ByteArray(4)
            var read = 0
            while (read < 4) {
                val n = input.read(head, read, 4 - read)
                if (n < 0) break
                read += n
            }
            when (read) {
                4 -> head.contentEquals(SPANNING_MARKER) || head.contentEquals(LOCAL_SIG)
                else -> false
            }
        }
    } catch (e: IOException) {
        false
    }

    private fun zName(stem: String, index: Int) = "$stem.z" + index.toString().padStart(2, '0')

    private fun altName(stem: String, index: Int) = "$stem." + index.toString().padStart(3, '0')

    private fun partIndex(part: Path): Int {
        val name = part.fileName.toString()
        val zMatch = Regex("\\.z(\\d{2,3})$").find(name)
        if (zMatch != null) return zMatch.groupValues[1].toInt()
        val dotMatch = Regex("\\.(\\d{3})$").find(name)
        if (dotMatch != null) return dotMatch.groupValues[1].toInt()
        return Int.MAX_VALUE
    }

    // The optional extraction-policy flags mirror ArchiveExtractor.extract; the
    // public API keeps them as parameters so callers can forward their policy.
    @Suppress("LongParameterList")
    fun extract(
        zip: Path,
        destinationDir: Path,
        limits: ExtractLimits,
        charset: java.nio.charset.Charset = Charsets.UTF_8,
        onProgress: (entries: Int, bytes: Long) -> Unit = { _, _ -> },
        checkCancelled: () -> Unit = {},
        filter: EntryFilter = EntryFilter.ALL,
        finalNameOverride: String? = null,
        placeSelectedDirectly: Collection<String>? = null,
        conflictPolicy: ConflictPolicy = ConflictPolicy.KEEP_BOTH,
        placeConflictResolver: ConflictResolver? = null,
        replaceBackups: ReplaceBackupStore? = null,
        replaceOpId: String = ""
    ): ExtractReport {
        val split = check(zip)
        if (split !is SplitZipCheck.Split) {
            val reason = if (split is SplitZipCheck.Invalid) split.reason else split.toString()
            throw IOException(OpMessage.SplitCorrupt(reason).encode())
        }
        val parts = split.parts
        var combinedSize = 0L
        for (part in parts) combinedSize = RatioGuard.saturatedAdd(combinedSize, sizeOf(part))
        val usable = usableSpaceOfNearestExisting(destinationDir)
        if (combinedSize > limits.maxTotalBytes || (usable > 0L && combinedSize > usable)) {
            throw ArchiveLimitException(OpMessage.SplitTooLarge.encode())
        }

        val staging = destinationDir.resolve(".fm-merge-" + System.nanoTime())
        val merged = staging.resolve(zip.fileName.toString())
        try {
            Files.createDirectories(staging)
            Files.newOutputStream(merged).use { out -> mergeParts(parts, out, checkCancelled) }
            return ArchiveExtractor(limits, charset, replaceBackups, replaceOpId).extract(
                merged, destinationDir, onProgress, checkCancelled, filter,
                finalNameOverride = finalNameOverride,
                placeSelectedDirectly = placeSelectedDirectly,
                conflictPolicy = conflictPolicy,
                placeConflictResolver = placeConflictResolver
            )
        } finally {
            runCatching { AtomicIO.deleteTree(staging) }
        }
    }

    /**
     * Free space of [dir] or, when it does not exist yet, of its nearest
     * existing ancestor. Direct `File.usableSpace` on a missing path is 0 and
     * would silently skip the split-size guard.
     */
    internal fun usableSpaceOfNearestExisting(dir: Path): Long {
        var current: Path? = dir.toAbsolutePath().normalize()
        while (current != null && !Files.exists(current)) current = current.parent
        val existing = current ?: return 0L
        return runCatching { existing.toFile().usableSpace }.getOrDefault(0L)
    }

    private fun mergeParts(parts: List<Path>, out: OutputStream, checkCancelled: () -> Unit) {
        val buffer = ByteArray(64 * 1024)
        for ((index, part) in parts.withIndex()) {
            checkCancelled()
            Files.newInputStream(part).use { input ->
                if (index == 0) {
                    val head = ByteArray(4)
                    var read = 0
                    while (read < 4) {
                        val n = input.read(head, read, 4 - read)
                        if (n < 0) break
                        read += n
                    }
                    if (read in 1..3 || (read == 4 && !head.contentEquals(SPANNING_MARKER))) {
                        out.write(head, 0, read)
                    }
                }
                while (true) {
                    checkCancelled()
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
            }
        }
    }

    private fun sizeOf(part: Path): Long =
        tryOrNull { Files.readAttributes(part, java.nio.file.attribute.BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS).size() }
            ?: throw IOException(OpMessage.PartReadFailed(part.fileName.toString()).encode())
}
