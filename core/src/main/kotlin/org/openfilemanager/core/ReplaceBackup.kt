package org.openfilemanager.core

import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths

class ReplaceBackupStore(private val dir: Path) {

    data class Record(
        val opId: String,
        val original: String,
        val backup: String,
        val createdAt: Long,
        val backupId: String = "",
        val state: String = STATE_BACKED_UP
    )

    init {
        Files.createDirectories(dir)
    }

    private fun v2File(opId: String, backupId: String): Path {
        require(opId.all { it.isLetterOrDigit() || it == '-' }) { "bad op id" }
        require(backupId.all { it.isLetterOrDigit() || it == '-' }) { "bad backup id" }
        return dir.resolve("replace-$opId-$backupId.tsv")
    }

    private fun v1File(opId: String): Path {
        require(opId.all { it.isLetterOrDigit() || it == '-' }) { "bad op id" }
        return dir.resolve("replace-$opId.tsv")
    }

    fun prepare(opId: String, original: Path, backup: Path, createdAt: Long = System.currentTimeMillis()): String {
        val backupId = java.util.UUID.randomUUID().toString().take(12)
        writeRecord(
            Record(
                opId = opId, original = original.toString(), backup = backup.toString(),
                createdAt = createdAt, backupId = backupId, state = STATE_PREPARED
            )
        )
        return backupId
    }

    fun markBackedUp(backupId: String) {
        val rec = findByBackupId(backupId) ?: return
        if (rec.state == STATE_BACKED_UP) return
        writeRecord(rec.copy(state = STATE_BACKED_UP), overwrite = true)
    }

    private fun findByBackupId(backupId: String): Record? =
        all().firstOrNull { it.backupId == backupId && it.backupId.isNotEmpty() }

    fun record(opId: String, original: Path, backup: Path): Record {
        val rec = Record(
            opId = opId, original = original.toString(), backup = backup.toString(),
            createdAt = System.currentTimeMillis(),
            backupId = java.util.UUID.randomUUID().toString().take(12),
            state = STATE_BACKED_UP
        )
        writeRecord(rec)
        return rec
    }

    private fun writeRecord(rec: Record, overwrite: Boolean = false) {
        val target = if (rec.backupId.isEmpty()) v1File(rec.opId) else v2File(rec.opId, rec.backupId)
        if (!overwrite && Files.exists(target)) throw java.nio.file.FileAlreadyExistsException(target.toString())
        val line = if (rec.backupId.isEmpty()) {
            listOf("V1", Tsv.encode(rec.opId), Tsv.encode(rec.original), Tsv.encode(rec.backup), rec.createdAt.toString())
        } else {
            listOf(
                "V2", Tsv.encode(rec.opId), Tsv.encode(rec.backupId), Tsv.encode(rec.original),
                Tsv.encode(rec.backup), rec.createdAt.toString(), rec.state
            )
        }.joinToString("\t") + "\n"
        val tmp = dir.resolve(".fm-journal-${java.util.UUID.randomUUID()}.tmp")
        try {
            java.nio.channels.FileChannel.open(
                tmp, java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE
            ).use { ch ->
                ch.write(java.nio.ByteBuffer.wrap(line.toByteArray(StandardCharsets.UTF_8)))
                ch.force(true)
            }
            if (overwrite) {
                java.nio.file.Files.move(
                    tmp, target,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE
                )
            } else {
                Files.move(tmp, target)
            }
            AtomicIO.fsyncDirectory(dir)
        } catch (t: Throwable) {
            runCatching { Files.deleteIfExists(tmp) }
            throw t
        }
    }

    fun recordsFor(opId: String): List<Record> = all().filter { it.opId == opId }

    fun get(opId: String): Record? = recordsFor(opId).firstOrNull()

    fun all(): List<Record> {
        if (!Files.isDirectory(dir)) return emptyList()
        val records = ArrayList<Record>()
        Files.newDirectoryStream(dir, "replace-*.tsv").use { stream ->
            for (f in stream) {
                parse(f)?.let { records.add(it) }
            }
        }
        return records.sortedWith(compareBy({ it.createdAt }, { it.backup }))
    }

    fun remove(rec: Record) {
        val f = fileOf(rec) ?: return
        runCatching { Files.deleteIfExists(f) }
        AtomicIO.fsyncDirectory(dir)
    }

    fun remove(opId: String, backup: Path) {
        val rec = recordsFor(opId).firstOrNull { it.backup == backup.toString() } ?: return
        remove(rec)
    }

    private fun fileOf(rec: Record): Path? = when {
        rec.backupId.isNotEmpty() ->
            runCatching { v2File(rec.opId, rec.backupId) }.getOrNull()?.takeIf { Files.exists(it) }
        else ->
            runCatching { v1File(rec.opId) }.getOrNull()?.takeIf { Files.exists(it) }
    }

    private fun parse(f: Path): Record? = runCatching {
        val cols = String(Files.readAllBytes(f), StandardCharsets.UTF_8).trimEnd('\n').split('\t')
        when (cols.getOrNull(0)) {
            "V1" -> Record(
                opId = Tsv.decode(cols[1]),
                original = Tsv.decode(cols.getOrElse(2) { "" }),
                backup = Tsv.decode(cols.getOrElse(3) { "" }),
                createdAt = cols.getOrElse(4) { "0" }.toLongOrNull() ?: 0
            )
            "V2" -> Record(
                opId = Tsv.decode(cols[1]),
                backupId = Tsv.decode(cols.getOrElse(2) { "" }),
                original = Tsv.decode(cols.getOrElse(3) { "" }),
                backup = Tsv.decode(cols.getOrElse(4) { "" }),
                createdAt = cols.getOrElse(5) { "0" }.toLongOrNull() ?: 0,
                state = cols.getOrElse(6) { STATE_BACKED_UP }.ifEmpty { STATE_BACKED_UP }
            )
            else -> null
        }
    }.getOrNull()

    companion object {
        const val STATE_PREPARED = "PREPARED"
        const val STATE_BACKED_UP = "BACKED_UP"
    }
}

object ReplaceBackupRecovery {

    data class Outcome(
        val restored: List<String>,
        val removed: List<String>,
        val kept: List<String>,
        val errors: List<String>
    )

    fun reconcile(
        store: ReplaceBackupStore,
        journal: OpJournal,
        activeOpIds: Set<String> = emptySet(),
        parsePath: (String) -> Path = { Paths.get(it) }
    ): Outcome {
        val restored = ArrayList<String>()
        val removed = ArrayList<String>()
        val kept = ArrayList<String>()
        val errors = ArrayList<String>()

        val recs = store.all()
        val newestPerTarget = HashMap<String, ReplaceBackupStore.Record>()
        for (rec in recs) {
            if (rec.opId in activeOpIds) continue
            newestPerTarget["${rec.opId}\u0001${rec.original}"] = rec
        }

        for (rec in recs) {
            if (rec.opId in activeOpIds) continue
            try {
                reconcileOne(
                    rec, store, journal, parsePath,
                    isNewestForTarget = newestPerTarget["${rec.opId}\u0001${rec.original}"] === rec,
                    restored, removed, kept, errors
                )
            } catch (e: IOException) {
                kept += rec.opId
                errors += "${rec.opId}: ${e.message}"
            }
        }
        return Outcome(restored, removed, kept, errors)
    }

    private fun reconcileOne(
        rec: ReplaceBackupStore.Record,
        store: ReplaceBackupStore,
        journal: OpJournal,
        parsePath: (String) -> Path,
        isNewestForTarget: Boolean,
        restored: MutableList<String>,
        removed: MutableList<String>,
        kept: MutableList<String>,
        errors: MutableList<String>
    ) {
        val original = parsePath(rec.original)
        val backup = parsePath(rec.backup)
        val originalExists = Files.exists(original, LinkOption.NOFOLLOW_LINKS)
        val backupExists = Files.exists(backup, LinkOption.NOFOLLOW_LINKS)
        val op = runCatching { journal.op(rec.opId) }.getOrNull()

        if (!backupExists) {
            if (!originalExists) errors += OpMessage.BothSourceAndBackupMissing.encode()
            store.remove(rec)
            return
        }

        when {
            op == null -> {
                if (originalExists) {
                    keep(rec, kept, errors, OpMessage.NoExtractLog.encode())
                } else if (isNewestForTarget) {
                    AtomicIO.moveNoReplace(backup, original)
                    store.remove(rec)
                    restored += rec.opId
                } else {
                    keep(rec, kept, errors, SUPERSEDED_BACKUP)
                }
            }

            op.state == OpState.FINISHED -> {
                if (originalExists) {
                    AtomicIO.deleteTree(backup)
                    store.remove(rec)
                    removed += rec.opId
                } else {
                    keep(rec, kept, errors, OpMessage.FinishedDestMissing.encode())
                }
            }

            else -> {
                if (originalExists) {
                    keep(rec, kept, errors, OpMessage.DestExistsIncomplete.encode())
                } else if (isNewestForTarget) {
                    AtomicIO.moveNoReplace(backup, original)
                    store.remove(rec)
                    restored += rec.opId
                } else {
                    keep(rec, kept, errors, SUPERSEDED_BACKUP)
                }
            }
        }
    }

    private fun keep(
        rec: ReplaceBackupStore.Record,
        kept: MutableList<String>,
        errors: MutableList<String>,
        why: String
    ) {
        kept += rec.opId
        errors += OpMessage.BackupPreserved.encode()
        errors += "$why: ${rec.backup}"
    }

    private const val SUPERSEDED_BACKUP = "superseded backup of the same destination preserved"
}
