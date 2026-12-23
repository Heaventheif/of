package org.openfilemanager.app

import org.openfilemanager.app.platform.IncomingFiles
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.openfilemanager.app.platform.AppLog
import org.openfilemanager.app.editor.TextEditorState

class AppRegressionTest {

    @Test
    fun `only content scheme is acceptable - file and others rejected`() {
        assertTrue(IncomingFiles.isAcceptableScheme("content"), "content stays supported")
        assertFalse(IncomingFiles.isAcceptableScheme("file"), "file:// must be rejected (SEC-01)")
        assertFalse(IncomingFiles.isAcceptableScheme(null), "no scheme rejected")
        assertFalse(IncomingFiles.isAcceptableScheme("http"), "http rejected")
        assertFalse(IncomingFiles.isAcceptableScheme(""), "empty rejected")
    }

    @Test
    fun `incoming URI direct handoff is reserved for path-independent file kinds`() {
        assertFalse(IncomingFiles.requiresStaging("photo.jpg"))
        assertFalse(IncomingFiles.requiresStaging("song.mp3"))
        assertFalse(IncomingFiles.requiresStaging("notes.txt"))
        assertFalse(IncomingFiles.requiresStaging("source.kt"))
        assertTrue(IncomingFiles.requiresStaging("bundle.zip"), "archive browsing needs random access")
        assertFalse(IncomingFiles.requiresStaging("clip.mp4"))
        assertFalse(IncomingFiles.requiresStaging("unknown.custom"))
        assertTrue(IncomingFiles.canOpenDirectly("photo.jpg"))
        assertTrue(IncomingFiles.canOpenDirectly("song.mp3"))
        assertTrue(IncomingFiles.canOpenDirectly("notes.txt"))
        assertTrue(IncomingFiles.canOpenDirectly("source.kt"))
        assertFalse(IncomingFiles.canOpenDirectly("bundle.zip"))
        assertFalse(IncomingFiles.canOpenDirectly("report.pdf"))
    }

    @Test
    fun `incoming reader kinds stage to cache so built-in readers handle them`() {
        // REV-H2: pdf/docx/pptx/doc must stage (the reader engines need a real
        // File), not bounce out to openUriWithSystem() from OfmActivity.
        assertTrue(IncomingFiles.requiresStaging("report.pdf"), "pdf must open in the built-in reader")
        assertTrue(IncomingFiles.requiresStaging("report.docx"), "docx must open in the built-in reader")
        assertTrue(IncomingFiles.requiresStaging("slides.pptx"), "pptx must open in the built-in reader")
        assertTrue(IncomingFiles.requiresStaging("legacy.doc"), "legacy doc must open in the built-in reader")
        // Direct-consumption kinds stay URI-backed (WU-5..WU-8).
        assertFalse(IncomingFiles.canOpenDirectly("report.pdf"))
        assertFalse(IncomingFiles.canOpenDirectly("report.docx"))
        assertFalse(IncomingFiles.canOpenDirectly("slides.pptx"))
        assertFalse(IncomingFiles.canOpenDirectly("legacy.doc"))
    }

    @Test
    fun `editor match computation stays correct and eventually consistent`() {
        val state = org.openfilemanager.app.editor.TextEditorState(
            readOnly = false,
            drafts = org.openfilemanager.core.DraftStore(
                Files.createTempDirectory("ofm-perf1").resolve("drafts")
            ),
            fontsDir = Files.createTempDirectory("ofm-perf1").resolve("fonts").toFile(),
        )
        state.onEditText("hello world hello")
        state.onQueryChanged("hello")
        // Deterministic: observe the uiState StateFlow until the expected
        // value is published (the timeout is a failure guard, not sync).
        runBlocking {
            withTimeout(5_000) { state.uiState.first { it.matches.size == 2 } }
        }
        assertEquals(2, state.uiState.value.matches.size, "both matches found off-main")
        state.onQueryChanged("zzz")
        // The worker must publish the recomputed (empty) match list.
        runBlocking {
            withTimeout(5_000) { state.uiState.first { it.query == "zzz" && it.matches.isEmpty() } }
        }
        assertTrue(state.uiState.value.matches.isEmpty(), "no matches for absent query")
        state.dispose()
    }

    @Test
    fun `applog crash mirror is gone - write path never touches external dir`() {
        val fields = AppLog::class.java.declaredFields.map { it.name }
        assertFalse(fields.contains("mirrorDir"), "mirrorDir must not exist (SEC-06): $fields")
    }
}
