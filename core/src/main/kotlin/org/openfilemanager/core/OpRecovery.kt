package org.openfilemanager.core

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths

data class RenameRecovery(
    val finished: Int,
    val restored: Int,
    val leftAsIs: Int,
    val errors: List<String>
)

// Recovery concerns stay together: one owner for journal-driven repair of
// interrupted operations, so the suppression keeps the single entry point clear.
@Suppress("TooManyFunctions")
object OpRecovery {

    fun recoverableOps(
        ops: List<OpRecord>,
        activeOpIds: Set<String> = emptySet(),
        serviceBusy: Boolean = false
    ): List<OpRecord> {
        if (serviceBusy) return emptyList()
        return ops.filter {
            (it.state == OpState.RUNNING || it.state == OpState.INTERRUPTED) &&
                it.id !in activeOpIds && isResumable(it)
        }
    }

    fun isResumable(op: OpRecord): Boolean = op.kind != OpKind.COMPRESS && op.kind != OpKind.EXTRACT

    fun abandonUnresumable(
        journal: OpJournal,
        ops: List<OpRecord>,
        activeOpIds: Set<String> = emptySet(),
        serviceBusy: Boolean = false,
        minAgeMs: Long = 60_000L
    ): Int {
        if (serviceBusy) return 0
        var n = 0
        for (op in ops) {
            if (op.state != OpState.RUNNING && op.state != OpState.INTERRUPTED) continue
            if (op.id in activeOpIds || isResumable(op)) continue
            runCatching { cleanupTemps(journal, op, minAgeMs = minAgeMs) }
            runCatching { sweepAbandonedTemps(journal, op, minAgeMs) }
            journal.finishOp(op.id, OpState.CANCELLED, 0, 0, 1, OpMessage.OpInterrupted.encode())
            n++
        }
        return n
    }

    private fun sweepAbandonedTemps(journal: OpJournal, op: OpRecord, minAgeMs: Long) {
        val dirs = HashSet<Path>()
        for (item in journal.items(op.id)) {
            if (item.dst.isEmpty()) continue
            val dst = Paths.get(item.dst)
            if (op.kind == OpKind.EXTRACT) dirs.add(dst)
            dst.parent?.let { dirs.add(it) }
        }
        val cutoff = System.currentTimeMillis() - minAgeMs
        for (dir in dirs) {
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(dir)) continue
            for (prefix in ALL_TEMP_PREFIXES) sweepTempDir(dir, prefix, cutoff, minAgeMs)
        }
    }

    private fun sweepTempDir(dir: Path, prefix: String, cutoff: Long, minAgeMs: Long) {
        Files.newDirectoryStream(dir, "$prefix*").use { st ->
            for (tmp in st) {
                // Never sweep temp files that may belong to a live operation.
                if (minAgeMs > 0 && runCatching {
                        Files.getLastModifiedTime(tmp).toMillis() > cutoff
                    }.getOrDefault(false)
                ) continue
                runCatching { AtomicIO.deleteTree(tmp) }
            }
        }
    }

    fun cleanupTemps(
        journal: OpJournal,
        op: OpRecord,
        parsePath: (String) -> Path = { Paths.get(it) },
        minAgeMs: Long = 0L
    ): Int {
        if (op.state != OpState.RUNNING && op.state != OpState.INTERRUPTED) return 0
        val cutoff = System.currentTimeMillis() - minAgeMs
        val parents = HashSet<Path>()
        for (item in journal.items(op.id)) {
            if (item.state == ItemState.DONE || item.state == ItemState.SKIPPED) continue
            if (item.itemKind != OpItemKind.FILE) continue
            parsePath(item.dst).parent?.let { parents.add(it) }
            parsePath(item.src).parent?.let { parents.add(it) }
        }
        var removed = 0
        for (parent in parents) {
            if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(parent)) continue
            for (prefix in LEFTOVER_TEMP_PREFIXES) {
                Files.newDirectoryStream(parent, "$prefix*").use { stream ->
                    for (tmp in stream) {
                        if (minAgeMs > 0 && runCatching {
                                Files.getLastModifiedTime(tmp).toMillis() > cutoff
                            }.getOrDefault(false)
                        ) continue
                        if (runCatching { AtomicIO.deleteTree(tmp); true }.getOrDefault(false)) removed++
                    }
                }
            }
        }
        return removed
    }

    // ".fm-ren-*" is deliberately absent from both lists: during a rename those
    // names hold the user's only copy. Only recoverRename may move them.
    val LEFTOVER_TEMP_PREFIXES = arrayOf(
        ".fm-tmp-",
        ".fm-view-"
    )

    val ALL_TEMP_PREFIXES = arrayOf(
        ".fm-tmp-",
        ".fm-extract-",
        ".fm-merge-",
        ".fm-tmp-zip-",
        ".fm-view-"
    )

    /**
     * Sweeps ONLY orphan backup files: on-disk files matching [backupPrefix]
     * that no store record registers. Registered records are decided
     * exclusively by [ReplaceBackupRecovery.reconcile], which always runs
     * before this in the recovery pass — re-deciding them here would
     * second-guess its keep/restore outcomes. The [journal] and
     * [activeOpIds] parameters are retained only for call-site
     * compatibility.
     */
    @Suppress("UnusedParameter", "NestedBlockDepth")
    fun cleanupReplacedBackups(
        journal: OpJournal,
        backups: ReplaceBackupStore,
        backupPrefix: String,
        activeOpIds: Set<String> = emptySet(),
        serviceBusy: Boolean = false,
        parsePath: (String) -> Path = { Paths.get(it) }
    ): List<Path> {
        if (serviceBusy) return emptyList()
        val removed = ArrayList<Path>()
        try {
            val records = runCatching { backups.all() }.getOrDefault(emptyList())
            val registeredFiles = HashSet<String>()
            val parents = HashSet<Path>()
            for (rec in records) {
                registeredFiles += rec.backup
                parsePath(rec.backup).parent?.let { parents.add(it) }
            }
            for (parent in parents) {
                if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS) ||
                    Files.isSymbolicLink(parent)
                ) continue
                val orphans = runCatching {
                    Files.newDirectoryStream(parent, "$backupPrefix*").use { st -> st.toList() }
                }.getOrDefault(emptyList())
                for (orphan in orphans) {
                    if (orphan.toString() in registeredFiles) continue
                    if (runCatching { AtomicIO.deleteTree(orphan); true }.getOrDefault(false)) {
                        removed.add(orphan)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return removed
    }

    fun cleanupJournalTmpFiles(dir: Path, minAgeMs: Long = 0L): Int {
        if (!Files.isDirectory(dir)) return 0
        val cutoff = System.currentTimeMillis() - minAgeMs
        var removed = 0
        runCatching {
            Files.newDirectoryStream(dir, ".fm-journal-*.tmp").use { stream ->
                for (tmp in stream) {
                    if (minAgeMs > 0 && runCatching {
                            Files.getLastModifiedTime(tmp).toMillis() > cutoff
                        }.getOrDefault(false)
                    ) continue
                    if (runCatching { Files.deleteIfExists(tmp); true }.getOrDefault(false)) removed++
                }
            }
        }
        return removed
    }

    private enum class RenamePosition { SOURCE, TEMP, TARGET, MISSING }

    private class RenameEntry(
        val index: Int,
        val from: Path,
        val temp: Path,
        val to: Path,
        val start: RenamePosition
    )

    private fun exists(path: Path): Boolean = Files.exists(path, LinkOption.NOFOLLOW_LINKS)

    private fun positionOf(state: ItemState, from: Path, temp: Path, to: Path): RenamePosition {
        if (exists(temp)) return RenamePosition.TEMP
        val movedOn = state == ItemState.DONE || state == ItemState.RUNNING
        return when {
            movedOn && exists(to) -> RenamePosition.TARGET
            exists(from) -> RenamePosition.SOURCE
            exists(to) -> RenamePosition.TARGET
            else -> RenamePosition.MISSING
        }
    }

    /**
     * Finishes ([complete]) or reverts an interrupted bulk rename. Every item
     * that is not where it should end up is first parked under its temp name,
     * so chains and swaps (1 -> 2, 2 -> 3) never block each other.
     */
    @Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth", "ReturnCount")
    fun recoverRename(
        journal: OpJournal,
        opId: String,
        complete: Boolean,
        parsePath: (String) -> Path = { Paths.get(it) }
    ): RenameRecovery {
        val record = journal.op(opId)
            ?: return RenameRecovery(0, 0, 0, listOf(OpMessage.NoOperation(opId).encode()))
        if (record.kind != OpKind.RENAME) return RenameRecovery(0, 0, 0, listOf(OpMessage.NotRenameOp.encode()))

        var finished = 0
        var restored = 0
        var leftAsIs = 0
        var stranded = false
        val errors = ArrayList<String>()
        val goal = if (complete) RenamePosition.TARGET else RenamePosition.SOURCE

        // Classify everything before the first move changes what exists.
        val entries = ArrayList<RenameEntry>()
        for (item in journal.items(opId)) {
            if (item.extra.isEmpty()) {
                // An empty temp path would resolve to the process CWD.
                journal.updateItem(opId, item.index, ItemState.FAILED, error = "MISSING_TEMP_PATH")
                errors += "item ${item.index}: missing temp path"
                continue
            }
            val from = parsePath(item.src)
            val temp = parsePath(item.extra)
            val to = parsePath(item.dst)
            entries += RenameEntry(item.index, from, temp, to, positionOf(item.state, from, temp, to))
        }

        fun fail(entry: RenameEntry, e: IOException) {
            journal.updateItem(opId, entry.index, ItemState.FAILED, error = e.message ?: "")
            errors += "${entry.from.fileName}: ${e.message}"
        }

        val parked = ArrayList<RenameEntry>()
        for (entry in entries) {
            when (entry.start) {
                goal -> {
                    if (complete) {
                        journal.updateItem(opId, entry.index, ItemState.DONE)
                    } else {
                        journal.updateItem(opId, entry.index, ItemState.SKIPPED, error = OpMessage.Cancelled.encode())
                    }
                    leftAsIs++
                }
                RenamePosition.MISSING -> {
                    journal.updateItem(opId, entry.index, ItemState.SKIPPED, error = OpMessage.SourceMissing.encode())
                    leftAsIs++
                }
                RenamePosition.TEMP -> parked += entry
                else -> try {
                    journal.updateItem(opId, entry.index, ItemState.RUNNING)
                    val current = if (entry.start == RenamePosition.SOURCE) entry.from else entry.to
                    AtomicIO.moveNoReplace(current, entry.temp)
                    parked += entry
                } catch (e: IOException) {
                    fail(entry, e)
                }
            }
        }

        // Fallbacks run after every goal move, so they never take a needed name.
        val blocked = ArrayList<RenameEntry>()
        for (entry in parked) {
            val target = if (complete) entry.to else entry.from
            if (exists(target)) {
                blocked += entry
                continue
            }
            try {
                AtomicIO.moveNoReplace(entry.temp, target)
                if (complete) {
                    journal.updateItem(opId, entry.index, ItemState.DONE)
                    finished++
                } else {
                    journal.updateItem(opId, entry.index, ItemState.SKIPPED, error = OpMessage.Cancelled.encode())
                    restored++
                }
            } catch (e: IOException) {
                stranded = true
                fail(entry, e)
            }
        }
        for (entry in blocked) {
            val fallback = if (complete) entry.from else entry.to
            try {
                AtomicIO.moveNoReplace(entry.temp, fallback)
                if (complete && entry.start == RenamePosition.SOURCE) {
                    journal.updateItem(
                        opId, entry.index, ItemState.SKIPPED,
                        error = OpMessage.DestinationExists().encode()
                    )
                    leftAsIs++
                } else {
                    journal.updateItem(
                        opId, entry.index, ItemState.SKIPPED,
                        error = OpMessage.DestinationExistsRestored.encode()
                    )
                    restored++
                }
            } catch (e: IOException) {
                stranded = true
                fail(entry, e)
            }
        }

        // A file still under its temp name keeps the operation recoverable.
        if (!stranded) {
            journal.finishOp(
                opId, OpState.FINISHED, finished, errors.size, leftAsIs,
                if (complete) OpMessage.RecoverySummary(finished, restored).encode()
                else OpMessage.UndoSummary(restored).encode()
            )
        }
        return RenameRecovery(finished, restored, leftAsIs, errors)
    }
}
