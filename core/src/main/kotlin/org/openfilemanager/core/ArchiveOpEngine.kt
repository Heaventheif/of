package org.openfilemanager.core

import java.io.IOException
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

data class ArchiveOpStats(
    val ok: Int,
    val failed: Int,
    val skipped: Int,
    val finalPath: Path?,
    /** Typed limit reason when the failure was an [ArchiveLimitException]. */
    val limitReason: ArchiveLimitException.Reason? = null,
    /** Explicit outcome classification; null only for compress ops. */
    val disposition: ExtractDisposition? = null
) {
    val total: Int get() = ok + failed + skipped
}

class ArchiveOpEngine(
    private val journal: OpJournal,
    private val zipCreator: ZipCreator = ZipCreator(),
    private val limitsFor: (Path) -> ExtractLimits = { ExtractLimits() },
    /** Registered for direct-placement REPLACE backups so crash recovery can restore them. */
    private val replaceBackups: ReplaceBackupStore? = null,
    private val listEntries: (Path, Charset) -> List<String> = { archive, charset ->
        ArchiveInspector.list(archive, charset, maxEntries = 100_000).entries
            .filterNot { it.isDirectory }
            .map { it.name }
    }
) {

    fun compress(
        sources: List<Path>,
        destination: Path,
        opId: String,
        onProgress: (ZipCreateProgress) -> Unit,
        isCancelled: () -> Boolean
    ): ArchiveOpStats {
        val items = sources.mapIndexed { group, source ->
            val exists = Files.exists(source, java.nio.file.LinkOption.NOFOLLOW_LINKS)
            val isDir = exists && Files.isDirectory(source, java.nio.file.LinkOption.NOFOLLOW_LINKS)
            OpItemRecord(
                opId = opId, index = group, group = group,
                itemKind = if (isDir) OpItemKind.DIR_CREATE else OpItemKind.FILE,
                state = if (exists) ItemState.PENDING else ItemState.SKIPPED,
                src = source.toString(), dst = destination.toString(),
                error = if (exists) "" else OpMessage.SourceMissing.encode()
            )
        }
        val record = OpRecord(
            id = opId, kind = OpKind.COMPRESS, state = OpState.RUNNING,
            sources = sources.map { it.toString() },
            targetDir = destination.parent?.toString() ?: "",
            createdAt = System.currentTimeMillis()
        )
        journal.startOp(record, items)
        val validItems = items.filter { it.state == ItemState.PENDING }
        val alreadySkipped = items.size - validItems.size
        return try {
            validItems.forEach { journal.updateItem(opId, it.index, ItemState.RUNNING) }
            val created = zipCreator.create(
                validItems.map { Paths.get(it.src) }, destination,
                onProgress = onProgress, isCancelled = isCancelled
            )
            validItems.forEach { journal.updateItem(opId, it.index, ItemState.DONE) }
            journal.finishOp(
                opId, OpState.FINISHED, validItems.size, 0, alreadySkipped,
                OpMessage.ArchiveCreated.encode()
            )
            ArchiveOpStats(ok = validItems.size, failed = 0, skipped = alreadySkipped, finalPath = created)
        } catch (e: OperationCancelledException) {
            journal.finishOp(opId, OpState.CANCELLED, 0, 0, items.size, OpMessage.Cancelled.encode())
            throw e
        } catch (e: Exception) {
            journal.finishOp(
                opId, OpState.FAILED, 0, validItems.size, alreadySkipped,
                e.message ?: OpMessage.CompressFailed.encode()
            )
            ArchiveOpStats(ok = 0, failed = validItems.size, skipped = alreadySkipped, finalPath = null)
        }
    }

    private fun itemsFor(
        archive: Path,
        targetDir: Path,
        charset: Charset,
        opId: String,
        filter: EntryFilter
    ): List<OpItemRecord> {
        // A limit hit while listing is a real, typed failure: do not hide it
        // behind an empty item list. Other listing errors still fall back to
        // letting extraction report the real error.
        val names = try {
            listEntries(archive, charset).filter { filter.matches(it) }
        } catch (e: ArchiveLimitException) {
            throw e
        } catch (ignored: IOException) {
            emptyList()
        }
        return names.mapIndexed { i, name ->
            OpItemRecord(
                opId = opId, index = i, group = 0,
                itemKind = OpItemKind.FILE, state = ItemState.PENDING,
                src = archive.toString(), dst = targetDir.toString(), extra = name
            )
        }
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod", "LongParameterList")
    fun extract(
        archive: Path,
        targetDir: Path,
        charset: Charset,
        opId: String,
        split: Boolean,
        onProgress: (entries: Int, bytes: Long) -> Unit,
        checkCancelled: () -> Unit,
        filter: EntryFilter = EntryFilter.ALL,
        finalNameOverride: String? = null,
        placeSelectedDirectly: Collection<String>? = null,
        conflictPolicy: ConflictPolicy = ConflictPolicy.KEEP_BOTH,
        placeConflictResolver: ConflictResolver? = null
    ): ArchiveOpStats {
        val record = OpRecord(
            id = opId, kind = OpKind.EXTRACT, state = OpState.RUNNING,
            sources = listOf(archive.toString()), targetDir = targetDir.toString(),
            createdAt = System.currentTimeMillis()
        )
        // itemsFor can throw a typed ArchiveLimitException while listing the
        // archive (before any journal record exists); catch it here so the op
        // still gets a FAILED record and the limit reason reaches the caller.
        val items = try {
            if (split) {
                listOf(
                    OpItemRecord(
                        opId = opId, index = 0, group = 0,
                        itemKind = OpItemKind.FILE, state = ItemState.PENDING,
                        src = archive.toString(), dst = targetDir.toString()
                    )
                )
            } else {
                itemsFor(archive, targetDir, charset, opId, filter)
            }
        } catch (e: ArchiveLimitException) {
            journal.startOp(record, emptyList())
            journal.finishOp(opId, OpState.FAILED, 0, 1, 0, e.message ?: OpMessage.ExtractFailed.encode())
            return ArchiveOpStats(
                ok = 0, failed = 1, skipped = 0, finalPath = null,
                limitReason = e.reason, disposition = ExtractDisposition.FAILED
            )
        }
        journal.startOp(record, items)
        val indexByName = items.associate { it.extra to it.index }
        return try {
            val report = if (split) {
                val limits = limitsFor(targetDir)
                SplitZip.extract(
                    archive, targetDir, limits, charset,
                    onProgress = onProgress, checkCancelled = checkCancelled,
                    filter = filter, finalNameOverride = finalNameOverride,
                    placeSelectedDirectly = placeSelectedDirectly,
                    conflictPolicy = conflictPolicy,
                    placeConflictResolver = placeConflictResolver,
                    replaceBackups = replaceBackups, replaceOpId = opId
                )
            } else {
                ArchiveExtractor(limitsFor(targetDir), charset, replaceBackups, opId).extract(
                    archive, targetDir,
                    onProgress = onProgress, checkCancelled = checkCancelled, filter = filter,
                    finalNameOverride = finalNameOverride,
                    placeSelectedDirectly = placeSelectedDirectly,
                    conflictPolicy = conflictPolicy,
                    placeConflictResolver = placeConflictResolver,
                    onEntryWritten = { name -> indexByName[name]?.let { journal.updateItem(opId, it, ItemState.DONE) } }
                )
            }
            val freshByIndex = journal.items(opId).associateBy { it.index }
            items.forEach { listed ->
                if (listed.extra.isEmpty()) return@forEach
                val fresh = freshByIndex[listed.index] ?: return@forEach
                if (fresh.state != ItemState.PENDING) return@forEach
                journal.updateItem(opId, listed.index, ItemState.SKIPPED, error = OpMessage.ExtractFailed.encode())
            }
            journal.finishOp(
                opId, OpState.FINISHED, report.written, 0, report.skipped.size,
                OpMessage.Extracted(report.written).encode()
            )
            ArchiveOpStats(
                ok = report.written, failed = 0, skipped = report.skipped.size,
                finalPath = report.finalPath, disposition = report.disposition
            )
        } catch (e: OperationCancelledException) {
            journal.finishOp(opId, OpState.CANCELLED, 0, 0, items.size, OpMessage.Cancelled.encode())
            throw e
        } catch (e: ArchiveLimitException) {
            val failedCount = maxOf(items.size, 1)
            journal.finishOp(opId, OpState.FAILED, 0, failedCount, 0, e.message ?: OpMessage.ExtractFailed.encode())
            ArchiveOpStats(ok = 0, failed = failedCount, skipped = 0, finalPath = null, limitReason = e.reason,
                disposition = ExtractDisposition.FAILED)
        } catch (e: Exception) {
            val failedCount = maxOf(items.size, 1)
            journal.finishOp(opId, OpState.FAILED, 0, failedCount, 0, e.message ?: OpMessage.ExtractFailed.encode())
            ArchiveOpStats(ok = 0, failed = failedCount, skipped = 0, finalPath = null,
                disposition = ExtractDisposition.FAILED)
        }
    }
}
