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
    val takenNames = HashMap<String, MutableSet<String>>()
    val emptiedSourceDirs = ArrayList<String>()
    val skippedDstPrefixes = ArrayList<String>()

    fun destinationBlocked(rel: String): Boolean =
        skippedDstPrefixes.any { rel == it || rel.startsWith("$it/") }

    fun progress(itemIndex: Int, current: String, bytesDoneOverride: Long? = null) {
        onProgress(FileOpProgress(itemIndex, itemCount, bytesDoneOverride ?: c.bytesDone, bytesTotal, current))
    }
}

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
        if (srcIsDir && dstIsDir && defaultPolicy == ConflictPolicy.REPLACE) {
            mergeTreeMove(ctx, item, src, dst, defaultPolicy)
            return
        }
        var effectiveDst = dst
        var replaceExisting = false
        if (Files.exists(dst, LinkOption.NOFOLLOW_LINKS)) {
            when (decide(ctx, ConflictRequest(src, dst, srcIsDir), defaultPolicy)) {
                ConflictPolicy.REPLACE -> {
                    if (srcIsDir && dstIsDir) {
                        mergeTreeMove(ctx, item, src, dst, defaultPolicy)
                        return
                    }
                    if (dstIsDir) {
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
                ConflictPolicy.ASK -> {
                    journal.skipItem(ctx, item, OpMessage.DestinationExists().encode())
                    return
                }
            }
        }
        journal.markRunning(ctx, item)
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
                                AtomicIO.deleteTree(subDst, cancelCheck)
                                Files.createDirectories(subDst)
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
                ConflictPolicy.ASK -> {
                    journal.skipItem(ctx, item, OpMessage.DestinationExists().encode())
                    return
                }
            }
        }
        journal.markRunning(ctx, item)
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
        move(dst, backup, false)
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

    internal suspend fun runCopyGroup(ctx: RunContext, groupItems: List<OpItemRecord>, defaultPolicy: ConflictPolicy) {
        val record = ctx.record
        val root = groupItems.first()
        var rootDst = parsePath(root.dst)
        var skipWholeGroup = false

        if (root.itemKind == OpItemKind.DIR_CREATE && Files.exists(rootDst, LinkOption.NOFOLLOW_LINKS) &&
            !Files.isDirectory(rootDst, LinkOption.NOFOLLOW_LINKS)
        ) {
            when (decide(ctx, ConflictRequest(parsePath(root.src), rootDst, true), defaultPolicy)) {
                ConflictPolicy.REPLACE -> {
                    journal.markRunning(ctx, root)
                    try {
                        replaceWithBackup(ctx, rootDst)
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
                ConflictPolicy.SKIP -> skipWholeGroup = true
                ConflictPolicy.ASK -> skipWholeGroup = true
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
                                        replaceWithBackup(ctx, dst)
                                        Files.createDirectories(dst)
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
            if (recordedDst != src.toString() && Files.exists(parsePath(recordedDst), LinkOption.NOFOLLOW_LINKS)) {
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
                ConflictPolicy.ASK -> {
                    journal.skipItem(ctx, item, OpMessage.DestinationExists().encode())
                    return
                }
            }
        }

        journal.markRunning(ctx, item)
        try {
            effectiveDst.parent?.let { parent ->
                if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS) ||
                    isUnderSymlinkAncestor(parent)
                ) {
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

    private fun replaceWithBackup(ctx: RunContext, dst: Path) {
        val backups = replaceBackups
        if (backups == null) {
            AtomicIO.deleteTree(dst, cancelCheck)
            return
        }
        val backup = dst.resolveSibling(".fm-replaced-" + UUID.randomUUID().toString().take(8))
        val backupId = backups.prepare(ctx.record.id, dst, backup)
        AtomicIO.moveNoReplace(dst, backup)
        backups.markBackedUp(backupId)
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

    private fun isUnderSymlinkAncestor(dir: Path): Boolean {
        var cur = dir
        while (cur.fileName != null || cur.nameCount > 1) {
            if (Files.isSymbolicLink(cur)) return true
            cur = cur.parent ?: return false
        }
        return false
    }

    private suspend fun decide(
        ctx: RunContext,
        request: ConflictRequest,
        defaultPolicy: ConflictPolicy
    ): ConflictPolicy {
        if (defaultPolicy != ConflictPolicy.ASK) return defaultPolicy
        ctx.cachedDecision?.let { return it.policy }
        val decision = resolveConflict(request)
        if (decision.applyToAll) ctx.cachedDecision = decision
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

    companion object {
        private const val MERGE_SUB_INDEX_BASE = Int.MAX_VALUE / 2
    }
}
