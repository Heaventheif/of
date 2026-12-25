package org.openfilemanager.core

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.UUID

class OperationCancelledException : RuntimeException("operation cancelled")

class TargetInsideSourceException(message: String) : IOException(message)

/** MERGE is only an answer to a folder-on-folder question ([ConflictRequest.canMerge]). */
enum class ConflictPolicy { ASK, REPLACE, KEEP_BOTH, SKIP, MERGE }

data class ConflictDecision(val policy: ConflictPolicy, val applyToAll: Boolean)

data class ConflictRequest(
    val source: Path,
    val target: Path,
    val isDirectory: Boolean,
    /** Both sides are folders, so their contents can be merged. */
    val canMerge: Boolean = false
)

/**
 * Per-item conflict hook for archive direct placement ([ArchiveExtractor]
 * invoked with a non-null `placeSelectedDirectly` and policy ASK). Called
 * once for every selected item whose destination already exists. Throwing
 * [OperationCancelledException] aborts the whole placement; every item
 * placed so far is rolled back.
 */
fun interface ConflictResolver {
    fun resolve(request: ConflictRequest): ConflictDecision
}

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

@Suppress("LongParameterList")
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
    /** State written when the op is cancelled; a timeout reports INTERRUPTED instead. */
    private val cancelledState: () -> OpState = { OpState.CANCELLED },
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

    /**
     * Test seam: copies one file straight into [dst] (skipping batch()'s
     * target-dir mkdir and preflight), so journal-driven parent-directory
     * failure paths in copyOne can be exercised without pre-creating the
     * destination tree.
     */
    internal suspend fun copyGroupProbe(src: Path, dst: Path, opId: String = "probe"): FileOpStats {
        val items = listOf(
            OpItemRecord(
                opId = opId, index = 0, group = 0, itemKind = OpItemKind.FILE,
                state = ItemState.PENDING, src = src.toString(), dst = dst.toString(),
                extra = src.fileName.toString(), size = Files.size(src)
            )
        )
        val record = OpRecord(
            id = opId, kind = OpKind.COPY, state = OpState.RUNNING,
            sources = listOf(src.toString()), targetDir = dst.parent?.toString() ?: "",
            createdAt = System.currentTimeMillis(), totalBytes = Files.size(src),
            conflictPolicy = ConflictPolicy.SKIP.name
        )
        journal.startOp(record, items)
        return run(record, items, ConflictPolicy.SKIP)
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
            // Keep the counts already journaled item by item (L17): the
            // orchestrator's timeout abort outcome and recovery UI read them.
            val items = runCatching { journal.items(opId) }.getOrDefault(emptyList())
            val done = items.count { it.state == ItemState.DONE }
            val failed = items.count { it.state == ItemState.FAILED }
            val skipped = items.count { it.state == ItemState.SKIPPED }
            journal.finishOp(opId, cancelledState(), done, failed, skipped, OpMessage.Cancelled.encode())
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
