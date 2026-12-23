package org.openfilemanager.app.usecase

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import org.openfilemanager.core.ConflictDecision
import org.openfilemanager.core.ConflictPolicy
import org.openfilemanager.core.ZipClash
import org.openfilemanager.core.ZipConflicts
import org.openfilemanager.core.ZipEditException
import org.openfilemanager.core.ZipLoad
import org.openfilemanager.core.ZipModel
import org.openfilemanager.core.ZipRewriter
import org.openfilemanager.core.ZipSource

class ZipItemTransfer(
    private val maxEntries: () -> Int = { ZipModel.DEFAULT_MAX_ENTRIES },
    private val loadModel: (Path) -> ZipLoad = { ZipModel.load(it, maxEntries()) },
    private val write: (ZipModel) -> Unit = { ZipRewriter.write(it) },
    private val pathOf: (String) -> Path = { File(it).toPath() },
) {

    sealed interface PasteOp {
        data class Transfer(val entries: List<String>, val into: String, val copy: Boolean) : PasteOp

        data class AddFromDisk(val paths: List<String>, val into: String) : PasteOp
    }

    sealed interface PasteDecision {
        data object NoEditableModel : PasteDecision

        data object FromOtherArchive : PasteDecision

        data class Paste(
            val op: PasteOp,
            val pendingSourceDeletes: Boolean,
        ) : PasteDecision
    }

    fun planPaste(
        model: ZipModel?,
        currentArchive: File,
        sourceArchive: String?,
        paths: List<String>,
        into: String,
        move: Boolean,
    ): PasteDecision {
        if (model == null) return PasteDecision.NoEditableModel
        if (sourceArchive != null) {
            if (File(sourceArchive) != currentArchive) return PasteDecision.FromOtherArchive
            return PasteDecision.Paste(PasteOp.Transfer(paths, into, copy = !move), pendingSourceDeletes = false)
        }
        return PasteDecision.Paste(PasteOp.AddFromDisk(paths, into), pendingSourceDeletes = move)
    }

    /** Asks about every name clash before [execute] changes the model. */
    suspend fun planConflicts(
        op: PasteOp,
        model: ZipModel,
        ask: suspend (ZipClash) -> ConflictDecision
    ): Map<String, ConflictPolicy> = when (op) {
        is PasteOp.Transfer -> ZipConflicts.planTransfer(model, op.entries, op.into, op.copy, ask)
        is PasteOp.AddFromDisk -> ZipConflicts.planAdd(model, op.into, op.paths.map(pathOf), ask)
    }

    /**
     * Returns the disk paths that are now completely inside the archive; only
     * those may be deleted afterwards when the paste was a move.
     */
    fun execute(op: PasteOp, model: ZipModel, decisions: Map<String, ConflictPolicy> = emptyMap()): List<String> =
        when (op) {
            is PasteOp.Transfer -> {
                model.transfer(op.entries, op.into, copy = op.copy) { decisions[it] ?: ConflictPolicy.KEEP_BOTH }
                emptyList()
            }
            is PasteOp.AddFromDisk -> {
                val bySource = op.paths.associateBy(pathOf)
                model.addAll(op.into, bySource.keys.toList(), decisions).map { bySource.getValue(it) }
            }
        }

    sealed interface MoveOutResult {
        data object Deleted : MoveOutResult
        data class Failed(val error: Throwable) : MoveOutResult
    }

    fun deleteMovedEntries(archive: Path, entries: List<String>): MoveOutResult {
        return try {
            val m = loadModel(archive).model
                ?: throw ZipEditException(ZipEditException.Reason.UNSUPPORTED, "read-only archive")
            m.delete(entries)
            write(m)
            MoveOutResult.Deleted
        } catch (t: Throwable) {
            MoveOutResult.Failed(t)
        }
    }

    fun extractEntryForView(model: ZipModel, entry: String, displayName: String, destFolder: File): File? {
        val target = File(destFolder, displayName)
        when (val src = model.get(entry)?.source) {
            is ZipSource.Original -> ZipRewriter.extractOne(model.archive, src.name, target.toPath(), model.charsetUsed())
            is ZipSource.External -> Files.copy(src.path, target.toPath())
            else -> return null
        }
        return target
    }
}
