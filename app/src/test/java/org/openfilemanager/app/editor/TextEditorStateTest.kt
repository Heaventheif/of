package org.openfilemanager.app.editor

import org.openfilemanager.core.DraftStore
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TextEditorStateTest {

    private fun newState(dir: File, readOnly: Boolean = false): TextEditorState = TextEditorState(
        readOnly = readOnly,
        drafts = DraftStore(dir.toPath().resolve("drafts")),
        fontsDir = File(dir, "fonts")
    )

    private fun awaitMatches(state: TextEditorState, count: Int) {
        val deadline = System.currentTimeMillis() + 5000
        while (state.uiState.value.matches.size != count && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        assertEquals(count, state.uiState.value.matches.size)
    }

    @Test
    fun `load then dirty tracking follows edits`() = runTest {
        val dir = Files.createTempDirectory("ofm-editor").toFile()
        val file = File(dir, "note.txt").apply { writeText("hello") }
        val state = newState(dir)
        state.load(file.absolutePath)
        assertFalse(state.uiState.value.dirty)
        state.onEditText("hello!")
        assertTrue(state.uiState.value.dirty)
        state.onEditText("hello")
        assertFalse(state.uiState.value.dirty, "returning to loaded text clears dirty")
        state.dispose()
    }

    @Test
    fun `readOnly editor is never dirty`() = runTest {
        val dir = Files.createTempDirectory("ofm-editor").toFile()
        val file = File(dir, "note.txt").apply { writeText("hello") }
        val state = newState(dir, readOnly = true)
        state.load(file.absolutePath)
        state.onEditText("changed")
        assertFalse(state.uiState.value.dirty)
        state.dispose()
    }

    @Test
    fun `save writes text and clears dirty`() = runTest {
        val dir = Files.createTempDirectory("ofm-editor").toFile()
        val file = File(dir, "note.txt").apply { writeText("hello") }
        val state = newState(dir)
        state.load(file.absolutePath)
        state.onEditText("saved text")
        assertEquals(SaveOutcome.Saved, state.save(file.absolutePath))
        assertEquals("saved text", file.readText())
        assertFalse(state.uiState.value.dirty)
        state.dispose()
    }

    @Test
    fun `save refuses when file changed on disk`() = runTest {
        val dir = Files.createTempDirectory("ofm-editor").toFile()
        val file = File(dir, "note.txt").apply { writeText("original") }
        val state = newState(dir)
        state.load(file.absolutePath)
        file.writeText("someone else")
        state.onEditText("my edit")
        assertEquals(SaveOutcome.Changed, state.save(file.absolutePath))
        assertEquals("someone else", file.readText(), "external change must not be overwritten")
        state.dispose()
    }

    @Test
    fun `search matches and step cycles`() = runTest {
        val dir = Files.createTempDirectory("ofm-editor").toFile()
        val file = File(dir, "note.txt").apply { writeText("aa bb aa") }
        val state = newState(dir)
        state.load(file.absolutePath)
        state.onQueryChanged("aa")
        awaitMatches(state, 2)
        assertEquals(0, state.uiState.value.cur)
        state.step(1)
        assertEquals(1, state.uiState.value.cur)
        state.step(1)
        assertEquals(0, state.uiState.value.cur, "step wraps around")
        state.dispose()
    }
}
