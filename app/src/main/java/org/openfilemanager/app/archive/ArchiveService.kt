package org.openfilemanager.app.archive
import android.content.Context
import org.openfilemanager.core.ArchiveFormat
import org.openfilemanager.core.ArchiveLimitException
import org.openfilemanager.core.EntryFilter
import org.openfilemanager.core.ExtractLimits
import org.openfilemanager.core.SplitZip
import org.openfilemanager.core.SplitZipCheck
import org.openfilemanager.core.UnsafeEntryException
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import org.openfilemanager.app.R
import org.openfilemanager.ops.SpaceBoundLimits
import org.openfilemanager.app.appContainer

sealed interface ExtractOutcome {
    data class Done(
        val folder: File,
        val written: Int
    ) : ExtractOutcome
    data class Failed(val message: String) : ExtractOutcome
}

/**
 * Lightweight, context-owned extraction used by non-ops call sites (viewer
 * previews, one-off extracts) that must not create journal records.
 *
 * KNOWN DUPLICATION (task B2, item 13e — intentionally not consolidated):
 * [extractResolved] repeats the SplitZip.check + SplitZip.extract /
 * ArchiveExtractor dispatch that core's ArchiveOpEngine.extract performs.
 * Consolidating would mean either giving this path an opId and journal
 * records (unwanted side effects for preview-style callers) or stripping the
 * journaling out of ArchiveOpEngine (a core change owned by another wave).
 * Revisit if core ever exposes a journal-free extraction entry point.
 */
class ArchiveService(private val context: Context) {

    fun extract(
        archive: File,
        destinationDir: File,
        charset: Charset = Charsets.UTF_8,
        limits: ExtractLimits? = null,
        filter: EntryFilter = EntryFilter.ALL,
        onProgress: (entries: Int, bytes: Long) -> Unit = { _, _ -> },
        checkCancelled: () -> Unit = {}
    ): ExtractOutcome = try {
        extractResolved(archive, destinationDir, charset, limits, filter, onProgress, checkCancelled, finalNameOverride = null)
    } catch (e: UnsafeEntryException) {
        ExtractOutcome.Failed(context.getString(R.string.archive_unsafe_path))
    } catch (e: ArchiveLimitException) {
        val specific = ArchiveRejections.reasonOf(e)
        if (specific != null) {
            ExtractOutcome.Failed(context.getString(ArchiveRejections.messageRes(specific)))
        } else {
            val detail = e.message?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: ""
            ExtractOutcome.Failed(context.getString(R.string.archive_limits_exceeded) + detail)
        }
    } catch (e: FileAlreadyExistsException) {
        try {
            val fallback = uniqueSibling(destinationDir.toPath(), archive.toPath())
            extractResolved(archive, destinationDir, charset, limits, filter, onProgress, checkCancelled, fallback.fileName.toString())
        } catch (e: org.openfilemanager.core.OperationCancelledException) {
            // A cancelled extraction is not "destination exists".
            throw e
        } catch (e: Exception) {
            ExtractOutcome.Failed(context.getString(R.string.archive_destination_exists))
        }
    } catch (e: IOException) {
        ExtractOutcome.Failed(e.message ?: context.getString(R.string.archive_extract_failed))
    }

    private fun extractResolved(
        archive: File,
        destinationDir: File,
        charset: Charset,
        limits: ExtractLimits?,
        filter: EntryFilter,
        onProgress: (entries: Int, bytes: Long) -> Unit,
        checkCancelled: () -> Unit,
        finalNameOverride: String?
    ): ExtractOutcome {
        val effectiveLimits = limits ?: SpaceBoundLimits.spaceBound(
            destinationDir,
            relaxed = { context.appContainer.settings.archiveRelaxedLimits },
            unreadableMessage = { context.getString(R.string.archive_space_unreadable) }
        )
        return when (val split = SplitZip.check(archive.toPath())) {
            is SplitZipCheck.Incomplete ->
                ExtractOutcome.Failed(context.getString(R.string.archive_missing_parts, split.missing.joinToString(context.getString(R.string.list_separator))))
            is SplitZipCheck.Invalid ->
                ExtractOutcome.Failed(context.getString(R.string.archive_split_invalid, split.reason))
            is SplitZipCheck.Split -> {
                val report = SplitZip.extract(
                    archive.toPath(), destinationDir.toPath(), effectiveLimits, charset,
                    onProgress = onProgress, checkCancelled = checkCancelled, filter = filter,
                    finalNameOverride = finalNameOverride
                )
                ExtractOutcome.Done(report.finalPath.toFile(), report.written)
            }
            SplitZipCheck.NotSplit -> {
                val report = org.openfilemanager.core.ArchiveExtractor(effectiveLimits, charset)
                    .extract(
                        archive.toPath(), destinationDir.toPath(),
                        onProgress = onProgress, checkCancelled = checkCancelled, filter = filter,
                        finalNameOverride = finalNameOverride
                    )
                ExtractOutcome.Done(report.finalPath.toFile(), report.written)
            }
        }
    }

    private fun uniqueSibling(destinationDir: Path, archive: Path): Path {
        val finalName = ArchiveFormat.folderName(archive.fileName.toString())
        val unique = org.openfilemanager.core.NameRules.uniqueName(finalName) { c -> Files.exists(destinationDir.resolve(c)) }
        return destinationDir.resolve(unique)
    }
}
