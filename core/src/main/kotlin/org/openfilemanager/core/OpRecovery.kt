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
        message: String = OpMessage.OpInterrupted.encode()
    ): Int {
        if (serviceBusy) return 0
        var n = 0
        for (op in ops) {
            if (op.state != OpState.RUNNING && op.state != OpState.INTERRUPTED) continue
            if (op.id in activeOpIds || isResumable(op)) continue
            runCatching { cleanupTemps(journal, op) }
            runCatching {
                val dirs = HashSet<Path>()
                for (item in journal.items(op.id)) {
                    val dst = Paths.get(item.dst)
                    if (op.kind == OpKind.EXTRACT) dirs.add(dst)
                    dst.parent?.let { dirs.add(it) }
                }
                for (dir in dirs) {
                    if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(dir)) continue
                    for (prefix in ALL_TEMP_PREFIXES) {
                        Files.newDirectoryStream(dir, "$prefix*").use { st ->
                            for (tmp in st) runCatching { AtomicIO.deleteTree(tmp) }
                        }
                    }
                }
            }
            journal.finishOp(op.id, OpState.CANCELLED, 0, 0, 1, message)
            n++
        }
        return n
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

    val LEFTOVER_TEMP_PREFIXES = arrayOf(
        ".fm-tmp-",
        ".fm-ren-",
        ".fm-view-"
    )

    val ALL_TEMP_PREFIXES = arrayOf(
        ".fm-tmp-",
        ".fm-extract-",
        ".fm-merge-",
        ".fm-tmp-zip-",
        ".fm-ren-",
        ".fm-view-"
    )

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
            val ops = runCatching { journal.ops() }.getOrDefault(null)
                ?: return emptyList()
            val byId = HashMap<String, OpRecord>(ops.size * 2)
            ops.forEach { byId[it.id] = it }
            val records = runCatching { backups.all() }.getOrDefault(emptyList())
            val referenced = HashMap<String, MutableList<ReplaceBackupStore.Record>>()
            for (rec in records) {
                referenced.getOrPut(rec.original) { ArrayList() }.add(rec)
            }
            val recordFiles = HashMap<String, MutableList<ReplaceBackupStore.Record>>()
            for (rec in records) {
                recordFiles.getOrPut(rec.backup) { ArrayList() }.add(rec)
            }
            for (rec in records) {
                if (rec.opId in activeOpIds) continue
                val op = byId[rec.opId]
                if (op != null &&
                    (op.state == OpState.RUNNING || op.state == OpState.INTERRUPTED)
                ) {
                    continue
                }
                if (op != null && op.state != OpState.FINISHED) {
                    continue
                }
                val original = parsePath(rec.original)
                val backup = parsePath(rec.backup)
                if (!Files.exists(backup, LinkOption.NOFOLLOW_LINKS)) {
                    runCatching { backups.remove(rec) }
                    continue
                }
                val originalExists = Files.exists(original, LinkOption.NOFOLLOW_LINKS)
                if (!originalExists) {
                    continue
                }
                if (runCatching { AtomicIO.deleteTree(backup); true }.getOrDefault(false)) {
                    removed.add(backup)
                    runCatching { backups.remove(rec) }
                }
            }
            val parents = HashSet<Path>()
            for (rec in records) {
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
                    val pathStr = orphan.toString()
                    val recs = recordFiles[pathStr]
                    if (recs.isNullOrEmpty()) {
                        if (runCatching { AtomicIO.deleteTree(orphan); true }.getOrDefault(false)) {
                            removed.add(orphan)
                        }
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
        val errors = ArrayList<String>()

        for (item in journal.items(opId)) {
            val from = parsePath(item.src)
            val temp = parsePath(item.extra)
            val to = parsePath(item.dst)
            val tempExists = Files.exists(temp, LinkOption.NOFOLLOW_LINKS)
            val fromExists = Files.exists(from, LinkOption.NOFOLLOW_LINKS)
            val toExists = Files.exists(to, LinkOption.NOFOLLOW_LINKS)

            try {
                when {
                    item.state == ItemState.DONE || toExists && !tempExists && !fromExists ->
                        leftAsIs++

                    tempExists -> {
                        if (complete && !toExists) {
                            AtomicIO.moveNoReplace(temp, to)
                            journal.updateItem(opId, item.index, ItemState.DONE)
                            finished++
                        } else {
                            AtomicIO.moveNoReplace(temp, from)
                            journal.updateItem(
                                opId, item.index, ItemState.SKIPPED,
                                error = if (toExists) OpMessage.DestinationExistsRestored.encode() else OpMessage.Cancelled.encode()
                            )
                            restored++
                        }
                    }

                    fromExists ->
                        if (complete && !toExists) {
                            AtomicIO.moveNoReplace(from, temp)
                            AtomicIO.moveNoReplace(temp, to)
                            journal.updateItem(opId, item.index, ItemState.DONE)
                            finished++
                        } else if (toExists) {
                            journal.updateItem(opId, item.index, ItemState.SKIPPED, error = OpMessage.DestinationExists().encode())
                            leftAsIs++
                        } else {
                            leftAsIs++
                        }

                    else -> {
                        journal.updateItem(opId, item.index, ItemState.SKIPPED, error = OpMessage.SourceMissing.encode())
                        leftAsIs++
                    }
                }
            } catch (e: IOException) {
                journal.updateItem(opId, item.index, ItemState.FAILED, error = e.message ?: "")
                errors += "${from.fileName}: ${e.message}"
            }
        }

        journal.finishOp(
            opId, OpState.FINISHED, finished, errors.size, leftAsIs,
            if (complete) OpMessage.RecoverySummary(finished, restored).encode()
            else OpMessage.UndoSummary(restored).encode()
        )
        return RenameRecovery(finished, restored, leftAsIs, errors)
    }
}
