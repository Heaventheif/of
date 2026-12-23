package org.openfilemanager.core

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.UUID

internal class Counters {
    var ok = 0
    var failed = 0
    var skipped = 0
    var bytesDone = 0L
}

internal class RunContext(
    val record: OpRecord,
    val itemCount: Int,
    val bytesTotal: Long,
    private val onProgress: (FileOpProgress) -> Unit
) {
    val c = Counters()
    var cachedDecision: ConflictDecision? = null
    /** Folder answers are remembered apart from file answers. */
    var cachedFolderDecision: ConflictDecision? = null
    val takenNames = HashMap<String, MutableSet<String>>()
    val emptiedSourceDirs = ArrayList<String>()
    val skippedDstPrefixes = ArrayList<String>()

    fun destinationBlocked(rel: String): Boolean =
        skippedDstPrefixes.any { rel == it || rel.startsWith("$it/") }

    fun progress(itemIndex: Int, current: String, bytesDoneOverride: Long? = null) {
        onProgress(FileOpProgress(itemIndex, itemCount, bytesDoneOverride ?: c.bytesDone, bytesTotal, current))
    }
}

@Suppress("LargeClass")
internal class OpTransferExecutor(
    private val journal: OpJournal,
    private val treeEnumerator: OpTreeEnumerator,
    private val maxEnumeratedItems: Int,
    private val dropPageCache: (Path) -> Unit,
    private val resolveConflict: suspend (ConflictRequest) -> ConflictDecision,
    private val parsePath: (String) -> Path,
    private val cancelCheck: () -> Unit,
    private val replaceBackups: ReplaceBackupStore? = null
) {
    /**
     * Test seam propagated from FileOpEngine.moveStep: when set, replace
     * flows use this move instead of AtomicIO. Production leaves it null.
     */
    @Volatile
    internal var moveOverride: ((src: Path, dst: Path, replace: Boolean) -> Unit)? = null

    private fun effectiveMove(): (Path, Path, Boolean) -> Unit =
        moveOverride ?: { s, d, r -> AtomicIO.moveAtomicOrFallback(s, d, r) }
    private fun moveAlreadyCompleted(item: OpItemRecord, src: Path, dst: Path): Boolean {
        if (item.state != ItemState.RUNNING) return false
        if (Files.exists(src, LinkOption.NOFOLLOW_LINKS)) return false
        if (!Files.exists(dst, LinkOption.NOFOLLOW_LINKS)) return false
        if (item.itemKind == OpItemKind.TREE_MOVE) {
            if (!Files.isDirectory(dst, LinkOption.NOFOLLOW_LINKS)) return false
        } else if (item.itemKind == OpItemKind.FILE && item.size > 0) {
            try {
                if (Files.size(dst) != item.size) return false
            } catch (_: java.io.IOException) {
                return false
            }
        }
        return true
    }

    @Suppress("LongMethod", "ComplexCondition", "CyclomaticComplexMethod", "ReturnCount")
    internal suspend fun runTreeMove(ctx: RunContext, item: OpItemRecord, defaultPolicy: ConflictPolicy) {
        val src = parsePath(item.src)
        val dst = parsePath(item.dst)
        ctx.progress(item.index, src.fileName.toString())
        if (src == dst) {
            journal.skipItem(ctx, item, OpMessage.SamePath.encode())
            return
        }
        if (moveAlreadyCompleted(item, src, dst)) {
            journal.updateItem(ctx.record.id, item.index, ItemState.DONE)
            ctx.c.ok++
            ctx.c.bytesDone += item.size
            return
        }
        val srcIsDir = Files.isDirectory(src, LinkOption.NOFOLLOW_LINKS)
        val dstIsDir = Files.exists(dst, LinkOption.NOFOLLOW_LINKS) && Files.isDirectory(dst, LinkOption.NOFOLLOW_LINKS)
        // A merge that was interrupted must continue as a merge: asking again
        // could "replace" the folder that already holds moved files.
        val mergeStarted = item.state == ItemState.RUNNING &&
            journal.items(item.opId).any { it.group == item.group && it.index >= MERGE_SUB_INDEX_BASE }
        if (srcIsDir && dstIsDir && (defaultPolicy == ConflictPolicy.MERGE || mergeStarted)) {
            mergeTreeMove(ctx, item, src, dst, defaultPolicy)
            return
        }
        var effectiveDst = dst
        var replaceExisting = false
        if (Files.exists(dst, LinkOption.NOFOLLOW_LINKS)) {
            when (decide(ctx, ConflictRequest(src, dst, srcIsDir, srcIsDir && dstIsDir), defaultPolicy)) {
                ConflictPolicy.REPLACE -> {
                    if (src.startsWith(dst)) {
                        journal.failItem(ctx, item, "refusing to replace a folder that contains the source")
                        return
                    }
                    if (dstIsDir && !srcIsDir) {
                        journal.failItem(ctx, item, "refusing to replace a directory with a file")
                        return
                    }
                    replaceExisting = true
                }
                ConflictPolicy.KEEP_BOTH -> effectiveDst = uniqueName(dst, ctx)
                ConflictPolicy.MERGE -> {
                    if (srcIsDir && dstIsDir) {
                        mergeTreeMove(ctx, item, src, dst, defaultPolicy)
                    } else {
                        journal.skipItem(ctx, item, OpMessage.DestinationExists().encode())
                    }
                    return
                }
                ConflictPolicy.SKIP, ConflictPolicy.ASK -> {
                    journal.skipItem(ctx, item, OpMessage.DestinationExists().encode())
                    return
                }
            }
        }
        journal.markRunning(ctx, item, dst = effectiveDst.toString())
        try {
            effectiveDst.parent?.let { Files.createDirectories(it) }
            moveReplacing(src, effectiveDst, replaceExisting, item.opId, cancelCheck, effectiveMove())
            journal.updateItem(ctx.record.id, item.index, ItemState.DONE, dst = effectiveDst.toString())
            ctx.c.ok++
            ctx.c.bytesDone += item.size
        } catch (e: OperationCancelledException) {
            throw e
        } catch (e: Exception) {
            journal.failItem(ctx, item, e.message ?: OpMessage.TransferFailed.encode())
        }
    }

    private suspend fun mergeTreeMove(ctx: RunContext, item: OpItemRecord, src: Path, dst: Path, defaultPolicy: ConflictPolicy) {
        journal.markRunning(ctx, item)
        val existingItems = journal.items(item.opId)
        val recordedBySrc = existingItems
            .filter { it.group == item.group && it.index >= MERGE_SUB_INDEX_BASE }
            .associateBy { it.src }
        val subItems = ArrayList<OpItemRecord>()
        subItems += item.copy(itemKind = OpItemKind.DIR_CREATE, dst = dst.toString(), extra = "")
        treeEnumerator.enumerateTree(item.opId, item.group, src, dst, subItems, 0) {
            if (subItems.size > maxEnumeratedItems) throw IOException("enumeration exceeded $maxEnumeratedItems items; merge refused")
        }
        var nextIndex = maxOf(
            existingItems.maxOfOrNull { it.index } ?: -1,
            MERGE_SUB_INDEX_BASE - 1
        ) + 1
        val toRecord = ArrayList<OpItemRecord>()
        for (i in subItems.indices) {
            val fresh = subItems[i]
            val recorded = recordedBySrc[fresh.src]
            if (recorded == null) {
                if (nextIndex == Int.MAX_VALUE) {
                    throw IOException("merge item index exhausted; operation refused")
                }
                val checkpointed = fresh.copy(index = nextIndex++)
                subItems[i] = checkpointed
                toRecord += checkpointed
            } else {
                subItems[i] = recorded
            }
        }
        journal.addItems(item.opId, toRecord)
        // A RUNNING file whose source is gone was physically moved before a
        // crash; enumerateTree no longer returns it, so reconcile it here.
        val freshSources = subItems.mapTo(HashSet()) { it.src }
        for ((recordedSrc, recorded) in recordedBySrc) {
            if (recorded.itemKind != OpItemKind.FILE || recorded.state != ItemState.RUNNING) continue
            if (recordedSrc in freshSources) continue
            if (moveAlreadyCompleted(recorded, parsePath(recorded.src), parsePath(recorded.dst))) {
                journal.updateItem(item.opId, recorded.index, ItemState.DONE, dst = recorded.dst)
                ctx.c.ok++
                ctx.c.bytesDone += recorded.size
            } else {
                journal.failItem(ctx, recorded, OpMessage.SourceMissing.encode())
            }
        }
        val freshNow = HashSet<String>().apply { toRecord.forEach { add(it.src) } }
        ctx.emptiedSourceDirs += src.toString()
        val failedBefore = ctx.c.failed
        var rootOk = false
        for (sub in subItems) {
            cancelCheck()
            if (sub === subItems.first()) {
                if (sub.state == ItemState.DONE) {
                    rootOk = true
                    continue
                }
                Files.createDirectories(dst)
                journal.updateItem(item.opId, sub.index, ItemState.DONE)
                ctx.c.ok++
                rootOk = true
                continue
            }
            if (!rootOk) continue
            if (sub.state == ItemState.DONE || sub.state == ItemState.SKIPPED) {
                if (sub.itemKind == OpItemKind.DIR_CREATE) ctx.emptiedSourceDirs += sub.src
                if (sub.state == ItemState.SKIPPED && sub.src in freshNow) ctx.c.skipped++
                continue
            }
            val subSrc = parsePath(sub.src)
            when (sub.itemKind) {
                OpItemKind.DIR_CREATE -> {
                    val subDst = if (sub.extra.isEmpty()) dst else dst.resolve(sub.extra)
                    if (Files.exists(subDst, LinkOption.NOFOLLOW_LINKS)) {
                        if (Files.isDirectory(subDst, LinkOption.NOFOLLOW_LINKS)) {
                            journal.updateItem(item.opId, sub.index, ItemState.DONE)
                            ctx.c.ok++
                        } else {
                            journal.updateItem(item.opId, sub.index, ItemState.RUNNING)
                            try {
                                // Back up the clashing file instead of deleting it outright.
                                replaceWithBackup(ctx, subDst) { Files.createDirectories(subDst) }
                                journal.updateItem(item.opId, sub.index, ItemState.DONE)
                                ctx.c.ok++
                            } catch (e: OperationCancelledException) {
                                throw e
                            } catch (e: Exception) {
                                journal.failItem(ctx, sub, e.message ?: OpMessage.DeleteFailed.encode())
                            }
                        }
                    } else {
                        journal.updateItem(item.opId, sub.index, ItemState.RUNNING)
                        try {
                            Files.createDirectories(subDst)
                            journal.updateItem(item.opId, sub.index, ItemState.DONE)
                            ctx.c.ok++
                        } catch (e: OperationCancelledException) {
                            throw e
                        } catch (e: IOException) {
                            journal.failItem(ctx, sub, e.message ?: "mkdir failed")
                        }
                    }
                    ctx.emptiedSourceDirs += sub.src
                }

                OpItemKind.FILE -> {
                    val subDst = if (sub.extra.isEmpty()) dst else dst.resolve(sub.extra)
                    mergeMoveFile(ctx, sub, subSrc, subDst, defaultPolicy)
                }

                else -> {}
            }
        }
        val subFailed = ctx.c.failed - failedBefore
        if (subFailed > 0) {
            journal.updateItem(item.opId, item.index, ItemState.FAILED, error = OpMessage.MergeSubFailed(subFailed).encode())
        } else {
            journal.updateItem(item.opId, item.index, ItemState.DONE, dst = dst.toString())
        }
    }

    private suspend fun mergeMoveFile(ctx: RunContext, item: OpItemRecord, src: Path, dst: Path, defaultPolicy: ConflictPolicy) {
        if (src == dst) {
            journal.skipItem(ctx, item, OpMessage.SameFile.encode())
            return
        }
        if (item.state == ItemState.RUNNING) {
            val recordedDst = item.dst.takeIf { it.isNotEmpty() && it != src.toString() } ?: dst.toString()
            if (moveAlreadyCompleted(item, src, parsePath(recordedDst))) {
                journal.updateItem(item.opId, item.index, ItemState.DONE, dst = recordedDst)
                ctx.c.ok++
                ctx.c.bytesDone += item.size
                return
            }
        }
        var effectiveDst = dst
        var replaceExisting = false
        if (Files.exists(dst, LinkOption.NOFOLLOW_LINKS)) {
            when (decide(ctx, ConflictRequest(src, dst, false), defaultPolicy)) {
                ConflictPolicy.REPLACE -> {
                    if (Files.isDirectory(dst, LinkOption.NOFOLLOW_LINKS)) {
                        journal.failItem(ctx, item, "refusing to replace a directory with a file")
                        return
                    }
                    replaceExisting = true
                }
                ConflictPolicy.KEEP_BOTH -> effectiveDst = uniqueName(dst, ctx)
                ConflictPolicy.SKIP -> {
                    journal.skipItem(ctx, item, OpMessage.DestinationExists().encode())
                    return
                }
                ConflictPolicy.ASK, ConflictPolicy.MERGE -> {
                    journal.skipItem(ctx, item, OpMessage.DestinationExists().encode())
                    return
                }
            }
        }
        journal.markRunning(ctx, item, dst = effectiveDst.toString())
        try {
            effectiveDst.parent?.let { Files.createDirectories(it) }
            moveReplacing(
                src,
                effectiveDst,
                replaceExisting,
                opId = item.opId,
                checkCancelled = cancelCheck,
                move = effectiveMove()
            )
            journal.updateItem(item.opId, item.index, ItemState.DONE, dst = effectiveDst.toString())
            ctx.c.ok++
            ctx.c.bytesDone += item.size
        } catch (e: OperationCancelledException) {
            throw e
        } catch (e: Exception) {
            journal.failItem(ctx, item, e.message ?: OpMessage.TransferFailed.encode())
        }
    }

    @Suppress("ThrowsCount")
    internal fun moveReplacing(
        src: Path,
        dst: Path,
        replaceExisting: Boolean,
        opId: String = "",
        checkCancelled: () -> Unit = {},
        move: (src: Path, dst: Path, replace: Boolean) -> Unit =
            { s, d, replace -> AtomicIO.moveAtomicOrFallback(s, d, replace) }
    ) {
        checkCancelled()
        if (!replaceExisting) {
            AtomicIO.moveNoReplace(src, dst)
            return
        }
        val backups = replaceBackups?.takeIf { opId.isNotEmpty() }
        val backup = dst.resolveSibling(".fm-replaced-" + UUID.randomUUID().toString().take(8))
        val backupId = backups?.prepare(opId, dst, backup)
        try {
            move(dst, backup, false)
        } catch (t: Throwable) {
            // The initial move failed: the PREPARED record would otherwise
            // linger in the store as an unrecoverable phantom backup.
            if (backupId != null) runCatching { backups!!.remove(opId, backup) }
            throw t
        }
        if (backupId != null) backups!!.markBackedUp(backupId)
        try {
            checkCancelled()
            move(src, dst, false)
        } catch (t: Throwable) {
            val restored = tryOrNull { move(backup, dst, false); true }
            if (restored != true) {
                t.addSuppressed(IOException("Rollback failed; original content kept at: $backup"))
                throw IOException("Replace failed and rollback failed; original content kept at: $backup", t)
            }
            if (backupId != null) backups!!.remove(opId, backup)
            throw t
        }
        AtomicIO.fsyncDirectory(dst.parent)
        tryOrNull { AtomicIO.deleteTree(backup) }
        if (backupId != null && !Files.exists(backup, LinkOption.NOFOLLOW_LINKS)) {
            backups!!.remove(opId, backup)
        }
    }

    private fun failGroup(ctx: RunContext, groupItems: List<OpItemRecord>, e: Exception) {
        groupItems.forEach {
            if (it.state != ItemState.DONE && it.state != ItemState.SKIPPED) {
                journal.failItem(ctx, it, e.message ?: OpMessage.DeleteFailed.encode())
            }
        }
    }

    @Suppress(
        "ReturnCount", "ComplexCondition", "LongMethod", "CyclomaticComplexMethod",
        "NestedBlockDepth", "ThrowsCount"
    )
    internal suspend fun runCopyGroup(ctx: RunContext, groupItems: List<OpItemRecord>, defaultPolicy: ConflictPolicy) {
        val record = ctx.record
        val root = groupItems.first()
        var rootDst = parsePath(root.dst)
        var skipWholeGroup = false
        var replaced: ReplacedFolder? = null
        val failedBefore = ctx.c.failed

        // Asked once, before anything is written: a started root is never re-asked.
        // Applies to every policy, not ASK only: a direct KEEP_BOTH/SKIP/REPLACE
        // call must not merge the folder silently.
        if (root.itemKind == OpItemKind.DIR_CREATE && root.state == ItemState.PENDING &&
            Files.isDirectory(rootDst, LinkOption.NOFOLLOW_LINKS)
        ) {
            val src = parsePath(root.src)
            when (decide(ctx, ConflictRequest(src, rootDst, true, canMerge = true), defaultPolicy)) {
                ConflictPolicy.MERGE -> Unit
                ConflictPolicy.REPLACE -> {
                    if (src.startsWith(rootDst)) {
                        failGroup(ctx, groupItems, IOException("refusing to replace a folder that contains the source"))
                        return
                    }
                    journal.markRunning(ctx, root)
                    try {
                        replaced = setAside(ctx, rootDst)
                        Files.createDirectories(rootDst)
                    } catch (e: OperationCancelledException) {
                        replaced?.let { keepReplacedBackupOnAbort(ctx, it) }
                        throw e
                    } catch (e: Exception) {
                        replaced?.let { settle(ctx, it, failed = true) }
                        failGroup(ctx, groupItems, e)
                        return
                    }
                }
                ConflictPolicy.KEEP_BOTH -> {
                    rootDst = uniqueName(rootDst, ctx)
                    // Every item follows the new root, so a resume cannot drift back.
                    groupItems.forEach {
                        val moved = if (it.extra.isEmpty() || it === root) rootDst else rootDst.resolve(it.extra)
                        journal.updateItem(record.id, it.index, it.state, dst = moved.toString())
                    }
                }
                ConflictPolicy.SKIP, ConflictPolicy.ASK -> skipWholeGroup = true
            }
        }

        if (root.itemKind == OpItemKind.DIR_CREATE && Files.exists(rootDst, LinkOption.NOFOLLOW_LINKS) &&
            !Files.isDirectory(rootDst, LinkOption.NOFOLLOW_LINKS)
        ) {
            when (decide(ctx, ConflictRequest(parsePath(root.src), rootDst, true), defaultPolicy)) {
                ConflictPolicy.REPLACE -> {
                    journal.markRunning(ctx, root)
                    try {
                        replaceWithBackup(ctx, rootDst) { Files.createDirectories(rootDst) }
                    } catch (e: OperationCancelledException) {
                        throw e
                    } catch (e: Exception) {
                        failGroup(ctx, groupItems, e)
                        return
                    }
                }
                ConflictPolicy.KEEP_BOTH -> {
                    rootDst = uniqueName(rootDst, ctx)
                    journal.updateItem(record.id, root.index, ItemState.PENDING, dst = rootDst.toString())
                }
                ConflictPolicy.SKIP, ConflictPolicy.ASK, ConflictPolicy.MERGE -> skipWholeGroup = true
            }
        }

        if (skipWholeGroup) {
            groupItems.forEach {
                if (it.state != ItemState.SKIPPED && it.state != ItemState.DONE) {
                    journal.skipItem(ctx, it, OpMessage.SkipGroup.encode())
                }
            }
            return
        }

        for (item in groupItems) {
            if (item.itemKind != OpItemKind.DIR_CREATE || item.state != ItemState.DONE) continue
            val rel = item.extra
            if (rel.isEmpty()) continue
            val dst = if (item.dst != rootDst.resolve(rel).toString()) parsePath(item.dst) else rootDst.resolve(rel)
            if (Files.exists(dst, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(dst, LinkOption.NOFOLLOW_LINKS)) {
                ctx.skippedDstPrefixes += rel
            }
        }

        val crossMove = record.kind == OpKind.MOVE
        if (crossMove && root.itemKind == OpItemKind.DIR_CREATE) {
            groupItems.forEach { item ->
                if (item.itemKind == OpItemKind.DIR_CREATE) ctx.emptiedSourceDirs += item.src
            }
        }

        val subtreeOverrides = ArrayList<Pair<String, Path>>()
        for (item in groupItems) {
            if (item.itemKind != OpItemKind.DIR_CREATE || item.state != ItemState.DONE || item.extra.isEmpty()) continue
            if (item.dst != rootDst.resolve(item.extra).toString()) {
                subtreeOverrides += item.extra to parsePath(item.dst)
            }
        }

        fun destinationOf(rel: String): Path {
            val override = subtreeOverrides
                .filter { rel == it.first || rel.startsWith(it.first + "/") }
                .maxByOrNull { it.first.length }
                ?: return if (rel.isEmpty()) rootDst else rootDst.resolve(rel)
            val rest = rel.removePrefix(override.first).removePrefix("/")
            return if (rest.isEmpty()) override.second else override.second.resolve(rest)
        }

        try {
            copyGroupItems(ctx, groupItems, defaultPolicy, crossMove, ::destinationOf, subtreeOverrides)
        } catch (e: OperationCancelledException) {
            // Kept backup must stay recoverable when the op is cancelled mid-copy.
            replaced?.let { keepReplacedBackupOnAbort(ctx, it) }
            throw e
        }
        replaced?.let { settle(ctx, it, ctx.c.failed > failedBefore) }
    }

    @Suppress("LongParameterList", "CyclomaticComplexMethod", "NestedBlockDepth", "LongMethod")
    private suspend fun copyGroupItems(
        ctx: RunContext,
        groupItems: List<OpItemRecord>,
        defaultPolicy: ConflictPolicy,
        crossMove: Boolean,
        destinationOf: (String) -> Path,
        subtreeOverrides: ArrayList<Pair<String, Path>>
    ) {
        val record = ctx.record
        for (item in groupItems) {
            cancelCheck()
            if (item.state == ItemState.DONE || item.state == ItemState.SKIPPED) continue
            val src = parsePath(item.src)
            when (item.itemKind) {
                OpItemKind.DIR_CREATE -> {
                    val rel = item.extra
                    if (ctx.destinationBlocked(rel)) {
                        journal.skipItem(ctx, item, OpMessage.SkipGroup.encode())
                        continue
                    }
                    val dst = destinationOf(rel)
                    if (Files.exists(dst, LinkOption.NOFOLLOW_LINKS)) {
                        if (!Files.isDirectory(dst, LinkOption.NOFOLLOW_LINKS)) {
                            when (decide(ctx, ConflictRequest(src, dst, true), defaultPolicy)) {
                                ConflictPolicy.REPLACE -> {
                                    journal.markRunning(ctx, item)
                                    try {
                                        // afterMove must create the replacement directory
                                        // BEFORE replaceWithBackup deletes the backup: an
                                        // empty afterMove used to drop the backup (and its
                                        // ReplaceBackupStore record) before the mkdir ran.
                                        replaceWithBackup(ctx, dst) { Files.createDirectories(dst) }
                                        journal.updateItem(record.id, item.index, ItemState.DONE)
                                        ctx.c.ok++
                                    } catch (e: OperationCancelledException) {
                                        throw e
                                    } catch (e: Exception) {
                                        journal.failItem(ctx, item, e.message ?: OpMessage.DeleteFailed.encode())
                                    }
                                }
                                ConflictPolicy.KEEP_BOTH -> {
                                    val alternative = uniqueName(dst, ctx)
                                    subtreeOverrides += rel to alternative
                                    try {
                                        Files.createDirectories(alternative)
                                        journal.updateItem(record.id, item.index, ItemState.DONE, dst = alternative.toString())
                                        ctx.c.ok++
                                    } catch (e: IOException) {
                                        subtreeOverrides.removeAll { it.first == rel }
                                        journal.failItem(ctx, item, e.message ?: "mkdir failed")
                                    }
                                }
                                else -> {
                                    ctx.skippedDstPrefixes += rel
                                    journal.skipItem(ctx, item, OpMessage.DestinationIsFile.encode())
                                }
                            }
                        } else {
                            // Destination directory already exists: the item is
                            // satisfied instead of staying PENDING forever.
                            journal.updateItem(record.id, item.index, ItemState.DONE)
                            ctx.c.ok++
                        }
                    } else {
                        journal.updateItem(record.id, item.index, ItemState.RUNNING)
                        try {
                            Files.createDirectories(dst)
                            journal.updateItem(record.id, item.index, ItemState.DONE)
                            ctx.c.ok++
                        } catch (e: OperationCancelledException) {
                            throw e
                        } catch (e: IOException) {
                            journal.failItem(ctx, item, e.message ?: "mkdir failed")
                        }
                    }
                }

                OpItemKind.FILE -> {
                    if (groupItems.size > 1 && ctx.destinationBlocked(item.extra)) {
                        journal.skipItem(ctx, item, OpMessage.SkipGroup.encode())
                        continue
                    }
                    val dst = if (groupItems.size == 1) {
                        parsePath(item.dst)
                    } else {
                        destinationOf(item.extra)
                    }
                    copyOne(ctx, item, src, dst, defaultPolicy, crossMove)
                }

                else -> {}
            }
        }
    }

    private class ReplacedFolder(val original: Path, val backup: Path)

    /**
     * After a cancelled copy, a registered backup stays on disk for recovery.
     * Without a store it is restored (or kept under a visible name).
     */
    private fun keepReplacedBackupOnAbort(ctx: RunContext, folder: ReplacedFolder) {
        if (replaceBackups != null) return
        val target = if (Files.exists(folder.original, LinkOption.NOFOLLOW_LINKS)) {
            uniqueName(folder.original, ctx)
        } else folder.original
        runCatching { AtomicIO.moveNoReplace(folder.backup, target) }
    }

    /** Moves the old folder aside; it is only deleted once the new one is complete. */
    private fun setAside(ctx: RunContext, dst: Path): ReplacedFolder {
        val backup = dst.resolveSibling(".fm-replaced-" + UUID.randomUUID().toString().take(8))
        val backupId = replaceBackups?.prepare(ctx.record.id, dst, backup)
        try {
            AtomicIO.moveNoReplace(dst, backup)
        } catch (t: Throwable) {
            if (backupId != null) runCatching { replaceBackups?.remove(ctx.record.id, backup) }
            throw t
        }
        if (backupId != null) replaceBackups?.markBackedUp(backupId)
        return ReplacedFolder(dst, backup)
    }

    private fun settle(ctx: RunContext, folder: ReplacedFolder, failed: Boolean) {
        if (failed) {
            // Something did not arrive: give the old folder back under a
            // visible name rather than deleting it.
            val visible = uniqueName(folder.original, ctx)
            if (tryOrNull { AtomicIO.moveNoReplace(folder.backup, visible); true } != true) return
        } else {
            tryOrNull { AtomicIO.deleteTree(folder.backup) }
        }
        if (!Files.exists(folder.backup, LinkOption.NOFOLLOW_LINKS)) {
            replaceBackups?.remove(ctx.record.id, folder.backup)
        }
    }

    private suspend fun copyOne(
        ctx: RunContext,
        item: OpItemRecord,
        src: Path,
        dst: Path,
        defaultPolicy: ConflictPolicy,
        crossMove: Boolean
    ) {
        val record = ctx.record
        val baseBytes = ctx.c.bytesDone
        fun report(delta: Long) {
            ctx.progress(item.index, src.fileName.toString(), baseBytes + delta)
        }

        if (ctx.record.kind == OpKind.MOVE && item.state == ItemState.RUNNING &&
            !Files.exists(src, LinkOption.NOFOLLOW_LINKS)
        ) {
            val recordedDst = item.dst.takeIf { it.isNotEmpty() } ?: dst.toString()
            // moveAlreadyCompleted also verifies the destination size: a
            // truncated/foreign file must not be accepted as the moved source.
            if (recordedDst != src.toString() && moveAlreadyCompleted(item, src, parsePath(recordedDst))) {
                journal.updateItem(record.id, item.index, ItemState.DONE)
                ctx.c.ok++
                ctx.c.bytesDone += item.size
                return
            }
        }

        if (src == dst) {
            if (ctx.record.kind == OpKind.COPY) {
                val alternative = uniqueName(dst, ctx)
                journal.updateItem(record.id, item.index, ItemState.RUNNING, dst = alternative.toString())
                try {
                    alternative.parent?.let { Files.createDirectories(it) }
                    AtomicIO.copyAtomic(src, alternative, replace = false, checkCancelled = cancelCheck)
                    journal.updateItem(record.id, item.index, ItemState.DONE, dst = alternative.toString())
                    ctx.c.ok++
                    ctx.c.bytesDone += item.size
                } catch (e: OperationCancelledException) {
                    throw e
                } catch (e: Exception) {
                    journal.failItem(ctx, item, e.message ?: OpMessage.CopyFailed.encode())
                }
            } else {
                journal.skipItem(ctx, item, OpMessage.SameFile.encode())
            }
            return
        }

        var effectiveDst = dst
        var replace = false
        if (Files.exists(dst, LinkOption.NOFOLLOW_LINKS)) {
            when (decide(ctx, ConflictRequest(src, dst, false), defaultPolicy)) {
                ConflictPolicy.REPLACE -> replace = true
                ConflictPolicy.KEEP_BOTH -> effectiveDst = uniqueName(dst, ctx)
                ConflictPolicy.SKIP -> {
                    journal.skipItem(ctx, item, OpMessage.DestinationExists().encode())
                    return
                }
                ConflictPolicy.ASK, ConflictPolicy.MERGE -> {
                    journal.skipItem(ctx, item, OpMessage.DestinationExists().encode())
                    return
                }
            }
        }

            journal.markRunning(ctx, item)
            try {
                effectiveDst.parent?.let { parent ->
                    // A missing parent must be created (Files.createDirectories
                    // below); an existing non-directory or a symlink-escaping
                    // ancestor still fails the item. Checked in that order so
                    // "parent does not exist yet" no longer reports DESTINATION_IS_FILE.
                    val parentIsRegularFile = Files.exists(parent, LinkOption.NOFOLLOW_LINKS) &&
                        !Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)
                    if (parentIsRegularFile || isUnderSymlinkAncestor(parent)) {
                        journal.failItem(ctx, item, OpMessage.DestinationIsFile.encode())
                        return
                    }
                    Files.createDirectories(parent)
                }
            if (crossMove) {
                AtomicIO.moveVerified(
                    src, effectiveDst, sameVolume = false, replace = replace,
                    onProgress = { delta -> report(delta) },
                    checkCancelled = cancelCheck,
                    dropPageCache = dropPageCache
                )
            } else {
                AtomicIO.copyAtomic(
                    src, effectiveDst, replace = replace,
                    onProgress = { delta -> report(delta) },
                    checkCancelled = cancelCheck,
                    preserveModifiedTime = true
                )
            }
            journal.updateItem(record.id, item.index, ItemState.DONE, dst = effectiveDst.toString())
            ctx.c.ok++
            ctx.c.bytesDone += item.size
        } catch (e: OperationCancelledException) {
            throw e
        } catch (e: SourceNotDeletedException) {
            journal.failItem(ctx, item, OpMessage.SourceNotDeleted.encode())
        } catch (e: Exception) {
            journal.failItem(ctx, item, e.message ?: OpMessage.CopyFailed.encode())
        }
    }

    private fun replaceWithBackup(ctx: RunContext, dst: Path, afterMove: () -> Unit = {}) {
        val backups = replaceBackups
        if (backups == null) {
            AtomicIO.deleteTree(dst, cancelCheck)
            afterMove()
            return
        }
        val backup = dst.resolveSibling(".fm-replaced-" + UUID.randomUUID().toString().take(8))
        val backupId = backups.prepare(ctx.record.id, dst, backup)
        try {
            AtomicIO.moveNoReplace(dst, backup)
        } catch (t: Throwable) {
            // The initial move failed: drop the PREPARED record instead of
            // leaving a phantom backup for recovery to trip over.
            runCatching { backups.remove(ctx.record.id, backup) }
            throw t
        }
        backups.markBackedUp(backupId)
        // If this throws, the backup stays on disk and in the store for recovery.
        afterMove()
        try {
            AtomicIO.deleteTree(backup, cancelCheck)
        } catch (e: OperationCancelledException) {
            throw e
        } catch (e: Exception) {
            return
        }
        if (!Files.exists(backup, LinkOption.NOFOLLOW_LINKS)) {
            backups.remove(ctx.record.id, backup)
        }
    }

    companion object {
        private const val MERGE_SUB_INDEX_BASE = Int.MAX_VALUE / 2
    }

    private suspend fun decide(
        ctx: RunContext,
        request: ConflictRequest,
        defaultPolicy: ConflictPolicy
    ): ConflictPolicy {
        if (defaultPolicy != ConflictPolicy.ASK) return defaultPolicy
        val remembered = if (request.canMerge) ctx.cachedFolderDecision else ctx.cachedDecision
        remembered?.let { return it.policy }
        val decision = resolveConflict(request)
        if (decision.applyToAll) {
            if (request.canMerge) ctx.cachedFolderDecision = decision else ctx.cachedDecision = decision
        }
        return decision.policy
    }

    private fun uniqueName(dst: Path, ctx: RunContext): Path {
        val parent = dst.parent ?: return dst
        val key = parent.toString()
        val taken = ctx.takenNames.getOrPut(key) { HashSet<String>() }
        taken.add(dst.fileName.toString().lowercase(java.util.Locale.ROOT))
        val unique = NameRules.uniqueName(dst.fileName.toString()) { candidate ->
            Files.exists(parent.resolve(candidate), LinkOption.NOFOLLOW_LINKS) ||
                !taken.add(candidate.lowercase(java.util.Locale.ROOT))
        }
        return parent.resolve(unique)
    }

}

private val allowedSymlinkTargets: List<Path> = listOf(
    java.nio.file.Paths.get("/storage"),
    java.nio.file.Paths.get("/mnt"),
    java.nio.file.Paths.get("/data/media")
)

private fun isUnderSymlinkAncestor(dir: Path): Boolean {
    var cur: Path? = dir.toAbsolutePath().normalize()
    while (cur != null && cur.parent != null) {
        if (Files.isSymbolicLink(cur)) {
            // Platform storage roots (/sdcard -> /storage/emulated/0) are
            // legitimate symlinks; a link escaping into app/system data is not.
            val target = runCatching { cur.toRealPath() }.getOrNull()
            if (target == null || allowedSymlinkTargets.none { target.startsWith(it) }) return true
        }
        cur = cur.parent
    }
    return false
}
