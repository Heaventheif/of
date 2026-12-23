package org.openfilemanager.core

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TempCleanupTest {

    private fun tempDir(): Path = Files.createTempDirectory("ofm-temp-test")

    private fun seedOp(
        journal: OpJournal,
        opId: String,
        state: OpState = OpState.INTERRUPTED,
        vararg itemSpecs: Triple<String, String, ItemState>
    ) {
        journal.startOp(
            OpRecord(
                id = opId, kind = OpKind.COPY, state = OpState.RUNNING,
                sources = listOf("/src"), targetDir = "/dst",
                createdAt = System.currentTimeMillis()
            ),
            itemSpecs.mapIndexed { i, (src, dst, st) ->
                OpItemRecord(opId, i, OpItemKind.FILE, st, src, dst)
            }
        )
        itemSpecs.forEachIndexed { i, (_, _, st) ->
            if (st != ItemState.PENDING) journal.updateItem(opId, i, st)
        }
        if (state != OpState.RUNNING) journal.finishOp(opId, state, 0, 0, 0)
    }

    @Test
    fun `batch-rename temps hold user data and are never cleaned`() {
        val root = tempDir()
        val work = Files.createDirectories(root.resolve("work"))
        val journal = FileOpJournal(root.resolve("journal"))
        seedOp(
            journal, "opR", OpState.INTERRUPTED,
            Triple(work.resolve("a.txt").toString(), work.resolve("b.txt").toString(), ItemState.PENDING)
        )
        val renTemp = Files.createFile(work.resolve(".fm-ren-opR-0"))
        val userFile = Files.createFile(work.resolve("userfile.txt"))

        val removed = OpRecovery.cleanupTemps(journal, journal.op("opR")!!)

        assertEquals(0, removed)
        assertTrue(Files.exists(renTemp), ".fm-ren-* may be the only copy of a user file")
        assertTrue(Files.exists(userFile))
    }

    @Test
    fun `fm-view temps are cleaned but fm-ren-case files are preserved`() {
        val root = tempDir()
        val work = Files.createDirectories(root.resolve("work"))
        val journal = FileOpJournal(root.resolve("journal"))
        seedOp(
            journal, "opA", OpState.INTERRUPTED,
            Triple(work.resolve("a.txt").toString(), work.resolve("b.txt").toString(), ItemState.PENDING)
        )
        val renCase = Files.createFile(work.resolve(".fm-ren-case-abc"))
        val view = Files.createFile(work.resolve(".fm-view-123"))
        val userFile = Files.createFile(work.resolve("userfile.txt"))

        val removed = OpRecovery.cleanupTemps(journal, journal.op("opA")!!)

        assertEquals(1, removed, "only the .fm-view-* orphan must be removed")
        assertTrue(Files.exists(renCase), ".fm-ren-case-* holds a user file")
        assertFalse(Files.exists(view))
        assertTrue(Files.exists(userFile), "regular user files must never be touched")
    }

    @Test
    fun `orphaned temps are cleaned for abandoned unresumable op via ALL_TEMP_PREFIXES`() {
        val root = tempDir()
        val work = Files.createDirectories(root.resolve("work"))
        val journal = FileOpJournal(root.resolve("journal"))
        journal.startOp(
            OpRecord(
                id = "opE", kind = OpKind.EXTRACT, state = OpState.RUNNING,
                sources = listOf("/archive.zip"), targetDir = work.toString(),
                createdAt = System.currentTimeMillis()
            ),
            listOf(OpItemRecord("opE", 0, OpItemKind.FILE, ItemState.PENDING, "e.txt", work.resolve("e.txt").toString()))
        )
        journal.finishOp("opE", OpState.INTERRUPTED, 0, 0, 0)

        val extractTmp = Files.createDirectories(work.resolve(".fm-extract-abcd"))
        Files.createFile(extractTmp.resolve("inner.txt"))
        val viewTmp = Files.createFile(work.resolve(".fm-view-99"))
        val mergeTmp = Files.createDirectories(work.resolve(".fm-merge-11"))

        val n = OpRecovery.abandonUnresumable(
            journal, journal.ops(), emptySet(), serviceBusy = false, minAgeMs = 0
        )

        assertEquals(1, n, "the extract op must be abandoned")
        assertFalse(Files.exists(extractTmp), ".fm-extract-* must be swept")
        assertFalse(Files.exists(viewTmp), ".fm-view-* must be swept")
        assertFalse(Files.exists(mergeTmp), ".fm-merge-* must be swept")
        assertEquals(OpState.CANCELLED, journal.op("opE")!!.state)
    }

    @Test
    fun `active operation temp files are preserved`() {
        val root = tempDir()
        val work = Files.createDirectories(root.resolve("work"))
        val journal = FileOpJournal(root.resolve("journal"))
        seedOp(
            journal, "opLive", OpState.RUNNING,
            Triple(work.resolve("live-src").toString(), work.resolve("live-dst").toString(), ItemState.RUNNING)
        )
        val liveTmp = Files.createFile(work.resolve(".fm-tmp-live"))

        val n = OpRecovery.abandonUnresumable(
            journal, journal.ops(), activeOpIds = setOf("opLive"), serviceBusy = false
        )
        assertEquals(0, n, "active op must not be abandoned")
        assertTrue(Files.exists(liveTmp), "active op's temp file must survive the sweep")

        val backups = ReplaceBackupStore(root.resolve("replace-backups"))
        val original = work.resolve("live-dst.txt")
        val backup = work.resolve(".fm-replaced-live")
        Files.writeString(original, "new")
        Files.writeString(backup, "original")
        backups.record("opLive", original, backup)
        val removed = OpRecovery.cleanupReplacedBackups(
            journal, backups, ".fm-replaced-", activeOpIds = setOf("opLive")
        )
        assertTrue(removed.isEmpty(), "active op's backup must be preserved")
        assertTrue(Files.exists(backup))
    }

    @Test
    fun `referenced replacement backup of recoverable op is preserved`() {
        val root = tempDir()
        val work = Files.createDirectories(root.resolve("work"))
        val journal = FileOpJournal(root.resolve("journal"))
        seedOp(
            journal, "opR", OpState.INTERRUPTED,
            Triple(work.resolve("s").toString(), work.resolve("d").toString(), ItemState.PENDING)
        )
        val backups = ReplaceBackupStore(root.resolve("replace-backups"))
        val original = work.resolve("d.txt")
        val backup = work.resolve(".fm-replaced-1a2b")
        Files.writeString(original, "new content")
        Files.writeString(backup, "original content")
        backups.record("opR", original, backup)

        val removed = OpRecovery.cleanupReplacedBackups(
            journal, backups, ".fm-replaced-", activeOpIds = emptySet()
        )

        assertTrue(removed.isEmpty(), "recoverable op's backup must be preserved, got $removed")
        assertTrue(Files.exists(backup), "backup file must still exist")
    }

    @Test
    fun `referenced backup of FINISHED op with intact destination is cleaned with record`() {
        val root = tempDir()
        val work = Files.createDirectories(root.resolve("work"))
        val journal = FileOpJournal(root.resolve("journal"))
        seedOp(
            journal, "opF", OpState.FINISHED,
            Triple(work.resolve("s").toString(), work.resolve("d").toString(), ItemState.DONE)
        )
        val backups = ReplaceBackupStore(root.resolve("replace-backups"))
        val original = work.resolve("d.txt")
        val backup = work.resolve(".fm-replaced-3c4d")
        Files.writeString(original, "final content")
        Files.writeString(backup, "old content")
        backups.record("opF", original, backup)

        // Production recovery order (OpsCenter): reconcile decides REGISTERED
        // records — FINISHED op with intact destination means the backup is
        // dispensable and its record goes — then the sweep only handles
        // on-disk orphans.
        val outcome = ReplaceBackupRecovery.reconcile(backups, journal)
        val swept = OpRecovery.cleanupReplacedBackups(journal, backups, ".fm-replaced-")

        assertTrue("opF" in outcome.removed, "dispensable backup of finished op must be deleted by reconcile")
        assertTrue(swept.isEmpty(), "nothing left to sweep after reconcile")
        assertFalse(Files.exists(backup))
        assertTrue(Files.exists(original), "destination must be untouched")
        assertTrue(backups.get("opF") == null, "stale record must be removed from store")
    }

    @Test
    fun `backup of FINISHED op with missing destination is preserved as only copy`() {
        val root = tempDir()
        val work = Files.createDirectories(root.resolve("work"))
        val journal = FileOpJournal(root.resolve("journal"))
        seedOp(
            journal, "opM", OpState.FINISHED,
            Triple(work.resolve("s").toString(), work.resolve("d").toString(), ItemState.DONE)
        )
        val backups = ReplaceBackupStore(root.resolve("replace-backups"))
        val original = work.resolve("d.txt")
        val backup = work.resolve(".fm-replaced-5e6f")
        Files.writeString(backup, "only remaining copy of user data")

        val removed = OpRecovery.cleanupReplacedBackups(journal, backups, ".fm-replaced-")

        assertTrue(removed.isEmpty(), "backup that may be the only copy must be preserved")
        assertTrue(Files.exists(backup))
    }

    @Test
    fun `unreferenced orphan backup file is cleaned`() {
        val root = tempDir()
        val work = Files.createDirectories(root.resolve("work"))
        val journal = FileOpJournal(root.resolve("journal"))
        // Recoverable (INTERRUPTED) op with its destination intact: reconcile
        // preserves its record, and the orphan sweep only runs where store
        // records still exist — an unregistered .fm-replaced-* anywhere else
        // may be the only copy of user data and must stay untouched.
        seedOp(
            journal, "opO", OpState.INTERRUPTED,
            Triple(work.resolve("s").toString(), work.resolve("d").toString(), ItemState.PENDING)
        )
        val backups = ReplaceBackupStore(root.resolve("replace-backups"))
        val original = work.resolve("d.txt")
        val referencedBackup = work.resolve(".fm-replaced-ref")
        val orphanBackup = work.resolve(".fm-replaced-orphan")
        Files.writeString(original, "content")
        Files.writeString(referencedBackup, "recorded")
        Files.writeString(orphanBackup, "unrecorded garbage")
        backups.record("opO", original, referencedBackup)

        // Production recovery order (OpsCenter): reconcile first, then sweep.
        val outcome = ReplaceBackupRecovery.reconcile(backups, journal)
        val removed = OpRecovery.cleanupReplacedBackups(journal, backups, ".fm-replaced-")

        assertTrue("opO" in outcome.kept, "recoverable op's backup record is preserved by reconcile")
        assertTrue(orphanBackup.toString() in removed.map { it.toString() },
            "unreferenced orphan backup must be removed")
        assertFalse(Files.exists(orphanBackup))
        assertTrue(Files.exists(referencedBackup), "registered backup of the recoverable op survives the sweep")
    }

    @Test
    fun `stale journal tmp files are removed and valid journal files survive`() {
        val root = tempDir()
        val journalDir = Files.createDirectories(root.resolve("journal"))
        val journal = FileOpJournal(journalDir)
        seedOp(journal, "opJ", OpState.FINISHED,
            Triple("/s", "/d", ItemState.DONE))

        val staleTmp = Files.createFile(journalDir.resolve(".fm-journal-deadbeef.tmp"))
        val freshTmp = Files.createFile(journalDir.resolve(".fm-journal-live.tmp"))
        Files.setAttribute(freshTmp, "lastModifiedTime",
            java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()))
        Files.setAttribute(staleTmp, "lastModifiedTime",
            java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 3_600_000))

        val removedNow = OpRecovery.cleanupJournalTmpFiles(journalDir)
        assertEquals(2, removedNow, "both tmp files are stale for a fresh journal instance")
        assertFalse(Files.exists(staleTmp))
        assertFalse(Files.exists(freshTmp))
        assertTrue(Files.exists(journalDir.resolve("op-opJ.log")),
            "valid journal log files must never be deleted")

        val liveTmp = Files.createFile(journalDir.resolve(".fm-journal-writing.tmp"))
        assertEquals(0, OpRecovery.cleanupJournalTmpFiles(journalDir, minAgeMs = 60_000))
        assertTrue(Files.exists(liveTmp), "a just-created tmp may belong to a live writer")
        Files.setAttribute(liveTmp, "lastModifiedTime",
            java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 120_000))
        assertEquals(1, OpRecovery.cleanupJournalTmpFiles(journalDir, minAgeMs = 60_000))
        assertFalse(Files.exists(liveTmp))
    }

    @Test
    fun `cleanup never touches files outside the swept parent directories`() {
        val root = tempDir()
        val work = Files.createDirectories(root.resolve("work"))
        val other = Files.createDirectories(root.resolve("other"))
        val journal = FileOpJournal(root.resolve("journal"))
        seedOp(
            journal, "opX", OpState.INTERRUPTED,
            Triple(work.resolve("a.txt").toString(), work.resolve("b.txt").toString(), ItemState.PENDING)
        )
        val outsideTmp = Files.createFile(other.resolve(".fm-view-777"))
        val lookAlike = Files.createFile(work.resolve("fm-view-not-a-temp"))

        OpRecovery.cleanupTemps(journal, journal.op("opX")!!)

        assertTrue(Files.exists(outsideTmp), "files outside the op's directories must never be touched")
        assertTrue(Files.exists(lookAlike), "non-matching names must be untouched")
    }

    @Test
    fun `symbolic link parent directory is skipped by cleanup`() {
        val root = tempDir()
        val real = Files.createDirectories(root.resolve("real"))
        val linked = Files.createDirectories(root.resolve("entry"))
        val journal = FileOpJournal(root.resolve("journal"))
        val link = Files.createSymbolicLink(root.resolve("link"), linked)
        seedOp(
            journal, "opS", OpState.INTERRUPTED,
            Triple(real.resolve("a").toString(), real.resolve("b").toString(), ItemState.PENDING),
            Triple(link.resolve("c").toString(), link.resolve("d").toString(), ItemState.PENDING)
        )
        val tmpInLinked = Files.createFile(linked.resolve(".fm-view-55"))

        OpRecovery.cleanupTemps(journal, journal.op("opS")!!)

        assertTrue(Files.exists(tmpInLinked),
            "temp reachable only through a symlinked parent must NOT be cleaned (symlink safety)")
    }

    @Test
    fun `repeated cleanup is idempotent`() {
        val root = tempDir()
        val work = Files.createDirectories(root.resolve("work"))
        val journal = FileOpJournal(root.resolve("journal"))
        seedOp(
            journal, "opI", OpState.INTERRUPTED,
            Triple(work.resolve("a.txt").toString(), work.resolve("b.txt").toString(), ItemState.PENDING)
        )
        val tmp = Files.createFile(work.resolve(".fm-view-x"))

        val first = OpRecovery.cleanupTemps(journal, journal.op("opI")!!)
        val second = OpRecovery.cleanupTemps(journal, journal.op("opI")!!)
        val third = OpRecovery.cleanupTemps(journal, journal.op("opI")!!)

        assertEquals(1, first)
        assertEquals(0, second, "second run must remove nothing")
        assertEquals(0, third, "third run must remove nothing")
        assertFalse(Files.exists(tmp))
    }

    @Test
    fun `abandon sweep keeps fresh temps and removes stale ones`() {
        val root = tempDir()
        val work = Files.createDirectories(root.resolve("work"))
        val journal = FileOpJournal(root.resolve("journal"))
        journal.startOp(
            OpRecord(
                id = "opG", kind = OpKind.EXTRACT, state = OpState.RUNNING,
                sources = listOf("/a.zip"), targetDir = work.toString(),
                createdAt = System.currentTimeMillis()
            ),
            listOf(OpItemRecord("opG", 0, OpItemKind.FILE, ItemState.PENDING, "e", work.resolve("e").toString()))
        )
        journal.finishOp("opG", OpState.INTERRUPTED, 0, 0, 0)
        val fresh = Files.createFile(work.resolve(".fm-view-fresh"))
        val stale = Files.createFile(work.resolve(".fm-view-stale"))
        Files.setAttribute(
            stale, "lastModifiedTime",
            java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 120_000)
        )

        OpRecovery.abandonUnresumable(journal, journal.ops(), minAgeMs = 60_000)

        assertTrue(Files.exists(fresh), "fresh temp may belong to a concurrent operation")
        assertFalse(Files.exists(stale), "stale temp must be swept")
    }

    @Test
    fun `backup with no journal record is preserved`() {
        val root = tempDir()
        val work = Files.createDirectories(root.resolve("work"))
        val journal = FileOpJournal(root.resolve("journal"))
        val backups = ReplaceBackupStore(root.resolve("replace-backups"))
        val original = work.resolve("d.txt")
        val backup = work.resolve(".fm-replaced-missing")
        Files.writeString(original, "new")
        Files.writeString(backup, "old")
        backups.record("opGone", original, backup)

        val removed = OpRecovery.cleanupReplacedBackups(journal, backups, ".fm-replaced-")

        assertTrue(removed.isEmpty(), "missing journal record must never authorize deletion: $removed")
        assertTrue(Files.exists(backup), "backup is the only recovery source and must survive")
    }

    @Test
    fun `rename recovery ignores an item with empty temp path`() {
        val root = tempDir()
        val work = Files.createDirectories(root.resolve("work"))
        val journal = FileOpJournal(root.resolve("journal"))
        val from = work.resolve("from.txt")
        Files.writeString(from, "content")
        journal.startOp(
            OpRecord("opZ", OpKind.RENAME, OpState.RUNNING, listOf(from.toString()), "", 1L),
            listOf(
                OpItemRecord(
                    "opZ", 0, OpItemKind.FILE, ItemState.PENDING,
                    src = from.toString(), dst = work.resolve("to.txt").toString(), extra = ""
                )
            )
        )

        val outcome = OpRecovery.recoverRename(journal, "opZ", complete = false)

        assertEquals(ItemState.FAILED, journal.items("opZ").first().state)
        assertTrue(outcome.errors.isNotEmpty())
        assertTrue(Files.exists(from), "empty extra must never resolve to the CWD and move files there")
    }
}
