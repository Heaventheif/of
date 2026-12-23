package org.openfilemanager.core

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpMessageTest {

    private val sep = OpMessage.ARG_SEP

    @Test
    fun `encode produces the legacy wire form`() {
        assertEquals("OP_CANCELLED", OpMessage.Cancelled.encode())
        assertEquals("EXTRACTED${sep}7", OpMessage.Extracted(7).encode())
        assertEquals(
            "OP_SUMMARY${sep}COPY${sep}2${sep}1${sep}0",
            OpMessage.OpSummary(OpMessage.KindLabel.COPY, 2, 1, 0).encode()
        )
        assertEquals(
            "RECOVERY_SUMMARY${sep}3${sep}4",
            OpMessage.RecoverySummary(3, 4).encode()
        )
    }

    @Test
    fun `decode reads golden legacy journal strings`() {
        // Strings exactly as the previous version wrote them to the journal.
        val cases: Map<String, OpMessage> = mapOf(
            "OP_CANCELLED" to OpMessage.Cancelled,
            "TRANSFER_FAILED" to OpMessage.TransferFailed,
            "SAME_FILE" to OpMessage.SameFile,
            "EXTRACTED" to OpMessage.Extracted(0),
            "EXTRACTED${sep}12" to OpMessage.Extracted(12),
            "MERGE_SUB_FAILED${sep}5" to OpMessage.MergeSubFailed(5),
            "PART_READ_FAILED${sep}part-0001.zip" to OpMessage.PartReadFailed("part-0001.zip"),
            "SPLIT_CORRUPT${sep}too small" to OpMessage.SplitCorrupt("too small"),
            "DEST_INSIDE_SOURCE${sep}/a/b" to OpMessage.DestInsideSource("/a/b"),
            "DUPLICATE_ROOT_NAME${sep}x.txt" to OpMessage.DuplicateRootName("x.txt"),
            "NO_OPERATION${sep}op-9" to OpMessage.NoOperation("op-9"),
            "OP_EMPTY${sep}op-9" to OpMessage.OpEmpty("op-9"),
            "OP_ACTIVE${sep}op-9" to OpMessage.OpActive("op-9"),
            "RECOVERY_SUMMARY${sep}3${sep}4" to OpMessage.RecoverySummary(3, 4),
            "UNDO_SUMMARY${sep}2" to OpMessage.UndoSummary(2),
            "DESTINATION_EXISTS" to OpMessage.DestinationExists(null),
            "DESTINATION_EXISTS${sep}/dst/file" to OpMessage.DestinationExists("/dst/file"),
            "OP_SUMMARY${sep}MOVE${sep}4${sep}1${sep}2" to
                OpMessage.OpSummary(OpMessage.KindLabel.MOVE, 4, 1, 2),
            // Bulk-rename kind labels exactly as RenameCoordinator wrote them
            // before the typed OpMessage cases existed.
            "BULK_RENAME" to OpMessage.BulkRename,
            "BULK_RENAME_UNDO" to OpMessage.BulkRenameUndo,
            "BULK_RENAME_ROLLED_BACK" to OpMessage.BulkRenameRolledBack,
            "OP_SUMMARY${sep}WHATEVER${sep}1${sep}0${sep}0" to
                OpMessage.OpSummary(OpMessage.KindLabel.OPERATION, 1, 0, 0)
        )
        for ((raw, expected) in cases) {
            assertEquals(expected, OpMessage.decode(raw), "decode($raw)")
        }
    }

    @Test
    fun `round trip preserves every message shape`() {
        val samples: List<OpMessage> = listOf(
            OpMessage.Cancelled,
            OpMessage.Extracted(3),
            OpMessage.DestinationExists(),
            OpMessage.DestinationExists("/x"),
            OpMessage.OpActive(),
            OpMessage.OpActive("op-1"),
            OpMessage.SplitCorrupt("bad"),
            OpMessage.RecoverySummary(1, 2),
            OpMessage.OpSummary(OpMessage.KindLabel.DELETE, 0, 5, 1),
            OpMessage.BulkRename,
            OpMessage.BulkRenameUndo,
            OpMessage.BulkRenameRolledBack
        )
        for (sample in samples) {
            assertEquals(sample, OpMessage.decode(sample.encode()), "round trip $sample")
        }
    }

    @Test
    fun `unknown and empty strings do not decode`() {
        assertNull(OpMessage.decode(null))
        assertNull(OpMessage.decode(""))
        assertNull(OpMessage.decode("SOME_FUTURE_CODE${sep}1"))
        assertNull(OpMessage.decode("plain human message"))
    }

    @Test
    fun `journal written with typed messages reads back as legacy strings`() {
        val dir = Files.createTempDirectory("ofm-opmessage-journal").resolve("j")
        val journal = FileOpJournal(dir)
        val opId = "op-golden"
        journal.startOp(
            OpRecord(
                id = opId, kind = OpKind.COPY, state = OpState.RUNNING,
                sources = listOf("/src"), targetDir = "/dst",
                createdAt = System.currentTimeMillis(),
                conflictPolicy = ConflictPolicy.SKIP.name
            ),
            listOf(
                OpItemRecord(
                    opId, 0, OpItemKind.FILE, ItemState.PENDING, "/src", "/dst"
                )
            )
        )
        journal.finishOp(
            opId, OpState.FINISHED, 2, 1, 0,
            OpMessage.OpSummary(OpMessage.KindLabel.COPY, 2, 1, 0).encode()
        )
        val reread = FileOpJournal(dir).op(opId) ?: error("op missing after reread")
        assertEquals(
            "OP_SUMMARY${sep}COPY${sep}2${sep}1${sep}0", reread.message,
            "on-disk journal message stays in the legacy form"
        )
        assertEquals(
            OpMessage.OpSummary(OpMessage.KindLabel.COPY, 2, 1, 0),
            OpMessage.decode(reread.message)
        )
        assertTrue(journal.ops().any { it.id == opId })
    }
}
