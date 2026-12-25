package org.openfilemanager.app

import android.content.Context
import androidx.annotation.StringRes
import org.openfilemanager.core.OpMessage

/**
 * Maps typed [OpMessage]s (core) to localized string resources (app).
 * The `when` is exhaustive: adding an [OpMessage] case without a mapping
 * here fails compilation.
 */
object CoreMessageResolver {

    @StringRes
    private fun stringRes(msg: OpMessage): Int = when (msg) {
        is OpMessage.OpSummary -> R.string.core_op_summary
        is OpMessage.Extracted -> R.string.core_extracted
        is OpMessage.MergeSubFailed -> R.string.core_merge_sub_failed
        is OpMessage.RecoverySummary -> R.string.core_recovery_summary
        is OpMessage.UndoSummary -> R.string.core_undo_summary
        is OpMessage.PartReadFailed -> R.string.core_part_read_failed
        is OpMessage.SplitCorrupt -> R.string.core_split_corrupt
        is OpMessage.DestInsideSource -> R.string.core_dest_inside_source
        is OpMessage.DuplicateRootName -> R.string.core_duplicate_root_name
        is OpMessage.NoOperation -> R.string.core_no_operation
        is OpMessage.OpEmpty -> R.string.core_op_empty
        is OpMessage.DestinationExists -> R.string.core_destination_exists
        is OpMessage.OpActive -> R.string.core_op_active
        OpMessage.Cancelled -> R.string.core_op_cancelled
        OpMessage.Failed -> R.string.core_op_failed
        OpMessage.ArchiveCreated -> R.string.core_archive_created
        OpMessage.DeleteFailed -> R.string.core_delete_failed
        OpMessage.TransferFailed -> R.string.core_transfer_failed
        OpMessage.CopyFailed -> R.string.core_copy_failed
        OpMessage.CompressFailed -> R.string.core_compress_failed
        OpMessage.ExtractFailed -> R.string.core_extract_failed
        OpMessage.ResumeFailed -> R.string.core_resume_failed
        OpMessage.DestinationIsFile -> R.string.core_destination_is_file
        OpMessage.DestinationExistsRestored -> R.string.core_destination_exists_restored
        OpMessage.SourceMissing -> R.string.core_source_missing
        OpMessage.NotRenameOp -> R.string.core_not_rename_op
        OpMessage.OpInterrupted -> R.string.core_op_interrupted
        OpMessage.Timeout -> R.string.op_timeout_journal
        OpMessage.OpAlreadyFinished -> R.string.core_op_already_finished
        OpMessage.RenameRecoveredByEngine -> R.string.core_rename_recovered_by_engine
        OpMessage.BulkRename -> R.string.core_bulk_rename
        OpMessage.BulkRenameUndo -> R.string.core_bulk_rename_undo
        OpMessage.BulkRenameRolledBack -> R.string.core_bulk_rename_rolled_back
        OpMessage.NoItems -> R.string.core_no_items
        OpMessage.NoValidFiles -> R.string.core_no_valid_files
        OpMessage.SplitTooLarge -> R.string.core_split_too_large
        OpMessage.SamePath -> R.string.core_same_path
        OpMessage.SameFile -> R.string.core_same_file
        OpMessage.SkipGroup -> R.string.core_skip_group
        OpMessage.NoExtractLog -> R.string.core_no_extract_log
        OpMessage.DestExistsIncomplete -> R.string.core_dest_exists_incomplete
        OpMessage.FinishedDestMissing -> R.string.core_finished_dest_missing
        OpMessage.BothSourceAndBackupMissing -> R.string.core_both_missing
        OpMessage.BackupPreserved -> R.string.core_backup_preserved
        OpMessage.Symlink -> R.string.core_symlink
        OpMessage.SourceNotDeleted -> R.string.core_source_not_deleted
    }

    @StringRes
    private fun kindStringRes(kind: OpMessage.KindLabel): Int = when (kind) {
        OpMessage.KindLabel.COPY -> R.string.core_kind_copy
        OpMessage.KindLabel.MOVE -> R.string.core_kind_move
        OpMessage.KindLabel.DELETE -> R.string.core_kind_delete
        OpMessage.KindLabel.OPERATION -> R.string.core_kind_operation
    }

    fun resolve(context: Context, msg: OpMessage): String = try {
        val resId = stringRes(msg)
        when (msg) {
            is OpMessage.OpSummary -> context.getString(
                resId, context.getString(kindStringRes(msg.kind)), msg.ok, msg.failed, msg.skipped
            )
            is OpMessage.Extracted -> context.getString(resId, msg.count)
            is OpMessage.MergeSubFailed -> context.getString(resId, msg.count)
            is OpMessage.RecoverySummary -> context.getString(resId, msg.finished, msg.restored)
            is OpMessage.UndoSummary -> context.getString(resId, msg.restored)
            is OpMessage.PartReadFailed -> context.getString(resId, msg.name)
            is OpMessage.SplitCorrupt -> context.getString(resId, msg.reason)
            is OpMessage.DestInsideSource -> context.getString(resId, msg.source)
            is OpMessage.DuplicateRootName -> context.getString(resId, msg.name)
            is OpMessage.NoOperation -> context.getString(resId, msg.opId)
            is OpMessage.OpEmpty -> context.getString(resId, msg.opId)
            // These resources have no format placeholders; extra args are
            // ignored by getString (same as the old string-code resolver).
            is OpMessage.DestinationExists ->
                if (msg.detail != null) context.getString(resId, msg.detail) else context.getString(resId)
            is OpMessage.OpActive -> context.getString(resId)
            else -> context.getString(resId)
        }
    } catch (_: Throwable) {
        msg.encode()
    }

    /** Legacy entry point: journal/exception strings are decoded first. */
    fun resolve(context: Context, raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val msg = OpMessage.decode(raw) ?: return raw
        return resolve(context, msg)
    }
}
