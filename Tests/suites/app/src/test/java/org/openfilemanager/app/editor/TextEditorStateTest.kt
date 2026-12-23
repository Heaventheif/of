package org.openfilemanager.app.editor

import org.openfilemanager.core.DraftStore
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TextEditorStateTest {

    /** Path storage with a hook to observe or block reads. */
    private class TestStorage(
        private val read: (String) -> ByteArray = { File(it).readBytes() }
    ) : EditorStorage by PathEditorStorage() {
        override fun readBytes(location: String): ByteArray = read(location)
    }

    private fun newState(dir: File, readOnly: Boolean = false): TextEditorState = TextEditorState(
        readOnly = readOnly,
        drafts = DraftStore(dir.toPath().resolve("drafts")),
        fontsDir = File(dir, "fonts")
    )

    /**
     * Deterministically waits for the editor's uiState StateFlow to publish
     * the expected match count. Real time (runBlocking), not the runTest
     * virtual clock: the match worker is a real background thread, so
     * virtual-time withTimeout would fire spuriously. The timeout is a
     * failure guard only - no polling, no sleeps.
     */
    private fun awaitMatches(state: TextEditorState, count: Int) {
        runBlocking {
            withTimeout(5_000) { state.uiState.first { it.matches.size == count } }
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

    @Test
    fun `second save is rejected while one is in flight`() = runTest {
        val dir = Files.createTempDirectory("ofm-editor").toFile()
        val file = File(dir, "note.txt").apply { writeText("hello") }
        val pool = Executors.newCachedThreadPool()
        val gate = AtomicBoolean(false)
        val blocked = CountDownLatch(1)
        val state = TextEditorState(
            readOnly = false,
            drafts = DraftStore(dir.toPath().resolve("drafts")),
            fontsDir = File(dir, "fonts"),
            io = pool.asCoroutineDispatcher(),
            storage = TestStorage { location ->
                // Only the in-flight save's digest read blocks; load() must not.
                if (gate.get()) blocked.await()
                File(location).readBytes()
            }
        )
        try {
            state.load(file.absolutePath)
            state.onEditText("saved text")
            gate.set(true)
            val first = CoroutineScope(pool.asCoroutineDispatcher())
                .async { state.save(file.absolutePath) }
            // Wait until the first save has reached its disk phase.
            state.uiState.first { it.saving }
            assertEquals(SaveOutcome.InFlight, state.save(file.absolutePath), "overlapping save must be rejected")
            blocked.countDown()
            assertEquals(SaveOutcome.Saved, first.await())
            assertEquals("saved text", file.readText())
        } finally {
            pool.shutdownNow()
            state.dispose()
        }
    }

    @Test
    fun `save refuses to read a file that grew beyond MAX_BYTES on disk`() = runTest {
        val dir = Files.createTempDirectory("ofm-editor").toFile()
        val file = File(dir, "note.txt").apply { writeText("hello") }
        val state = TextEditorState(
            readOnly = false,
            drafts = DraftStore(dir.toPath().resolve("drafts")),
            fontsDir = File(dir, "fonts"),
            storage = TestStorage { location ->
                // Guards the regression: the oversized file must never be read.
                check(File(location).length() <= TextEditorState.MAX_BYTES) { "oversized read: ${File(location).length()}" }
                File(location).readBytes()
            }
        )
        state.load(file.absolutePath)
        val grown = "x".repeat(TextEditorState.MAX_BYTES + 1)
        file.writeText(grown)
        state.onEditText("my edit")
        assertEquals(SaveOutcome.TooLarge, state.save(file.absolutePath))
        assertEquals(grown, file.readText(), "oversized external file must not be touched")
        state.dispose()
    }

    @Test
    fun `autosave debounce in flight during save does not resurrect a stale draft`() = runBlocking {
        val dir = Files.createTempDirectory("ofm-editor").toFile()
        val file = File(dir, "note.txt").apply { writeText("hello") }
        val drafts = DraftStore(dir.toPath().resolve("drafts"))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val state = TextEditorState(
            readOnly = false,
            drafts = drafts,
            fontsDir = File(dir, "fonts"),
            delayFn = {
                entered.complete(Unit)
                release.await()
            }
        )
        try {
            state.load(file.absolutePath)
            state.onEditText("dirty text")
            val autosave = launch { state.autosaveDraft(file.absolutePath) }
            entered.await()
            // Save completes while the autosave is still waiting in its debounce.
            assertEquals(SaveOutcome.Saved, state.save(file.absolutePath))
            release.complete(Unit)
            autosave.join()
            assertNull(drafts.load(file.absolutePath), "the stale autosave must not recreate the draft")
            assertEquals("dirty text", file.readText())
        } finally {
            state.dispose()
        }
    }

    @Test
    fun `reverting edits clears the stale draft`() = runTest {
        val dir = Files.createTempDirectory("ofm-editor").toFile()
        val file = File(dir, "note.txt").apply { writeText("hello") }
        val drafts = DraftStore(dir.toPath().resolve("drafts"))
        val state = TextEditorState(
            readOnly = false,
            drafts = drafts,
            fontsDir = File(dir, "fonts"),
            delayFn = { } // skip the autosave debounce
        )
        state.load(file.absolutePath)
        state.onEditText("draft text")
        assertTrue(state.shouldAutosaveDraft())
        state.autosaveDraft(file.absolutePath)
        assertEquals("draft text", drafts.load(file.absolutePath), "draft must exist after autosave")
        state.onEditText("hello")
        assertFalse(state.uiState.value.dirty)
        assertTrue(state.shouldClearDraft(), "clean document must request draft cleanup")
        state.clearDraft(file.absolutePath)
        assertNull(drafts.load(file.absolutePath), "reverting edits must remove the draft")
        state.dispose()
    }
}
