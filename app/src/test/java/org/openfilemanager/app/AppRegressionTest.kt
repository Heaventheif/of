package org.openfilemanager.app

import org.openfilemanager.app.platform.IncomingFiles
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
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
        val deadline = System.currentTimeMillis() + 5000
        while (state.uiState.value.matches.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        assertEquals(2, state.uiState.value.matches.size, "both matches found off-main")
        state.onQueryChanged("zzz")
        val deadline2 = System.currentTimeMillis() + 5000
        while (state.uiState.value.searchNav && System.currentTimeMillis() < deadline2) {
            Thread.sleep(10)
        }
        assertTrue(state.uiState.value.matches.isEmpty(), "no matches for absent query")
    }

    @Test
    fun `applog crash mirror is gone - write path never touches external dir`() {
        val fields = AppLog::class.java.declaredFields.map { it.name }
        assertFalse(fields.contains("mirrorDir"), "mirrorDir must not exist (SEC-06): $fields")
    }
}
