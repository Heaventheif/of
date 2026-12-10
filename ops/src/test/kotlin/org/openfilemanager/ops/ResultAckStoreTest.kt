package org.openfilemanager.ops
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.openfilemanager.ops.AckLoadOutcome
import org.openfilemanager.ops.AckSnapshot
import org.openfilemanager.ops.ResultAckStore

class ResultAckStoreTest {

    private fun tempDir(): File = Files.createTempDirectory("ack-store").toFile()

    @Test
    fun `a missing acknowledgement file initializes an empty store`() {
        val dir = tempDir()
        val store = ResultAckStore(dir.resolve("results-acked"))
        assertEquals(AckLoadOutcome.Missing, store.loadState())
        assertEquals(0, store.size())
        assertTrue(store.ids().isEmpty())
    }

    @Test
    fun `a valid existing file is loaded with every entry`() {
        val dir = tempDir()
        val file = dir.resolve("results-acked")
        file.writeText("op-1\nop-2\nop-3\n")
        val store = ResultAckStore(file)
        val state = store.loadState()
        assertIs<AckLoadOutcome.Loaded>(state)
        assertEquals(3, state.count)
        assertEquals(setOf("op-1", "op-2", "op-3"), store.ids())
        assertTrue(store.isAcknowledged("op-2"))
    }

    @Test
    fun `an empty existing file is a valid empty store`() {
        val dir = tempDir()
        val file = dir.resolve("results-acked")
        file.writeText("")
        val store = ResultAckStore(file)
        assertIs<AckLoadOutcome.Loaded>(store.loadState())
        assertEquals(0, store.size())
        assertTrue(store.acknowledge("op-new"))
        assertEquals(setOf("op-new"), store.ids())
    }

    @Test
    fun `corrupt data fails the load and is never treated as empty`() {
        val dir = tempDir()
        val file = dir.resolve("results-acked")
        val original = "op-1\ngarbage with spaces!!\nop-2\n"
        file.writeText(original)
        val store = ResultAckStore(file)
        val snapshot = store.idsSnapshot()
        assertIs<AckSnapshot.ReadFailure>(snapshot)
        val state = store.loadState()
        assertIs<AckLoadOutcome.Failed>(state)
        assertFalse(store.acknowledge("op-3"), "writes are refused while the store is unreadable")
        assertEquals(original, file.readText(), "the corrupt file is never overwritten")
        assertEquals(0, store.size(), "corrupt content is not interpreted as an empty valid store")
    }

    @Test
    fun `a directory in place of the file is a read failure not an empty store`() {
        val dir = tempDir()
        val dirAsFile = dir.resolve("results-acked")
        assertTrue(dirAsFile.mkdirs())
        val store = ResultAckStore(dirAsFile)
        assertIs<AckSnapshot.ReadFailure>(store.idsSnapshot())
        assertIs<AckLoadOutcome.Failed>(store.loadState())
    }

    @Test
    fun `a missing parent directory still allows a first write`() {
        val dir = tempDir()
        val file = dir.resolve("nested").resolve("results-acked")
        val store = ResultAckStore(file)
        assertEquals(AckLoadOutcome.Missing, store.loadState())
        assertTrue(store.acknowledge("first-op"))
        assertTrue(file.isFile)
        assertEquals(setOf("first-op"), ResultAckStore(file).ids())
    }

    @Test
    fun `a write failure keeps the previous durable state`() {
        val dir = tempDir()
        val file = dir.resolve("results-acked")
        file.writeText("op-1\n")
        val blockedParent = dir.resolve("blocked")
        assertTrue(blockedParent.createNewFile())
        val failing = ResultAckStore(blockedParent.resolve("results-acked"))
        assertFalse(failing.acknowledge("op-2"), "writing under a file-parent fails")
        assertEquals("op-1\n", file.readText(), "the other store file is untouched")
        assertEquals(setOf("op-1"), ResultAckStore(file).ids())
    }

    @Test
    fun `interrupted writes leave the previous file intact and recover`() {
        val dir = tempDir()
        val file = dir.resolve("results-acked")
        file.writeText("op-1\n")
        dir.resolve(".tmp-results-acked-stale").writeText("half-written")
        val store = ResultAckStore(file)
        assertTrue(store.acknowledge("op-2"))
        assertEquals(setOf("op-1", "op-2"), store.ids())
        assertEquals(setOf("op-1", "op-2"), ResultAckStore(file).ids(), "a restart after an interrupted write recovers both entries")
        val staleLeftover = dir.resolve(".tmp-results-acked-new")
        staleLeftover.writeText("leftover")
        assertTrue(store.acknowledge("op-3"))
        assertTrue(staleLeftover.isFile, "fresh temp files are not eagerly deleted")
    }

    @Test
    fun `acknowledgment is idempotent and persisted atomically`() {
        val dir = tempDir()
        val file = dir.resolve("results-acked")
        val store = ResultAckStore(file)
        assertTrue(store.acknowledge("op-a"))
        assertTrue(store.acknowledge("op-a"))
        assertTrue(store.acknowledge("op-b"))
        assertEquals(setOf("op-a", "op-b"), ResultAckStore(file).ids(), "the durable file reflects every entry")
        assertTrue(store.acknowledgeAll(listOf("op-c", "op-d", "op-d")))
        assertEquals(setOf("op-a", "op-b", "op-c", "op-d"), store.ids())
        assertEquals(4, store.size())
    }

    @Test
    fun `the on-disk format stays compatible with the previous layout`() {
        val dir = tempDir()
        val file = dir.resolve("results-acked")
        file.writeText("legacy-one\nlegacy-two\n")
        val store = ResultAckStore(file)
        assertTrue(store.acknowledge("legacy-three"))
        assertEquals("legacy-one\nlegacy-two\nlegacy-three", file.readText(), "append-only line format is preserved")
        assertEquals(setOf("legacy-one", "legacy-two", "legacy-three"), store.ids())
    }

    @Test
    fun `a transient read failure can be retried successfully`() {
        val dir = tempDir()
        val real = dir.resolve("results-acked")
        real.writeText("op-1\n")
        // A directory where a regular file is expected: readAttributes succeeds
        // but the store must report a read failure, never flatten it to empty.
        // (A merely missing path is AckLoadOutcome.Missing, by design.)
        val badTarget: File = Files.createDirectory(dir.resolve("unreadable-target").toPath()).toFile()
        var broken = true
        val proxy = object : File(real.absolutePath) {
            override fun toPath(): java.nio.file.Path =
                if (broken) badTarget.toPath() else real.toPath()
        }
        val store = ResultAckStore(proxy)
        assertIs<AckSnapshot.ReadFailure>(store.idsSnapshot(), "a transient read failure is reported, never flattened")
        broken = false
        assertIs<AckSnapshot.Available>(store.idsSnapshot())
        assertEquals(setOf("op-1"), store.ids())
    }

    @Test
    fun `acknowledgment ids are not truncated beyond the former 256 entry limit`() {
        val file = tempDir().resolve("results-acked")
        val store = ResultAckStore(file)
        val ids = (0 until 400).map { "op-${it.toString().padStart(3, '0')}" }
        assertTrue(store.acknowledgeAll(ids))
        assertEquals(400, store.size())
        assertEquals(ids.toSet(), ResultAckStore(file).ids())
    }

    @Test
    fun `acknowledgment compaction retains every id still present in the journal`() {
        val file = tempDir().resolve("results-acked")
        val store = ResultAckStore(file)
        val ids = (0 until 300).map { "op-${it.toString().padStart(3, '0')}" }
        assertTrue(store.acknowledgeAll(ids))
        val journalIds = ids.takeLast(275).toSet()
        assertTrue(store.retainOnly(journalIds))
        assertEquals(journalIds, store.ids())
        assertEquals(journalIds, ResultAckStore(file).ids())
    }

}
