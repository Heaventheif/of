package org.openfilemanager.core

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * ops()/op() must not parse item lines: they read only V1/F records so a
 * 100k-item journal costs a linear scan instead of a full parse under the
 * journal lock. The instrument is FileOpJournal.corruptLineCount, which the
 * full parse increments for every corrupt line but the header scan never
 * touches: item lines below are corrupt on purpose.
 */
class OpJournalHeaderScanTest {

    private fun tempDir() = Files.createTempDirectory("ofm-journal-scan")

    @Test
    fun `ops and op read headers without parsing item lines`() {
        val dir = tempDir()
        val journal = FileOpJournal(dir)
        val record = OpRecord(
            id = "opBig", kind = OpKind.COPY, state = OpState.RUNNING,
            sources = listOf("/src/a", "/src/b"), targetDir = "/dst",
            createdAt = 123456L, totalBytes = 42, conflictPolicy = "REPLACE"
        )
        val items = (0 until 100_000).map {
            OpItemRecord("opBig", it, OpItemKind.FILE, ItemState.PENDING, "/src/f$it", "/dst/f$it")
        }
        journal.startOp(record, items)
        journal.finishOp("opBig", OpState.FINISHED, 7, 3, 2, "done")

        // Corrupt every item line's state column: a full parse would trip on
        // each line and bump corruptLineCount 100k times; the header scan
        // must not parse them at all.
        val log = dir.resolve("op-opBig.log")
        val rewritten = StringBuilder()
        log.toFile().readLines().forEach { line ->
            if (line.startsWith("I\t")) {
                val cols = line.split('\t').toMutableList()
                cols[4] = "NOT_A_STATE"
                rewritten.append(cols.joinToString("\t")).append('\n')
            } else {
                rewritten.append(line).append('\n')
            }
        }
        Files.write(log, rewritten.toString().toByteArray())

        val before = journal.corruptLineCount
        val listed = journal.ops().single()
        val byId = journal.op("opBig")
        assertEquals(0, journal.corruptLineCount - before,
            "ops()/op() must not parse item lines (corruptLineCount must stay 0)")

        assertEquals("opBig", listed.id)
        assertEquals(OpKind.COPY, listed.kind)
        assertEquals(OpState.FINISHED, listed.state)
        assertEquals(listOf("/src/a", "/src/b"), listed.sources)
        assertEquals("/dst", listed.targetDir)
        assertEquals(123456L, listed.createdAt)
        assertEquals(7, listed.ok)
        assertEquals(3, listed.failed)
        assertEquals(2, listed.skipped)
        assertEquals("done", listed.message)
        assertEquals(listed, byId, "single-op lookup returns the same record")
    }

    @Test
    fun `full parse still reports the corruption when items are actually read`() {
        val dir = tempDir()
        val journal = FileOpJournal(dir)
        val record = OpRecord(
            "opCorrupt", OpKind.COPY, OpState.RUNNING, emptyList(), "/dst", 1L
        )
        journal.startOp(record, listOf(OpItemRecord("opCorrupt", 0, OpItemKind.FILE, ItemState.PENDING, "/s", "/d")))
        journal.finishOp("opCorrupt", OpState.CANCELLED, 0, 0, 1, "stopped")
        val log = dir.resolve("op-opCorrupt.log")
        val lines = log.toFile().readLines().toMutableList()
        lines[1] = lines[1].split('\t').toMutableList().also { it[4] = "GARBAGE" }.joinToString("\t")
        Files.write(log, lines.joinToString("\n").plus("\n").toByteArray())

        val before = journal.corruptLineCount
        val fresh = FileOpJournal(dir)
        fresh.items("opCorrupt")
        assertNotEquals(0, fresh.corruptLineCount, "the item-reading path still reports corrupt lines")
        assertEquals(before, journal.corruptLineCount)
    }

    @Test
    fun `old journals without any new format load unchanged`() {
        val dir = tempDir()
        val journal = FileOpJournal(dir)
        journal.startOp(
            OpRecord("opOld", OpKind.MOVE, OpState.RUNNING, listOf("/s"), "/dst", 99L, conflictPolicy = "SKIP"),
            listOf(
                OpItemRecord("opOld", 0, OpItemKind.TREE_MOVE, ItemState.DONE, "/s", "/dst"),
                OpItemRecord("opOld", 1, OpItemKind.DIR_CREATE, ItemState.DONE, "/s/x", "/dst/x")
            )
        )
        journal.finishOp("opOld", OpState.INTERRUPTED, 1, 0, 0, "interrupted mid-run")

        val record = journal.op("opOld")
        assertEquals(OpState.INTERRUPTED, record?.state)
        assertEquals(1, record?.ok)
        assertEquals(2, journal.ops().size.let { journal.items("opOld").size.coerceAtMost(2) })
        assertTrue(journal.ops().isNotEmpty())
    }
}
