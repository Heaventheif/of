package org.openfilemanager.core

/**
 * Typed operation messages replacing the old string-code scheme
 * (string constants + `"sddd"` signature strings).
 *
 * Wire compatibility: [encode] produces exactly the strings the journal and
 * exception messages carried before (`CODE` or `CODE<US>arg1<US>arg2...`),
 * and [decode] reads those legacy strings back. Old journals therefore keep
 * loading; new code constructs typed values and encodes at the boundary.
 */
sealed interface OpMessage {

    /** Exact legacy wire form, safe to persist in the journal. */
    fun encode(): String

    enum class KindLabel(val code: String) {
        COPY("COPY"),
        MOVE("MOVE"),
        DELETE("DELETE"),
        OPERATION("OPERATION");

        companion object {
            fun fromCode(code: String): KindLabel = entries.firstOrNull { it.code == code } ?: OPERATION
        }
    }

    data object Cancelled : OpMessage { override fun encode(): String = "OP_CANCELLED" }
    data object Failed : OpMessage { override fun encode(): String = "OP_FAILED" }
    data object ArchiveCreated : OpMessage { override fun encode(): String = "ARCHIVE_CREATED" }
    data class Extracted(val count: Int) : OpMessage {
        override fun encode(): String = build("EXTRACTED", count)
    }
    data object DeleteFailed : OpMessage { override fun encode(): String = "DELETE_FAILED" }
    data object TransferFailed : OpMessage { override fun encode(): String = "TRANSFER_FAILED" }
    data object CopyFailed : OpMessage { override fun encode(): String = "COPY_FAILED" }
    data object CompressFailed : OpMessage { override fun encode(): String = "COMPRESS_FAILED" }
    data object ExtractFailed : OpMessage { override fun encode(): String = "EXTRACT_FAILED" }
    data object ResumeFailed : OpMessage { override fun encode(): String = "RESUME_FAILED" }
    data class PartReadFailed(val name: String) : OpMessage {
        override fun encode(): String = build("PART_READ_FAILED", name)
    }
    data class MergeSubFailed(val count: Int) : OpMessage {
        override fun encode(): String = build("MERGE_SUB_FAILED", count)
    }
    data class DestinationExists(val detail: String? = null) : OpMessage {
        override fun encode(): String =
            if (detail == null) "DESTINATION_EXISTS" else build("DESTINATION_EXISTS", detail)
    }
    data object DestinationIsFile : OpMessage { override fun encode(): String = "DESTINATION_IS_FILE" }
    data object DestinationExistsRestored : OpMessage { override fun encode(): String = "DESTINATION_EXISTS_RESTORED" }
    data object SourceMissing : OpMessage { override fun encode(): String = "SOURCE_MISSING" }
    data class NoOperation(val opId: String) : OpMessage {
        override fun encode(): String = build("NO_OPERATION", opId)
    }
    data object NotRenameOp : OpMessage { override fun encode(): String = "NOT_RENAME_OP" }
    data object OpInterrupted : OpMessage { override fun encode(): String = "OP_INTERRUPTED" }
    /** Durable timeout reason for INTERRUPTED journal records (M3): the
     *  journal stores the typed code, display localizes it. */
    data object Timeout : OpMessage { override fun encode(): String = "OP_TIMEOUT" }
    data object OpAlreadyFinished : OpMessage { override fun encode(): String = "OP_ALREADY_FINISHED" }
    data class OpEmpty(val opId: String) : OpMessage {
        override fun encode(): String = build("OP_EMPTY", opId)
    }
    data class OpActive(val opId: String = "") : OpMessage {
        override fun encode(): String =
            if (opId.isEmpty()) "OP_ACTIVE" else build("OP_ACTIVE", opId)
    }
    data object RenameRecoveredByEngine : OpMessage { override fun encode(): String = "RENAME_RECOVERED_BY_ENGINE" }
    data object BulkRename : OpMessage { override fun encode(): String = "BULK_RENAME" }
    data object BulkRenameUndo : OpMessage { override fun encode(): String = "BULK_RENAME_UNDO" }
    data object BulkRenameRolledBack : OpMessage { override fun encode(): String = "BULK_RENAME_ROLLED_BACK" }
    data object NoItems : OpMessage { override fun encode(): String = "NO_ITEMS" }
    data object NoValidFiles : OpMessage { override fun encode(): String = "NO_VALID_FILES" }
    data class SplitCorrupt(val reason: String) : OpMessage {
        override fun encode(): String = build("SPLIT_CORRUPT", reason)
    }
    data object SplitTooLarge : OpMessage { override fun encode(): String = "SPLIT_TOO_LARGE" }
    data object SamePath : OpMessage { override fun encode(): String = "SAME_PATH" }
    data object SameFile : OpMessage { override fun encode(): String = "SAME_FILE" }
    data object SkipGroup : OpMessage { override fun encode(): String = "SKIP_GROUP" }
    data object NoExtractLog : OpMessage { override fun encode(): String = "NO_EXTRACT_LOG" }
    data object DestExistsIncomplete : OpMessage { override fun encode(): String = "DEST_EXISTS_INCOMPLETE" }
    data object FinishedDestMissing : OpMessage { override fun encode(): String = "FINISHED_DEST_MISSING" }
    data object BothSourceAndBackupMissing : OpMessage { override fun encode(): String = "BOTH_MISSING" }
    data object BackupPreserved : OpMessage { override fun encode(): String = "BACKUP_PRESERVED" }
    data class RecoverySummary(val finished: Int, val restored: Int) : OpMessage {
        override fun encode(): String = build("RECOVERY_SUMMARY", finished, restored)
    }
    data class UndoSummary(val restored: Int) : OpMessage {
        override fun encode(): String = build("UNDO_SUMMARY", restored)
    }
    data object Symlink : OpMessage { override fun encode(): String = "SYMLINK" }
    data class DestInsideSource(val source: String) : OpMessage {
        override fun encode(): String = build("DEST_INSIDE_SOURCE", source)
    }
    data object SourceNotDeleted : OpMessage { override fun encode(): String = "SOURCE_NOT_DELETED" }
    data class DuplicateRootName(val name: String) : OpMessage {
        override fun encode(): String = build("DUPLICATE_ROOT_NAME", name)
    }
    data class OpSummary(
        val kind: KindLabel,
        val ok: Int,
        val failed: Int,
        val skipped: Int
    ) : OpMessage {
        override fun encode(): String = build("OP_SUMMARY", kind.code, ok, failed, skipped)
    }

    companion object {
        const val ARG_SEP: Char = '\u001F'

        private fun build(code: String, vararg args: Any?): String =
            code + ARG_SEP + args.joinToString(ARG_SEP.toString()) { it.toString() }

        /** Read both legacy journal strings and newly encoded ones. */
        fun decode(raw: String?): OpMessage? {
            if (raw.isNullOrEmpty()) return null
            val sepIdx = raw.indexOf(ARG_SEP)
            val code = if (sepIdx > 0) raw.substring(0, sepIdx) else raw
            val args = if (sepIdx > 0) raw.substring(sepIdx + 1).split(ARG_SEP) else emptyList()
            fun s(i: Int): String = args.getOrElse(i) { "" }
            fun d(i: Int): Int = s(i).toIntOrNull() ?: s(i).toLongOrNull()?.toInt() ?: 0
            return when (code) {
                "OP_CANCELLED" -> Cancelled
                "OP_FAILED" -> Failed
                "ARCHIVE_CREATED" -> ArchiveCreated
                "EXTRACTED" -> Extracted(d(0))
                "DELETE_FAILED" -> DeleteFailed
                "TRANSFER_FAILED" -> TransferFailed
                "COPY_FAILED" -> CopyFailed
                "COMPRESS_FAILED" -> CompressFailed
                "EXTRACT_FAILED" -> ExtractFailed
                "RESUME_FAILED" -> ResumeFailed
                "PART_READ_FAILED" -> PartReadFailed(s(0))
                "MERGE_SUB_FAILED" -> MergeSubFailed(d(0))
                "DESTINATION_EXISTS" -> DestinationExists(args.firstOrNull())
                "DESTINATION_IS_FILE" -> DestinationIsFile
                "DESTINATION_EXISTS_RESTORED" -> DestinationExistsRestored
                "SOURCE_MISSING" -> SourceMissing
                "NO_OPERATION" -> NoOperation(s(0))
                "NOT_RENAME_OP" -> NotRenameOp
                "OP_INTERRUPTED" -> OpInterrupted
                "OP_TIMEOUT" -> Timeout
                "OP_ALREADY_FINISHED" -> OpAlreadyFinished
                "OP_EMPTY" -> OpEmpty(s(0))
                "OP_ACTIVE" -> OpActive(s(0))
                "RENAME_RECOVERED_BY_ENGINE" -> RenameRecoveredByEngine
                "BULK_RENAME" -> BulkRename
                "BULK_RENAME_UNDO" -> BulkRenameUndo
                "BULK_RENAME_ROLLED_BACK" -> BulkRenameRolledBack
                "NO_ITEMS" -> NoItems
                "NO_VALID_FILES" -> NoValidFiles
                "SPLIT_CORRUPT" -> SplitCorrupt(s(0))
                "SPLIT_TOO_LARGE" -> SplitTooLarge
                "SAME_PATH" -> SamePath
                "SAME_FILE" -> SameFile
                "SKIP_GROUP" -> SkipGroup
                "NO_EXTRACT_LOG" -> NoExtractLog
                "DEST_EXISTS_INCOMPLETE" -> DestExistsIncomplete
                "FINISHED_DEST_MISSING" -> FinishedDestMissing
                "BOTH_MISSING" -> BothSourceAndBackupMissing
                "BACKUP_PRESERVED" -> BackupPreserved
                "RECOVERY_SUMMARY" -> RecoverySummary(d(0), d(1))
                "UNDO_SUMMARY" -> UndoSummary(d(0))
                "SYMLINK" -> Symlink
                "DEST_INSIDE_SOURCE" -> DestInsideSource(s(0))
                "SOURCE_NOT_DELETED" -> SourceNotDeleted
                "DUPLICATE_ROOT_NAME" -> DuplicateRootName(s(0))
                "OP_SUMMARY" -> OpSummary(KindLabel.fromCode(s(0)), d(1), d(2), d(3))
                else -> null
            }
        }
    }
}
