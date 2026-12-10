package org.openfilemanager.core

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.UUID

class OperationCancelledException : RuntimeException("operation cancelled")

class TargetInsideSourceException(message: String) : IOException(message)

enum class ConflictPolicy { ASK, REPLACE, KEEP_BOTH, SKIP }

data class ConflictDecision(val policy: ConflictPolicy, val applyToAll: Boolean)

data class ConflictRequest(
    val source: Path,
    val target: Path,
    val isDirectory: Boolean
)

data class FileOpProgress(
    val itemIndex: Int,
    val itemCount: Int,
    val bytesDone: Long,
    val bytesTotal: Long,
    val current: String
)

data class FileOpStats(val ok: Int, val failed: Int, val skipped: Int) {
    val total: Int get() = ok + failed + skipped
}

class FileOpEngine(
    private val journal: OpJournal,
    private val sameVolume: (Path, Path) -> Boolean = { a, b -> a.fileSystem == b.fileSystem },
    private val resolveConflict: suspend (ConflictRequest) -> ConflictDecision =
        { ConflictDecision(ConflictPolicy.SKIP, true) },
    private val onProgress: (FileOpProgress) -> Unit = {},
    private val isCancelled: () -> Boolean = { false },
    private val dropPageCache: (Path) -> Unit = {},
    private val maxEnumeratedItems: Int = DEFAULT_MAX_ENUMERATED_ITEMS,
    private val parsePath: (String) -> Path = { Paths.get(it) },
    private val replaceBackups: ReplaceBackupStore? = null,
    private val usableSpaceOf: (Path) -> Long? = { dir ->
        try {
            val v = java.io.File(dir.toString()).usableSpace
            if (v > 0L) v else null
        } catch (_: Exception) {
            null
        }
    }
) {
    private fun checkCancelled() {
        if (isCancelled()) throw OperationCancelledException()
    }

    private val treeEnumerator =
        OpTreeEnumerator(maxEnumeratedItems, sameVolume, cancelCheck = { checkCancelled() })

    private val transferExecutor = OpTransferExecutor(
        journal, treeEnumerator, maxEnumeratedItems, dropPageCache, resolveConflict, parsePath,
        cancelCheck = { checkCancelled() },
        replaceBackups = replaceBackups
    )

    /**
     * Test seam: overrides the physical move used by replace flows (backup,
     * replace, rollback). Production leaves it null so AtomicIO is used.
     */
    var moveStep: ((src: Path, dst: Path, replace: Boolean) -> Unit)? = null
        set(value) {
            field = value
            transferExecutor.moveOverride = value
        }

    private val deleteExecutor = OpDeleteExecutor(
        journal, parsePath, cancelCheck = { checkCancelled() }
    )

    private val recoveryCoordinator = OpRecoveryCoordinator(
        journal, transferExecutor, deleteExecutor, onProgress, parsePath,
        cancelCheck = { checkCancelled() }
    )

    suspend fun copy(sources: List<Path>, targetDir: Path, policy: ConflictPolicy, opId: String = newOpId()): FileOpStats =
        batch(OpKind.COPY, sources, targetDir, policy, opId)

    suspend fun move(sources: List<Path>, targetDir: Path, policy: ConflictPolicy, opId: String = newOpId()): FileOpStats =
        batch(OpKind.MOVE, sources, targetDir, policy, opId)

    suspend fun delete(sources: List<Path>, opId: String = newOpId()): FileOpStats =
        batch(OpKind.DELETE, sources, sources.firstOrNull()?.parent ?: parsePath("."), ConflictPolicy.SKIP, opId)

    suspend fun resume(opId: String, policy: ConflictPolicy): FileOpStats {
        if (!ACTIVE_OPS.add(opId)) {
            throw IOException(OpMessage.OpActive(opId).encode())
        }
        return try {
            recoveryCoordinator.resume(opId, policy)
        } finally {
            ACTIVE_OPS.remove(opId)
        }
    }

    private suspend fun batch(
        kind: OpKind,
        sources: List<Path>,
        targetDir: Path,
        policy: ConflictPolicy,
        opId: String
    ): FileOpStats {
        if (sources.isEmpty()) return FileOpStats(0, 0, 0)
        if (!ACTIVE_OPS.add(opId)) {
            throw IOException(OpMessage.OpActive(opId).encode())
        }
        try {
            val sources = sources.map { it.toAbsolutePath().normalize() }
            val targetDir = targetDir.toAbsolutePath().normalize()
            if (kind != OpKind.DELETE) {
                OpPathValidation.ensureTargetOutsideSources(targetDir, sources)
                Files.createDirectories(targetDir)
                OpPathValidation.ensureTargetOutsideSources(targetDir, sources)
            }
            val items = treeEnumerator.enumerate(opId, kind, sources, targetDir, lazySizes = kind == OpKind.MOVE)
            val totalBytes = saturatedSumOf(items.asSequence().map { it.size })
                ?: throw IOException("total size exceeds Long.MAX_VALUE bytes; operation refused")
            val needsCopyByGroup: (Int) -> Boolean = { group ->
                kind == OpKind.COPY || (kind == OpKind.MOVE &&
                    sources.getOrNull(group)?.let { !sameVolume(it, targetDir) } ?: true)
            }
            val requiredBytes = requiredBytes(kind, items, needsCopyByGroup)
                ?: throw IOException("required space exceeds Long.MAX_VALUE bytes; operation refused")
            val record = OpRecord(
                id = opId, kind = kind, state = OpState.RUNNING,
                sources = sources.map { it.toString() },
                targetDir = if (kind == OpKind.DELETE) "" else targetDir.toString(),
                createdAt = System.currentTimeMillis(),
                totalBytes = totalBytes,
                conflictPolicy = if (kind == OpKind.DELETE) ConflictPolicy.SKIP.name else policy.name
            )
            if (requiredBytes > 0L) {
                val avail = usableSpaceOf(targetDir)
                if (avail != null && insufficient(avail, requiredBytes)) {
                    throw IOException("insufficient space: need $requiredBytes bytes (+1 MiB headroom), have $avail")
                }
            }
            journal.startOp(record, items)
            return run(record, items, policy)
        } catch (e: OperationCancelledException) {
            journal.finishOp(opId, OpState.CANCELLED, 0, 0, 0, OpMessage.Cancelled.encode())
            throw e
        } catch (e: Exception) {
            runCatching { journal.finishOp(opId, OpState.INTERRUPTED, 0, 0, 0, e.message ?: OpMessage.Failed.encode()) }
            throw e
        } finally {
            ACTIVE_OPS.remove(opId)
        }
    }

    private suspend fun run(record: OpRecord, items: List<OpItemRecord>, defaultPolicy: ConflictPolicy): FileOpStats =
        recoveryCoordinator.run(record, items, defaultPolicy)

    internal fun moveReplacing(
        src: Path,
        dst: Path,
        replaceExisting: Boolean,
        checkCancelled: () -> Unit = {},
        move: (src: Path, dst: Path, replace: Boolean) -> Unit =
            moveStep ?: { s, d, replace -> AtomicIO.moveAtomicOrFallback(s, d, replace) }
    ) = transferExecutor.moveReplacing(src = src, dst = dst, replaceExisting = replaceExisting, checkCancelled = checkCancelled, move = move)

    companion object {
        private val ACTIVE_OPS: MutableSet<String> =
            java.util.concurrent.ConcurrentHashMap.newKeySet()

        const val DEFAULT_MAX_ENUMERATED_ITEMS = 500_000

        fun newOpId(): String = UUID.randomUUID().toString().take(8)

        internal fun insufficient(avail: Long, needed: Long): Boolean {
            val headroom = 1L shl 20
            return if (needed > Long.MAX_VALUE - headroom) {
                true
            } else {
                avail < needed + headroom
            }
        }

        internal fun saturatedSumOf(values: Sequence<Long>): Long? {
            var total = 0L
            for (v in values) {
                if (v < 0L || v > Long.MAX_VALUE - total) return null
                total += v
            }
            return total
        }

        internal fun saturatedSumCapped(values: Sequence<Long>): Long {
            var total = 0L
            for (v in values) {
                if (v <= 0L) continue
                total = if (v > Long.MAX_VALUE - total) Long.MAX_VALUE else total + v
            }
            return total
        }

        internal fun requiredBytes(
            kind: OpKind,
            items: List<OpItemRecord>,
            needsCopyByGroup: (Int) -> Boolean
        ): Long? {
            if (kind == OpKind.DELETE) return 0L
            var total = 0L
            for (item in items) {
                if (kind != OpKind.COPY && !needsCopyByGroup(item.group)) continue
                val size = item.size
                if (size < 0L || size > Long.MAX_VALUE - total) return null
                total += size
            }
            return total
        }
    }
}

internal inline fun <T> tryOrNull(block: () -> T): T? = try {
    block()
} catch (e: Exception) {
    null
}
