package org.openfilemanager.app.platform
import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.system.Os
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import java.nio.file.AccessDeniedException
import java.nio.file.DirectoryIteratorException
import java.nio.file.DirectoryStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.app.R

data class StorageRoot(val path: Path, val label: String, val isRemovable: Boolean)

data class BrowserLocation(val path: Path)

data class FileEntry(
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val modified: Long,
    val path: Path
)

sealed interface ListingResult {
    data class Ok(val entries: List<FileEntry>, val truncated: Boolean = false) : ListingResult
    data object InvalidLocation : ListingResult
    data object PermissionDenied : ListingResult
    data object StorageUnavailable : ListingResult
    data class IoError(val cause: java.io.IOException?) : ListingResult
}

class StorageRepository(private val context: Context) {

    fun hasAllFilesAccess(): Boolean = Environment.isExternalStorageManager()

    fun roots(): List<StorageRoot> {
        if (!hasAllFilesAccess()) {
            val share = java.io.File(context.filesDir, "share")
            if (!share.exists()) share.mkdirs()
            return listOf(StorageRoot(share.toPath(), context.getString(R.string.storage_app_limited), false))
        }
        val volumes: List<StorageVolume> = runCatching {
            context.getSystemService(StorageManager::class.java)?.storageVolumes ?: emptyList()
        }.getOrDefault(emptyList())
        val result = volumes.mapNotNull { volume ->
            volume.directory?.let { dir ->
                StorageRoot(dir.toPath(), labelOf(volume), volume.isRemovable)
            }
        }
        return result.ifEmpty { listOf(primaryRoot()) }
    }

    private fun primaryRoot(): StorageRoot =
        StorageRoot(Environment.getExternalStorageDirectory().toPath(), context.getString(R.string.storage_internal), false)

    private fun labelOf(volume: StorageVolume): String =
        runCatching { volume.getDescription(context) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: context.getString(if (volume.isRemovable) R.string.storage_removable else R.string.storage_internal)

    suspend fun list(
        location: BrowserLocation,
        limit: Int = 0,
        order: Comparator<FileEntry>? = null,
        includeHidden: Boolean = true
    ): ListingResult =
        withContext(AppDispatchers.io) {
            val dir = location.path.toAbsolutePath().normalize()
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.exists(dir)) ListingResult.StorageUnavailable
                else ListingResult.InvalidLocation
            } else {
                // Captured once at the suspend boundary so the non-suspend
                // scan internals can check liveness periodically (P0-C).
                val ctx = currentCoroutineContext()
                listingOf(dir, if (limit > 0) limit else DEFAULT_SCAN_CAP, order, includeHidden, ctx)
            }
        }

    private fun listingOf(
        dir: Path,
        cap: Int,
        order: Comparator<FileEntry>?,
        includeHidden: Boolean,
        ctx: CoroutineContext
    ): ListingResult = listStreaming(dir, cap, order, includeHidden, ctx)

    companion object {
        fun sameVolume(a: Path, b: Path): Boolean =
            sameVolumeByDevice(deviceOf(a), deviceOf(b))

        /** lstat (NOT stat): a symlink must be judged on the volume the LINK
         *  lives on, never the target's — otherwise a link into another
         *  volume would be treated as same-volume and "moved" via rename()
         *  across filesystems. */
        private fun deviceOf(p: Path): Long? = try {
            Os.lstat(p.toString()).st_dev
        } catch (e: Exception) {
            null
        }

        /** Pure st_dev comparison so the decision is JVM-testable. */
        internal fun sameVolumeByDevice(devA: Long?, devB: Long?): Boolean =
            devA != null && devA == devB

        const val MAX_LISTED_ENTRIES = 50_000

        /**
         * Cap applied when a caller passes limit <= 0 ("unspecified"). The
         * old code silently mapped that to Int.MAX_VALUE, i.e. an unbounded
         * scan; every real caller (BrowserListing) passes MAX_LISTED_ENTRIES
         * explicitly, so this default only changes the unspecified case.
         */
        const val DEFAULT_SCAN_CAP = MAX_LISTED_ENTRIES

        /** Cooperative-cancellation check interval for directory scans. */
        internal const val CANCEL_CHECK_EVERY_ENTRIES = 256

        /**
         * Bounded selection over a possibly huge [values] stream. With [order]
         * keeps the first [cap] by that order (deterministic top-N); without it
         * keeps the first [cap] encountered and stops reading as soon as one
         * extra element proves truncation. Memory is O(cap), never O(n).
         */
        internal fun <T> selectBounded(values: Sequence<T>, cap: Int, order: Comparator<T>?): Pair<List<T>, Boolean> {
            if (order != null) {
                return org.openfilemanager.app.ui.feature.browser.BoundedSelection.topN(values, cap, order)
            }
            val kept = ArrayList<T>(minOf(cap, 256))
            for (v in values) {
                if (kept.size >= cap) return kept to true
                kept.add(v)
            }
            return kept to false
        }
    }
}

/**
 * Streaming directory scan shared by [StorageRepository.list]. Top-level so
 * it is unit-testable on the JVM without a Context (P0-C).
 */
internal fun listStreaming(
    dir: Path,
    cap: Int,
    order: Comparator<FileEntry>?,
    includeHidden: Boolean,
    ctx: CoroutineContext
): ListingResult {
    // The directory is streamed straight into the bounded selection, so a
    // huge folder never materialises more than `cap` entries in memory.
    return try {
        Files.newDirectoryStream(dir).use { stream ->
            val (kept, truncated) = StorageRepository.selectBounded(
                entrySequenceOf(stream, includeHidden, ctx), cap, order
            )
            ListingResult.Ok(kept, truncated)
        }
    } catch (e: DirectoryIteratorException) {
        scanFailureOf(e.cause ?: e)
    } catch (e: java.io.IOException) {
        scanFailureOf(e)
    }
}

/**
 * Cooperative-cancellation-aware entry stream. The liveness check is
 * periodic (every StorageRepository.CANCEL_CHECK_EVERY_ENTRIES) rather than
 * per-entry, so cheap iteration is not measurably taxed on huge directories.
 * CancellationException is never converted to an I/O error: it propagates so
 * the caller unwinds cleanly and the stream is closed immediately by use{}.
 */
internal fun entrySequenceOf(
    stream: DirectoryStream<Path>,
    includeHidden: Boolean,
    ctx: CoroutineContext
): Sequence<FileEntry> {
    var sinceCheck = 0
    return stream.asSequence()
        .mapNotNull { path ->
            if (++sinceCheck >= StorageRepository.CANCEL_CHECK_EVERY_ENTRIES) {
                sinceCheck = 0
                ctx.ensureActive()
            }
            scanEntryOf(path)
        }
        .filter { includeHidden || !it.name.startsWith(".") }
}

/**
 * One scanned entry. Symlinks are skipped (a link is not its target); an
 * entry whose attributes cannot be read is skipped rather than aborting the
 * whole scan — but unlike the old code, the reason is DELIBERATE: a
 * NoSuchFileException means the entry vanished (skip is correct), while
 * AccessDenied/Security/other I/O errors are rethrown so the listing
 * honestly reports PermissionDenied/IoError instead of silently presenting
 * an incomplete directory listing as a complete one.
 */
internal fun scanEntryOf(path: Path): FileEntry? {
    val attrs = try {
        Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    } catch (e: NoSuchFileException) {
        return null // vanished between iteration and lstat: nothing to show
    } catch (e: java.io.IOException) {
        // AccessDenied and friends: the directory listing is INCOMPLETE —
        // propagate (listStreaming maps it to PermissionDenied/IoError).
        throw e
    } catch (e: SecurityException) {
        throw e
    }
    if (attrs.isSymbolicLink) return null
    return FileEntry(
        name = path.fileName.toString(),
        isDirectory = attrs.isDirectory,
        size = if (attrs.isDirectory) 0L else attrs.size(),
        modified = attrs.lastModifiedTime().toMillis(),
        path = path
    )
}

internal fun scanFailureOf(e: Throwable): ListingResult = when (e) {
    is AccessDeniedException -> ListingResult.PermissionDenied
    is NoSuchFileException -> ListingResult.StorageUnavailable
    else -> ListingResult.IoError(e as? java.io.IOException ?: java.io.IOException(e))
}
