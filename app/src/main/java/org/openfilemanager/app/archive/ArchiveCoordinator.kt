package org.openfilemanager.app.archive
import org.openfilemanager.core.ConflictDecision
import org.openfilemanager.core.ConflictPolicy
import org.openfilemanager.core.ConflictRequest
import org.openfilemanager.core.EntryFilter
import org.openfilemanager.core.FileOpProgress
import org.openfilemanager.core.OpKind
import org.openfilemanager.core.OpMessage
import org.openfilemanager.core.OperationCancelledException
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.UUID
import org.openfilemanager.app.R
import org.openfilemanager.ops.ArchiveRunResult
import org.openfilemanager.ops.OpOutcome
import org.openfilemanager.ops.OpRequest
import org.openfilemanager.ops.OpsCenter
import org.openfilemanager.ops.SpaceBoundLimits
import org.openfilemanager.app.platform.AppLog
import org.openfilemanager.core.ConflictResolver
import org.openfilemanager.ui.BidiText
import kotlinx.coroutines.runBlocking

internal class ArchiveCoordinator(
    private val opsCenter: OpsCenter,
    private val relaxedLimits: () -> Boolean,
    private val unreadableSpaceMessage: () -> String,
    private val timedOut: () -> Boolean,
    private val setLabel: (String) -> Unit,
    private val onProgress: (FileOpProgress) -> Unit,
    private val resolveConflict: suspend (ConflictRequest) -> ConflictDecision,
    private val text: (resId: Int) -> String,
    private val textArg: (resId: Int, arg: Any) -> String,
    private val pluralArg: (pluralRes: Int, quantity: Int, arg1: Any, arg2: Any) -> String,
) {

    private val archiveEngine by lazy {
        org.openfilemanager.core.ArchiveOpEngine(
            journal = opsCenter.journal,
            replaceBackups = opsCenter.replaceBackups,
            limitsFor = { targetDir ->
                SpaceBoundLimits.spaceBound(
                    java.io.File(targetDir.toString()), relaxed = relaxedLimits, unreadableMessage = unreadableSpaceMessage
                )
            }
        )
    }

    /** Selected files in a ZIP's central directory; 0 when it cannot be known cheaply. */
    private fun countZipFiles(archive: java.nio.file.Path, charset: Charset, filter: EntryFilter?): Int {
        if (!archive.fileName.toString().endsWith(".zip", ignoreCase = true)) return 0
        return runCatching {
            when (org.openfilemanager.core.ZipCentralDirectoryCheck.check(archive, 100_000)) {
                is org.openfilemanager.core.ZipCentralDirectoryCheck.Verdict.Pass -> {}
                else -> return 0
            }
            org.apache.commons.compress.archivers.zip.ZipFile.builder()
                .setPath(archive).setCharset(charset).setUseUnicodeExtraFields(true).get().use { zip ->
                    zip.entries.asSequence().count { !it.isDirectory && (filter == null || filter.matches(it.name)) }
                }
        }.getOrDefault(0)
    }

    /** Reports the outcome; the orchestrator owns all result publishing. */
    suspend fun runCompress(request: OpRequest.Compress): ArchiveRunResult {
        val opId = request.opId
        val destination = request.targetDir.resolve(request.targetName)
        setLabel(text(R.string.op_kind_compress))
        val stats = archiveEngine.compress(
            sources = request.sources,
            destination = destination,
            opId = opId,
            onProgress = { p ->
                onProgress(
                    FileOpProgress(
                        itemIndex = p.entriesDone, itemCount = p.entriesTotal,
                        bytesDone = p.bytesDone, bytesTotal = p.bytesTotal,
                        current = destination.fileName.toString()
                    )
                )
            },
            isCancelled = { opsCenter.isStopRequested(opId) || opsCenter.queueCancelRequested || timedOut() }
        )
        val message = if (stats.finalPath != null) {
            textArg(R.string.archive_created, BidiText.wrap(destination.fileName.toString()))
        } else {
            text(R.string.archive_create_failed)
        }
        return ArchiveRunResult(
            message = message,
            outcome = OpOutcome(opId, OpKind.COMPRESS, stats.ok, stats.failed, stats.skipped)
        )
    }

    /** Reports the outcome; the orchestrator owns all result publishing. */
    suspend fun runExtract(request: OpRequest.Extract, configuredPolicy: ConflictPolicy): ArchiveRunResult {
        val opId = request.opId
        // Pre-engine failures (unsupported format, replace-backup move,
        // unique-name failure, ...) happen BEFORE ArchiveOpEngine wrote a
        // journal record. Journal a terminal FAILED record so the op leaves a
        // durable trace (M2), then let the caller's error path run.
        try {
            return runExtractInner(request, configuredPolicy)
        } catch (t: Throwable) {
            if (opsCenter.journal.op(opId) == null) {
                runCatching {
                    opsCenter.journal.startOp(
                        org.openfilemanager.core.OpRecord(
                            id = opId, kind = OpKind.EXTRACT, state = org.openfilemanager.core.OpState.RUNNING,
                            sources = listOf(request.archive.toString()),
                            targetDir = request.targetDir.toString(),
                            createdAt = System.currentTimeMillis()
                        ),
                        emptyList()
                    )
                    opsCenter.journal.finishOp(
                        opId, org.openfilemanager.core.OpState.FAILED, 0, 1, 0,
                        t.message ?: OpMessage.ExtractFailed.encode()
                    )
                }.onFailure { AppLog.e("ops", "pre-engine terminal record failed for $opId", it) }
            }
            throw t
        }
    }

    // Complexity/length debt inherited unchanged from the original runExtract
    // body (kept as one verbatim block so the M2 wrapper stays reviewable).
    @Suppress("LongMethod", "CyclomaticComplexMethod", "NestedBlockDepth", "ReturnCount", "ThrowsCount")
    private suspend fun runExtractInner(
        request: OpRequest.Extract,
        configuredPolicy: ConflictPolicy
    ): ArchiveRunResult {
        val opId = request.opId
        val archiveFile = request.archive.toFile()
        // Local capture: smart casts on public-API properties from another
        // module (:ops) are not allowed.
        val selected = request.selected
        setLabel(text(R.string.op_kind_extract))
        if (selected != null && selected.isEmpty()) {
            return ArchiveRunResult(
                message = text(R.string.archive_no_items_selected),
                outcome = OpOutcome(opId, OpKind.EXTRACT, 0, 0, 1)
            )
        }

        val splitCheck = org.openfilemanager.core.SplitZip.check(request.archive)
        if (splitCheck is org.openfilemanager.core.SplitZipCheck.Incomplete) {
            return ArchiveRunResult(
                message = textArg(
                    R.string.archive_missing_parts,
                    splitCheck.missing.joinToString(text(R.string.list_separator))
                ),
                outcome = OpOutcome(opId, OpKind.EXTRACT, 0, 1, 0)
            )
        }
        if (splitCheck is org.openfilemanager.core.SplitZipCheck.Invalid) {
            return ArchiveRunResult(
                message = textArg(R.string.archive_split_invalid, splitCheck.reason),
                outcome = OpOutcome(opId, OpKind.EXTRACT, 0, 1, 0)
            )
        }
        val split = splitCheck is org.openfilemanager.core.SplitZipCheck.Split

        val kind = org.openfilemanager.core.ArchiveFormat.detect(request.archive)
        val singleFileOutput = kind == org.openfilemanager.core.ArchiveFormat.Kind.GZ ||
            kind == org.openfilemanager.core.ArchiveFormat.Kind.XZ
        val naturalName = if (singleFileOutput) {
            org.openfilemanager.core.ArchiveFormat.singleFileName(archiveFile.name)
        } else {
            org.openfilemanager.core.ArchiveFormat.folderName(archiveFile.name)
        }
        val targetDir = request.targetDir
        val naturalTarget = targetDir.resolve(naturalName)
        var finalNameOverride: String? = null
        var backupPath: Path? = null
        var extractionSucceeded = false

        if (!request.placeDirectly && Files.exists(naturalTarget, LinkOption.NOFOLLOW_LINKS)) {
            val decision = when (configuredPolicy) {
                ConflictPolicy.ASK -> resolveConflict(
                    ConflictRequest(
                        source = request.archive,
                        target = naturalTarget,
                        isDirectory = Files.isDirectory(naturalTarget, LinkOption.NOFOLLOW_LINKS)
                    )
                )
                else -> ConflictDecision(configuredPolicy, false)
            }
            when (decision.policy) {
                ConflictPolicy.SKIP, ConflictPolicy.ASK, ConflictPolicy.MERGE -> {
                    return ArchiveRunResult(
                        message = textArg(R.string.archive_destination_skipped, BidiText.wrap(naturalName)),
                        outcome = OpOutcome(opId, OpKind.EXTRACT, 0, 0, 1)
                    )
                }
                ConflictPolicy.KEEP_BOTH -> {
                    finalNameOverride = uniqueArchiveOutputName(targetDir, naturalName, singleFileOutput)
                }
                ConflictPolicy.REPLACE -> if (request.selected != null &&
                    Files.isDirectory(naturalTarget, LinkOption.NOFOLLOW_LINKS)
                ) {
                    // Selective extraction into an existing directory falls back
                    // to KEEP_BOTH: replacing the directory wholesale would
                    // delete entries the user did not select.
                    finalNameOverride = uniqueArchiveOutputName(targetDir, naturalName, singleFileOutput)
                } else {
                    val backup = uniqueReplaceBackup(naturalTarget)
                    // Record intent, move, then confirm: never claim a backup
                    // that has not actually been created.
                    val backupId = opsCenter.replaceBackups.prepare(opId, naturalTarget, backup)
                    try {
                        moveWithoutReplacement(naturalTarget, backup)
                    } catch (t: Throwable) {
                        runCatching { opsCenter.replaceBackups.remove(opId, backup) }
                        throw t
                    }
                    opsCenter.replaceBackups.markBackedUp(backupId)
                    backupPath = backup
                }
            }
        }

        var followUpMessage: String? = null
        var completed: ArchiveRunResult? = null
        try {
            val charset = runCatching { Charset.forName(request.charsetName) }.getOrDefault(Charsets.UTF_8)
            // ZIP lists its files up front, so the strip can show N/total.
            // Other formats stay at 0 (unknown total: processed count only).
            val totalFiles = countZipFiles(request.archive, charset, selected?.let { EntryFilter.only(it.toSet()) })
            if (totalFiles > 0) onProgress(FileOpProgress(0, totalFiles, 0L, 0L, archiveFile.name))
            val stats = archiveEngine.extract(
                archive = request.archive,
                targetDir = targetDir,
                charset = charset,
                opId = opId,
                split = split,
                onProgress = { entries, bytes ->
                    onProgress(
                        FileOpProgress(
                            itemIndex = if (totalFiles > 0) (entries - 1).coerceAtLeast(0) else entries,
                            itemCount = totalFiles, bytesDone = bytes, bytesTotal = 0L,
                            current = archiveFile.name
                        )
                    )
                },
                checkCancelled = {
                    if (opsCenter.isStopRequested(opId) || opsCenter.queueCancelRequested || timedOut()) {
                        throw OperationCancelledException()
                    }
                },
                filter = if (selected == null) EntryFilter.ALL else EntryFilter.only(selected.toSet()),
                finalNameOverride = finalNameOverride,
                placeSelectedDirectly = if (request.placeDirectly) selected else null,
                conflictPolicy = configuredPolicy,
                placeConflictResolver = if (request.placeDirectly && configuredPolicy == ConflictPolicy.ASK) {
                    // Per-item conflict hook (H2): prompts for every direct
                    // placement clash instead of silently skipping it.
                    DirectPlaceConflictResolver(opId, resolveConflict, opsCenter, timedOut)
                } else null
            )
            // The replace backup may only be dropped when the intended output
            // replacement was POSITIVELY established (see ExtractDisposition):
            // a finalPath alone proves nothing (a filtered single-file
            // extract keeps a non-null finalPath with zero writes).
            extractionSucceeded = stats.disposition == org.openfilemanager.core.ExtractDisposition.WRITTEN ||
                stats.disposition == org.openfilemanager.core.ExtractDisposition.DIRECTORIES_ONLY
            val finalName = stats.finalPath?.fileName?.toString() ?: naturalName
            val message = when {
                extractionSucceeded -> pluralArg(
                    R.plurals.plurals_archive_extracted, stats.ok, stats.ok, BidiText.wrap(finalName)
                ) + if (stats.skipped > 0) textArg(R.string.archive_extracted_links, stats.skipped) else ""
                // An empty archive is not an extraction failure (M1): say so
                // instead of the generic error.
                stats.disposition == org.openfilemanager.core.ExtractDisposition.EMPTY_ARCHIVE ->
                    text(R.string.archive_empty)
                else -> {
                    // Prefer the typed reason carried by the stats: the journal only
                    // stores the message text, which loses e.g. UNREADABLE_SPACE.
                    val reason = stats.limitReason?.let { ArchiveRejections.reasonOf(it) }
                        ?: ArchiveRejections.reasonOf(opsCenter.journal.op(opId)?.message)
                    text(reason?.let(ArchiveRejections::messageRes) ?: R.string.archive_extract_failed)
                }
            }
            completed = ArchiveRunResult(
                message = message,
                outcome = OpOutcome(opId, OpKind.EXTRACT, stats.ok, stats.failed, stats.skipped)
            )
        } finally {
            val backup = backupPath
            if (backup != null) {
                if (extractionSucceeded) {
                    runCatching { org.openfilemanager.core.AtomicIO.deleteTree(backup) }
                        .onFailure { AppLog.e("ops", "failed to delete the replace backup after replace: $backup", it) }
                    if (!Files.exists(backup, LinkOption.NOFOLLOW_LINKS)) {
                        opsCenter.replaceBackups.remove(opId, backup)
                    }
                } else {
                    runCatching {
                        if (!Files.exists(naturalTarget, LinkOption.NOFOLLOW_LINKS)) {
                            moveWithoutReplacement(backup, naturalTarget)
                            opsCenter.replaceBackups.remove(opId, backup)
                        } else {
                            throw java.io.IOException("target was recreated; backup preserved at $backup")
                        }
                    }.onFailure {
                        AppLog.e("ops", "failed to restore the previous destination from $backup", it)
                        followUpMessage = text(R.string.replace_backup_kept)
                    }
                }
            }
        }
        return requireNotNull(completed).copy(followUpMessage = followUpMessage)
    }

    private fun uniqueArchiveOutputName(parent: Path, baseName: String, preserveExtension: Boolean): String {
        fun clashes(candidate: String): Boolean =
            org.openfilemanager.core.NameRules.problem(candidate, strictFat = false) != null ||
                Files.exists(parent.resolve(candidate), LinkOption.NOFOLLOW_LINKS)
        val unique = org.openfilemanager.core.NameRules.uniqueName(
            baseName,
            stripExtension = preserveExtension,
            clashes = ::clashes
        )
        if (clashes(unique)) {
            throw java.io.IOException("could not find an available extraction name")
        }
        return unique
    }

    private fun uniqueReplaceBackup(target: Path): Path {
        repeat(8) {
            val candidate = target.resolveSibling(".fm-replace-backup-${UUID.randomUUID()}")
            if (!Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) return candidate
        }
        throw java.io.IOException("could not allocate a safe replacement backup name")
    }

    private fun moveWithoutReplacement(source: Path, target: Path) {
        org.openfilemanager.core.AtomicIO.moveNoReplace(source, target)
    }
}

/**
 * Bridges the synchronous per-item conflict hook of direct placement to the
 * suspending UI conflict flow. The extract call already blocks its worker
 * thread for the whole run, so waiting here is consistent: the dialog
 * completes the answer from the main thread. A stop/timeout noticed while
 * waiting aborts the whole placement; the extractor rolls back every item
 * placed so far.
 */
private class DirectPlaceConflictResolver(
    private val opId: String,
    private val ask: suspend (ConflictRequest) -> ConflictDecision,
    private val opsCenter: OpsCenter,
    private val timedOut: () -> Boolean
) : ConflictResolver {
    override fun resolve(request: ConflictRequest): ConflictDecision {
        if (opsCenter.isStopRequested(opId) || opsCenter.queueCancelRequested || timedOut()) {
            throw OperationCancelledException()
        }
        return runBlocking { ask(request) }
    }
}
