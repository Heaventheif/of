package org.openfilemanager.app.ui.feature.browser

import org.openfilemanager.app.archive.ArchiveRejections
import org.openfilemanager.app.platform.BrowserLocation
import org.openfilemanager.app.platform.ListingResult
import org.openfilemanager.app.platform.StorageRepository
import org.openfilemanager.app.settings.AppSettings
import org.openfilemanager.app.ui.common.FileItem
import org.openfilemanager.app.ui.common.Location
import org.openfilemanager.core.ArchiveInspector
import org.openfilemanager.core.FileKinds
import org.openfilemanager.core.FolderSort
import org.openfilemanager.core.ZipLoad
import org.openfilemanager.core.ZipModel
import java.io.File

/** Mutable zip-archive session state shared with ArchiveBrowserController (its Host). */
internal class ZipSessionState {
        var file: File? = null
        var load: ZipLoad? = null
        var pendingNav: Location? = null
        val pendingSourceDeletes = ArrayList<String>()

        /**
         * Monotonic session generation, bumped whenever the archive session
         * opens, changes or is left. Late async completions capture it and
         * must re-check it (with the archive path) on Main before mutating
         * the session, so a stale result can never clobber a newer session.
         */
        var generation: Long = 0L
            private set

        /** Bump on archive open/change/leave; call on Main only. */
        fun newGeneration() { generation++ }

        /** True when the captured identity still owns the active session. */
        fun isCurrent(capturedGeneration: Long, capturedArchive: File?): Boolean =
            generation == capturedGeneration && file == capturedArchive
    }

    /**
     * Directory/archive listing for the browser (extracted from
     * BrowserViewModel; behavior unchanged).
     */
    internal class BrowserListing(
        private val storage: StorageRepository,
        private val settings: AppSettings,
        private val zipSession: ZipSessionState
    ) {

    suspend fun listLocation(loc: Location, hidden: Boolean, sort: FolderSort): ListOutcome {
        return when (loc) {
        is Location.Dir -> {
            // Deterministic truncation: pass the display order so the 50k cap
            // keeps the top-N by the active sort, not file-system order.
            val r = storage.list(
                BrowserLocation(loc.dir.toPath()),
                org.openfilemanager.app.platform.StorageRepository.MAX_LISTED_ENTRIES,
                order = entryComparator(sort, settings.foldersFirst),
                includeHidden = hidden
            )
            val failure = BrowserListOutcomes.failureOf(r)
            if (failure != null) return ListOutcome.Failure(failure)
            val ok = r as ListingResult.Ok
            val entries = ok.entries
            val truncated = ok.truncated
            val mapped = ArrayList<FileItem>(entries.size)
            for (f in entries) {
                if (!hidden && f.name.startsWith(".")) continue
                mapped.add(
                    FileItem(
                        id = f.path.toString(), name = f.name, isDir = f.isDirectory,
                        size = if (f.isDirectory) -1L else f.size, modified = f.modified,
                        kind = if (f.isDirectory) null else FileKinds.of(f.name), path = f.path.toString()
                    )
                )
            }
            ListOutcome.Ok(sortedFileItems(mapped, sort, settings.foldersFirst), truncated)
        }
        is Location.Archive -> try {
            val zip = if (isZip(loc.file)) ensureZip(loc.file) else null
            if (zip != null) {
                ListOutcome.Ok(
                    sortedFileItems(zip.children(loc.inner).map { e ->
                        FileItem(
                            id = (if (e.isDirectory) "d:" else "f:") + e.name, name = e.baseName, isDir = e.isDirectory,
                            size = if (e.isDirectory) -1L else e.size, modified = e.modifiedAt,
                            kind = if (e.isDirectory) null else FileKinds.of(e.baseName), path = null, entry = e.name
                        )
                    }, sort, settings.foldersFirst),
                    false
                )
            } else {
                val listing = ArchiveInspector.list(loc.file.toPath())
                val children = LinkedHashMap<String, FileItem>()
                for (e in listing.entries) {
                    if (e.unsafe || e.isLink) continue
                    val name = e.name.trimStart('/')
                    if (!name.startsWith(loc.inner)) continue
                    val rest = name.removePrefix(loc.inner)
                    if (rest.isEmpty()) continue
                    val seg = rest.substringBefore('/')
                    val folder = rest.contains('/') || e.isDirectory
                    val modified = e.modifiedAt.coerceAtLeast(0L)
                    if (folder) {
                        val prefix = loc.inner + seg + "/"
                        children.getOrPut("d:$prefix") {
                            FileItem("d:$prefix", seg, true, -1L, modified, null, null, prefix)
                        }
                    } else {
                        children["f:$name"] = FileItem("f:$name", seg, false, e.size, modified, FileKinds.of(seg), null, name)
                    }
                }
                ListOutcome.Ok(sortedFileItems(children.values.toList(), sort, settings.foldersFirst), listing.truncated)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ListOutcome.Failure(ListFailure.Archive(ArchiveRejections.reasonOf(e), e))
        }
        }
    }

    private fun isZip(f: File) = f.name.endsWith(".zip", ignoreCase = true)

    private fun ensureZip(file: File): ZipModel? {
        if (zipSession.file != file) {
            // A different archive (or a re-open after leaving) starts a new
            // session generation so older async results become stale.
            zipSession.newGeneration()
            zipSession.file = file
            zipSession.load = runCatching { ZipModel.load(file.toPath()) }.getOrNull()
        }
        return zipSession.load?.model
    }

}
