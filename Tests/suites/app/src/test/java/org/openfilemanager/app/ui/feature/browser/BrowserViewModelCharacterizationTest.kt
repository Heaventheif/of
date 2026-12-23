package org.openfilemanager.app.ui.feature.browser

import org.openfilemanager.app.ui.common.UiEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Characterization tests for the pure logic BrowserViewModel delegates to. */
class BrowserViewModelCharacterizationTest {

    @Test
    fun `only self-contained dialogs restore`() {
        assertTrue(DialogRestorePolicy.canRestore("sort", compress = false, renameRequested = false, renameResolved = false))
        assertTrue(DialogRestorePolicy.canRestore("create", false, false, false))
        assertTrue(DialogRestorePolicy.canRestore("openas", false, false, false))
        assertTrue(DialogRestorePolicy.canRestore("details", false, false, false))
        assertFalse(DialogRestorePolicy.canRestore("delete", false, false, false))
        assertFalse(DialogRestorePolicy.canRestore("bulk", false, false, false))
        assertFalse(DialogRestorePolicy.canRestore("more", false, false, false))
        assertFalse(DialogRestorePolicy.canRestore("discard", false, false, false))
        assertFalse(DialogRestorePolicy.canRestore("bogus", false, false, false))
    }

    @Test
    fun `compress name dialog does not restore`() {
        assertFalse(DialogRestorePolicy.canRestore("name", compress = true, renameRequested = false, renameResolved = false))
    }

    @Test
    fun `rename dialog restores only when the item resolved`() {
        assertTrue(DialogRestorePolicy.canRestore("name", compress = false, renameRequested = true, renameResolved = true))
        assertFalse(DialogRestorePolicy.canRestore("name", compress = false, renameRequested = true, renameResolved = false))
        assertTrue(DialogRestorePolicy.canRestore("name", compress = false, renameRequested = false, renameResolved = false))
    }

    @Test
    fun `archive-entry rename requested but unresolved does not restore`() {
        // V3 3.1: an archive-entry rename encodes requested=true, but if the
        // entry itself could not be re-resolved it must NOT restore as a
        // create dialog (confirm would then create a stray file).
        assertFalse(DialogRestorePolicy.canRestore("name", compress = false, renameRequested = true, renameResolved = false))
    }

    @Test
    fun `archive-entry rename with a persisted entry restores as rename`() {
        // The entry surviving in saved state counts as resolved: the dialog
        // comes back as a rename of that entry, never as create.
        assertTrue(DialogRestorePolicy.canRestore("name", compress = false, renameRequested = true, renameResolved = true))
    }

    @Test
    fun `zip session generation invalidates a stale archive identity`() {
        // V3 3.3: a result captured at generation N for archive A must be
        // rejected when the session moved on (new generation or another
        // archive).
        val session = ZipSessionState()
        val captured = session.generation
        session.newGeneration()
        assertFalse(session.isCurrent(captured, null), "generation moved on: stale result rejected")
        assertTrue(session.isCurrent(session.generation, session.file), "same generation and archive: current")
    }

    @Test
    fun `important events queue rejects beyond capacity`() {
        val queue = ImportantEventQueue(capacity = 2)
        var overflow = 0
        assertTrue(queue.add(UiEvent.RenameDone("one")) { overflow++ })
        assertTrue(queue.add(UiEvent.OpenExtracted("/tmp/a.txt")) { overflow++ })
        assertFalse(queue.add(UiEvent.RenameDone("three")) { overflow++ })
        assertEquals(1, overflow)
        assertEquals(2, queue.size())
    }

    @Test
    fun `acknowledging removes exactly that event`() {
        val queue = ImportantEventQueue(capacity = 4)
        queue.add(UiEvent.RenameDone("one"))
        queue.add(UiEvent.RenameDone("two"))
        val first = queue.events.value.first()
        assertTrue(queue.acknowledge(first.id))
        assertEquals(1, queue.size())
        assertEquals("two", (queue.events.value.single().event as UiEvent.RenameDone).text)
        assertFalse(queue.acknowledge(first.id), "second ack of same id fails")
    }
}
