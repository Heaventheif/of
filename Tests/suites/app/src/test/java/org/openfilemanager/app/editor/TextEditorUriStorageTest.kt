package org.openfilemanager.app.editor

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.openfilemanager.core.DraftStore
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * URI-like locations through [EditorStorage]: the editor must never assume a
 * filesystem path exists, and a failed provider write must keep the original.
 */
class TextEditorUriStorageTest {

    private class MemoryStorage : EditorStorage {
        val content = LinkedHashMap<String, ByteArray>()
        var failWrite = false
        var rollbackSeen: ByteArray? = null

        override fun exists(location: String): Boolean = content.containsKey(location)
        override fun sizeBytes(location: String): Long? = content[location]?.size?.toLong()
        override fun canWrite(location: String): Boolean = true
        override fun readBytes(location: String): ByteArray =
            content[location]?.copyOf() ?: throw FileNotFoundException(location)

        override fun writeBytes(location: String, bytes: ByteArray, original: ByteArray) {
            rollbackSeen = original.copyOf()
            if (failWrite) {
                // Mirrors LocationEditorStorage: restore, keep the original, then report.
                content[location] = original.copyOf()
                throw IOException("provider write failed")
            }
            content[location] = bytes.copyOf()
        }
    }

    private fun newState(dir: File, storage: EditorStorage) = TextEditorState(
        readOnly = false,
        drafts = DraftStore(dir.toPath().resolve("drafts")),
        fontsDir = File(dir, "fonts"),
        storage = storage
    )

    @Test
    fun `content location loads and saves through storage`() = runTest {
        val dir = Files.createTempDirectory("ofm-uri-editor").toFile()
        val storage = MemoryStorage()
        val location = "content://test.provider/doc/1"
        storage.content[location] = "hello".toByteArray()
        val state = newState(dir, storage)
        try {
            val loaded = state.load(location)
            assertNull(loaded.error)
            assertEquals("hello", loaded.textToOpen)
            state.onEditText("hello uri")
            assertEquals(SaveOutcome.Saved, state.save(location))
            assertEquals("hello uri", storage.content[location]!!.decodeToString())
            assertFalse(state.uiState.value.dirty)
        } finally {
            state.dispose()
        }
    }

    @Test
    fun `failed provider write keeps the original content`() = runTest {
        val dir = Files.createTempDirectory("ofm-uri-editor-fail").toFile()
        val storage = MemoryStorage()
        val location = "content://test.provider/doc/2"
        storage.content[location] = "original".toByteArray()
        val state = newState(dir, storage)
        try {
            state.load(location)
            storage.failWrite = true
            state.onEditText("my edit")
            assertEquals(SaveOutcome.Error, state.save(location))
            assertEquals("original", storage.content[location]!!.decodeToString())
            assertContentEquals("original".toByteArray(), storage.rollbackSeen)
        } finally {
            state.dispose()
        }
    }
}
