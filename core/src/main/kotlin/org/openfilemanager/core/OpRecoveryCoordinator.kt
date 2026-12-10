package org.openfilemanager.core

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

internal class OpRecoveryCoordinator(
    private val journal: OpJournal,
    private val transferExecutor: OpTransferExecutor,
    private val deleteExecutor: OpDeleteExecutor,
    private val onProgress: (FileOpProgress) -> Unit,
    private val parsePath: (String) -> Path,
    private val cancelCheck: () -> Unit
) {
    suspend fun resume(opId: String, policy: ConflictPolicy): FileOpStats {
        val record = journal.op(opId) ?: throw IOException(OpMessage.NoOperation(opId).encode())
        if (record.state != OpState.RUNNING && record.state != OpState.INTERRUPTED) {
            throw IOException(OpMessage.OpAlreadyFinished.encode())
        }
        val items = journal.items(opId)
        if (items.isEmpty()) throw IOException(OpMessage.OpEmpty(opId).encode())
        if (record.kind == OpKind.RENAME) throw IOException(OpMessage.RenameRecoveredByEngine.encode())
        val effectivePolicy = record.conflictPolicy
            .takeIf { it.isNotEmpty() }
            ?.let { runCatching { ConflictPolicy.valueOf(it) }.getOrNull() }
            ?: policy
        return try {
            run(record, items, effectivePolicy)
        } catch (e: OperationCancelledException) {
            journal.finishOp(opId, OpState.CANCELLED, 0, 0, 0, OpMessage.Cancelled.encode())
            throw e
        } catch (e: Exception) {
            journal.finishOp(opId, OpState.INTERRUPTED, 0, 0, 0, e.message ?: OpMessage.ResumeFailed.encode())
            throw e
        }
    }

    internal suspend fun run(record: OpRecord, items: List<OpItemRecord>, defaultPolicy: ConflictPolicy): FileOpStats {
        val ctx = RunContext(record, items.size, FileOpEngine.saturatedSumCapped(items.asSequence().map { it.size }), onProgress)

        items.forEach { item ->
            when (item.state) {
                ItemState.DONE -> { ctx.c.ok++; ctx.c.bytesDone += item.size }
                ItemState.SKIPPED -> ctx.c.skipped++
                else -> {}
            }
        }

        val groups = LinkedHashMap<Int, MutableList<OpItemRecord>>()
        items.forEach { groups.getOrPut(it.group) { ArrayList() }.add(it) }
        for (groupItems in groups.values) {
            cancelCheck()
            groupItems.sortBy { it.index }
            val root = groupItems.first()

            if (record.kind == OpKind.MOVE && root.itemKind == OpItemKind.DIR_CREATE) {
                groupItems.forEach { item ->
                    if (item.itemKind == OpItemKind.DIR_CREATE) ctx.emptiedSourceDirs += item.src
                }
            }

            val groupNeedsWork = groupItems.any { it.state != ItemState.DONE && it.state != ItemState.SKIPPED }
            if (groupNeedsWork) {
                when (root.itemKind) {
                    OpItemKind.TREE_DELETE -> deleteExecutor.runTreeDelete(ctx, root)
                    OpItemKind.TREE_MOVE -> transferExecutor.runTreeMove(ctx, root, defaultPolicy)
                    else -> transferExecutor.runCopyGroup(ctx, groupItems, defaultPolicy)
                }
            }
        }

        if (record.kind == OpKind.MOVE) {
            ctx.emptiedSourceDirs.sortedByDescending { it.length }.forEach { dir ->
                tryOrNull { Files.deleteIfExists(parsePath(dir)) }
            }
        }

        val stats = FileOpStats(ctx.c.ok, ctx.c.failed, ctx.c.skipped)
        journal.finishOp(
            record.id, OpState.FINISHED,
            stats.ok, stats.failed, stats.skipped,
            summaryMessage(record.kind, stats)
        )
        journal.prune()
        return stats
    }

    private fun summaryMessage(kind: OpKind, stats: FileOpStats): String {
        val label = when (kind) {
            OpKind.COPY -> OpMessage.KindLabel.COPY
            OpKind.MOVE -> OpMessage.KindLabel.MOVE
            OpKind.DELETE -> OpMessage.KindLabel.DELETE
            else -> OpMessage.KindLabel.OPERATION
        }
        return OpMessage.OpSummary(label, stats.ok, stats.failed, stats.skipped).encode()
    }
}
