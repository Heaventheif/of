package org.openfilemanager.app.editor

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** JVM tests for the WU-F editor recovery-pruning (M12) and bounded-read (L18) helpers. */
class EditorRecoveryTest {

    private fun zeros(count: Long): InputStream = object : InputStream() {
        private var left = count
        override fun read(): Int = if (left > 0) { left--; 0 } else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = minOf(len.toLong(), left).toInt()
            left -= n
            java.util.Arrays.fill(b, off, off + n, 0.toByte())
            return n
        }
    }

    @Test
    fun `prune deletes only old bak copies and keeps recent ones and other files`() {
        val root = Files.createTempDirectory("ofm-ed-recovery").toFile()
        val dir = File(root, "editor-recovery").apply { mkdirs() }
        val now = 1_000_000_000_000L
        val old = File(dir, "old.bak").apply {
            writeText("old"); setLastModified(now - EDITOR_RECOVERY_MAX_AGE_MS - 1000)
        }
        val recent = File(dir, "recent.bak").apply {
            writeText("recent"); setLastModified(now - 1000)
        }
        val other = File(dir, "notes.txt").apply {
            writeText("keep"); setLastModified(now - EDITOR_RECOVERY_MAX_AGE_MS - 1000)
        }

        pruneEditorRecovery(root, nowMs = now)

        assertFalse(old.exists(), "expired recovery copy must be pruned")
        assertTrue(recent.exists(), "recent recovery copy must be kept")
        assertTrue(other.exists(), "non-backup files must never be touched")
    }

    @Test
    fun `prune is a no-op when the recovery directory does not exist`() {
        val root = Files.createTempDirectory("ofm-ed-nodir").toFile()
        pruneEditorRecovery(root) // must not throw
        assertFalse(File(root, "editor-recovery").exists())
    }

    @Test
    fun `readBounded accepts exactly the editor limit`() {
        val max = TextEditorState.MAX_BYTES
        val bytes = readBounded(zeros(max.toLong()))
        assertEquals(max, bytes.size)
    }

    @Test
    fun `readBounded rejects content one byte over the editor limit`() {
        val max = TextEditorState.MAX_BYTES
        assertFailsWith<EditorTooLargeException> { readBounded(zeros(max.toLong() + 1L)) }
    }
}
