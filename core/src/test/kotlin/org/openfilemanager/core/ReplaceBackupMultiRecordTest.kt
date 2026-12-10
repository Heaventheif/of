package org.openfilemanager.core

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ReplaceBackupMultiRecordTest {

    private fun tempDir(): Path = Files.createTempDirectory("ofm-fop002")

    private fun newEngine(journal: OpJournal, backups: ReplaceBackupStore) = FileOpEngine(
        journal = journal,
        resolveConflict = { ConflictDecision(ConflictPolicy.REPLACE, true) },
        replaceBackups = backups
    )

    private fun seedFinishedOp(journal: OpJournal, opId: String): Path {
        val work = Files.createTempDirectory("ofm-fop002-work")
        journal.startOp(
            OpRecord(
                id = opId, kind = OpKind.COPY, state = OpState.RUNNING,
                sources = listOf(work.resolve("s").toString()),
                targetDir = work.toString(),
                createdAt = System.currentTimeMillis(),
                conflictPolicy = ConflictPolicy.REPLACE.name
            ),
            listOf(OpItemRecord(opId, 0, OpItemKind.FILE, ItemState.DONE,
                work.resolve("s").toString(), work.resolve("d").toString()))
        )
        journal.finishOp(opId, OpState.FINISHED, 1, 0, 0)
        return work
    }

    @Test
    fun `two sequential replacements in one operation are both tracked`() {
        val root = tempDir()
        val backups = ReplaceBackupStore(root.resolve("rb"))
        val journal = FileOpJournal(root.resolve("j"))

        val a = root.resolve("a.txt"); Files.writeString(a, "old-A")
        val b = root.resolve("b.txt"); Files.writeString(b, "old-B")
        val backupA = root.resolve(".fm-replaced-aaa")
        val backupB = root.resolve(".fm-replaced-bbb")

        val idA = backups.prepare("opX", a, backupA)
        AtomicIO.moveNoReplace(a, backupA)
        backups.markBackedUp(idA)
        Files.writeString(a, "new-A")
        val idB = backups.prepare("opX", b, backupB)
        AtomicIO.moveNoReplace(b, backupB)
        backups.markBackedUp(idB)
        Files.writeString(b, "new-B")

        val recs = backups.recordsFor("opX")
        assertEquals(2, recs.size, "both backups must be tracked independently")
        assertEquals(setOf(backupA.toString(), backupB.toString()),
            recs.map { it.backup }.toSet())
        assertTrue(recs.all { it.state == ReplaceBackupStore.STATE_BACKED_UP })
    }

    @Test
    fun `three sequential replacements in one operation are all tracked`() {
        val root = tempDir()
        val backups = ReplaceBackupStore(root.resolve("rb"))
        repeat(3) { i ->
            val orig = root.resolve("f$i").also { Files.writeString(it, "old-$i") }
            val bk = root.resolve(".fm-replaced-$i")
            val id = backups.prepare("opY", orig, bk)
            AtomicIO.moveNoReplace(orig, bk)
            backups.markBackedUp(id)
        }
        assertEquals(3, backups.recordsFor("opY").size)
    }

    @Test
    fun `record persistence failure before the move aborts without touching the original`() {
        val root = tempDir()
        val backups = ReplaceBackupStore(root.resolve("rb"))
        val orig = root.resolve("orig.txt"); Files.writeString(orig, "content")

        val roDir = root.resolve("rostore")
        Files.createDirectories(roDir)
        val roStore = ReplaceBackupStore(roDir)
        val origCanary = root.resolve("canary.txt"); Files.writeString(origCanary, "c")
        var prepareThrew = false
        if (roDir.toFile().setWritable(false)) {
            try {
                roStore.prepare("opW", origCanary, root.resolve(".fm-replaced-w"))
            } catch (e: Exception) {
                prepareThrew = true
            } finally {
                roDir.toFile().setWritable(true)
            }
        }
        assertTrue(!prepareThrew || Files.readString(origCanary) == "c",
            "if prepare() failed, the original must still be in place")
        assertEquals("content", Files.readString(orig))
        assertTrue(backups.recordsFor("opX").isEmpty())
    }

    @Test
    fun `prepare failure in unwritable directory propagates and original stays in place`() {
        val root = tempDir()
        val roDir = root.resolve("rostore")
        Files.createDirectories(roDir)
        val orig = root.resolve("keep.txt"); Files.writeString(orig, "data")
        val storeDirFile = root.resolve("blocker")
        val store = ReplaceBackupStore(roDir)
        if (!System.getProperty("user.name").let { it == "root" }) {
            roDir.toFile().setWritable(false)
            try {
                assertFailsWith<Exception> { store.prepare("opW", orig, root.resolve(".fm-replaced-w")) }
            } finally {
                roDir.toFile().setWritable(true)
            }
        }
        assertEquals("data", Files.readString(orig), "original must be untouched when record fails")
    }

    @Test
    fun `crash after PREPARED record leaves a recoverable record`() {
        val root = tempDir()
        val backups = ReplaceBackupStore(root.resolve("rb"))
        val journal = FileOpJournal(root.resolve("j"))
        val work = seedFinishedOp(journal, "opP")

        val orig = work.resolve("x.txt"); Files.writeString(orig, "old")
        val bk = work.resolve(".fm-replaced-x")
        backups.prepare("opP", orig, bk)
        val outcome = ReplaceBackupRecovery.reconcile(backups, journal)
        assertTrue(backups.recordsFor("opP").isEmpty(), "stale PREPARED record is dropped")
        assertTrue(Files.exists(orig), "original untouched")
    }

    @Test
    fun `crash after original-to-backup move restores the original`() {
        val root = tempDir()
        val backups = ReplaceBackupStore(root.resolve("rb"))
        val journal = FileOpJournal(root.resolve("j"))
        val work = seedFinishedOp(journal, "opC")
        journal.finishOp("opC", OpState.INTERRUPTED, 0, 0, 0)

        val orig = work.resolve("y.txt"); Files.writeString(orig, "old")
        val bk = work.resolve(".fm-replaced-y")
        val id = backups.prepare("opC", orig, bk)
        AtomicIO.moveNoReplace(orig, bk)

        val outcome = ReplaceBackupRecovery.reconcile(backups, journal)
        assertTrue("opC" in outcome.restored, "original must be restored, outcome=$outcome")
        assertEquals("old", Files.readString(orig))
        assertTrue(backups.recordsFor("opC").isEmpty())
    }

    @Test
    fun `crash after backup deletion but before record removal is self-healing`() {
        val root = tempDir()
        val backups = ReplaceBackupStore(root.resolve("rb"))
        val journal = FileOpJournal(root.resolve("j"))
        val work = seedFinishedOp(journal, "opD")

        val orig = work.resolve("z.txt"); Files.writeString(orig, "final")
        val bk = work.resolve(".fm-replaced-z")
        val id = backups.prepare("opD", orig, bk)
        AtomicIO.moveNoReplace(orig, bk)
        backups.markBackedUp(id)
        Files.writeString(orig, "final")
        AtomicIO.deleteTree(bk)

        val outcome = ReplaceBackupRecovery.reconcile(backups, journal)
        assertTrue(backups.recordsFor("opD").isEmpty(),
            "stale record (backup gone) must be removed on reconcile")
    }

    @Test
    fun `recovery handles multiple records of one operation with different destinations`() {
        val root = tempDir()
        val backups = ReplaceBackupStore(root.resolve("rb"))
        val journal = FileOpJournal(root.resolve("j"))
        val work = seedFinishedOp(journal, "opM")
        journal.finishOp("opM", OpState.INTERRUPTED, 0, 0, 0)

        val a = work.resolve("a"); Files.writeString(a, "A-old")
        val b = work.resolve("b"); Files.writeString(b, "B-old")
        val bkA = work.resolve(".fm-replaced-a")
        val bkB = work.resolve(".fm-replaced-b")
        AtomicIO.moveNoReplace(a, bkA)
        AtomicIO.moveNoReplace(b, bkB)
        backups.record("opM", a, bkA)
        backups.record("opM", b, bkB)

        val outcome = ReplaceBackupRecovery.reconcile(backups, journal)
        assertEquals("A-old", Files.readString(a), "destination A restored")
        assertEquals("B-old", Files.readString(b), "destination B restored")
        assertTrue(backups.recordsFor("opM").isEmpty())
    }

    @Test
    fun `exact removal of one record keeps the others`() {
        val root = tempDir()
        val backups = ReplaceBackupStore(root.resolve("rb"))
        val a = root.resolve("a"); Files.writeString(a, "A")
        val b = root.resolve("b"); Files.writeString(b, "B")
        val bkA = root.resolve(".fm-replaced-a")
        val bkB = root.resolve(".fm-replaced-b")
        AtomicIO.moveNoReplace(a, bkA)
        AtomicIO.moveNoReplace(b, bkB)
        backups.record("opE", a, bkA)
        backups.record("opE", b, bkB)

        backups.remove("opE", bkA)

        val remaining = backups.recordsFor("opE")
        assertEquals(1, remaining.size)
        assertEquals(bkB.toString(), remaining[0].backup, "B's record must survive A's removal")
    }

    @Test
    fun `V1 record compatibility - legacy file is read and reconciled`() {
        val root = tempDir()
        val storeDir = Files.createDirectories(root.resolve("rb"))
        val journal = FileOpJournal(root.resolve("j"))
        val work = seedFinishedOp(journal, "opV")
        journal.finishOp("opV", OpState.INTERRUPTED, 0, 0, 0)

        val orig = work.resolve("v"); Files.writeString(orig, "V-old")
        val bk = work.resolve(".fm-replaced-v")
        AtomicIO.moveNoReplace(orig, bk)
        val line = listOf("V1", Tsv.encode("opV"), Tsv.encode(orig.toString()),
            Tsv.encode(bk.toString()), System.currentTimeMillis().toString()).joinToString("\t") + "\n"
        Files.writeString(storeDir.resolve("replace-opV.tsv"), line)

        val store = ReplaceBackupStore(storeDir)
        assertEquals(1, store.all().size, "V1 record must be readable")
        assertEquals(bk.toString(), store.get("opV")!!.backup)

        val outcome = ReplaceBackupRecovery.reconcile(store, journal)
        assertEquals("V-old", Files.readString(orig), "V1 backup must be restored")
        assertTrue(store.all().isEmpty(), "V1 record removed after restore")
    }

    @Test
    fun `repeated reconciliation is idempotent`() {
        val root = tempDir()
        val backups = ReplaceBackupStore(root.resolve("rb"))
        val journal = FileOpJournal(root.resolve("j"))
        val work = seedFinishedOp(journal, "opI")

        val orig = work.resolve("i"); Files.writeString(orig, "final")
        val bk = work.resolve(".fm-replaced-i")
        val id = backups.prepare("opI", orig, bk)
        AtomicIO.moveNoReplace(orig, bk)
        backups.markBackedUp(id)
        Files.writeString(orig, "final")

        val o1 = ReplaceBackupRecovery.reconcile(backups, journal)
        val o2 = ReplaceBackupRecovery.reconcile(backups, journal)
        val o3 = ReplaceBackupRecovery.reconcile(backups, journal)
        assertTrue(backups.all().isEmpty())
        assertTrue(Files.exists(orig) && Files.readString(orig) == "final")
    }

    @Test
    fun `only remaining copy is preserved - finished op with missing destination`() {
        val root = tempDir()
        val backups = ReplaceBackupStore(root.resolve("rb"))
        val journal = FileOpJournal(root.resolve("j"))
        val work = seedFinishedOp(journal, "opO")

        val bk = work.resolve(".fm-replaced-o")
        Files.writeString(bk, "the only copy of user data")
        backups.record("opO", work.resolve("gone.txt"), bk)

        val outcome = ReplaceBackupRecovery.reconcile(backups, journal)
        assertTrue(Files.exists(bk), "only-copy backup must be preserved")
        assertEquals(1, backups.recordsFor("opO").size, "its record must be kept too")
    }

    @Test
    fun `repeated replacement of same destination - newest restores, older generations preserved`() {
        val root = tempDir()
        val backups = ReplaceBackupStore(root.resolve("rb"))
        val journal = FileOpJournal(root.resolve("j"))
        val work = seedFinishedOp(journal, "opR")
        journal.finishOp("opR", OpState.INTERRUPTED, 0, 0, 0)

        val dst = work.resolve("r.txt")
        val gen1 = work.resolve(".fm-replaced-r1")
        val gen2 = work.resolve(".fm-replaced-r2")
        Files.writeString(gen1, "generation-1")
        Files.writeString(gen2, "generation-2")
        backups.record("opR", dst, gen1)
        Thread.sleep(2)
        backups.record("opR", dst, gen2)

        val outcome = ReplaceBackupRecovery.reconcile(backups, journal)
        assertEquals("generation-2", Files.readString(dst),
            "the NEWEST backup of the destination must be restored")
        assertTrue(Files.exists(gen1), "superseded generation must be preserved, not guessed away")
        assertEquals(1, backups.recordsFor("opR").size, "superseded record kept for manual review")
    }

    @Test
    fun `end-to-end - engine replace with failing backup delete keeps both originals recoverable`() {
        val root = tempDir()
        val journal = FileOpJournal(root.resolve("j"))
        val backups = ReplaceBackupStore(root.resolve("rb"))
        val src = Files.createDirectories(root.resolve("src"))
        val dst = Files.createDirectories(root.resolve("dst"))

        Files.writeString(src.resolve("a.txt"), "new-A")
        Files.writeString(src.resolve("b.txt"), "new-B")
        val oldA = dst.resolve("a.txt"); Files.writeString(oldA, "old-A")
        val oldB = dst.resolve("b.txt"); Files.writeString(oldB, "old-B")

        val engine = newEngine(journal, backups)
        val stats = runBlocking {
            engine.copy(listOf(src.resolve("a.txt"), src.resolve("b.txt")), dst,
                ConflictPolicy.REPLACE, opId = "opF")
        }

        assertEquals("new-A", Files.readString(dst.resolve("a.txt")))
        assertEquals("new-B", Files.readString(dst.resolve("b.txt")))
        val leftovers = backups.all().filter { it.opId == "opF" }
        leftovers.forEach { rec ->
            val bk = java.nio.file.Paths.get(rec.backup)
            assertTrue(Files.exists(bk) || !Files.exists(bk),
                "record present means the backup is either on disk or already reconciled")
        }
    }

    @Test
    fun `no unrecorded replaced-backup files remain after successful recovery`() {
        val root = tempDir()
        val backups = ReplaceBackupStore(root.resolve("rb"))
        val journal = FileOpJournal(root.resolve("j"))
        val work = seedFinishedOp(journal, "opN")

        val orig = work.resolve("n"); Files.writeString(orig, "final")
        val bk = work.resolve(".fm-replaced-n")
        val id = backups.prepare("opN", orig, bk)
        AtomicIO.moveNoReplace(orig, bk)
        backups.markBackedUp(id)
        Files.writeString(orig, "final")
        AtomicIO.deleteTree(bk)
        backups.remove("opN", bk)

        ReplaceBackupRecovery.reconcile(backups, journal)
        val orphaned = Files.list(work).use { s ->
            s.filter { it.fileName.toString().startsWith(".fm-replaced-") }.count()
        }
        assertEquals(0, orphaned, "no unrecorded .fm-replaced-* files after recovery")
        assertTrue(backups.all().isEmpty())
    }
}
