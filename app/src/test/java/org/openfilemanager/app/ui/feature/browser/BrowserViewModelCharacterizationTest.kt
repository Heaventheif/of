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
    fun `important events queue rejects beyond capacity`() {
        val queue = ImportantEventQueue(file = null, capacity = 2)
        var overflow = 0
        assertTrue(queue.add(UiEvent.RenameDone("one")) { overflow++ })
        assertTrue(queue.add(UiEvent.OpenExtracted("/tmp/a.txt")) { overflow++ })
        assertFalse(queue.add(UiEvent.RenameDone("three")) { overflow++ })
        assertEquals(1, overflow)
        assertEquals(2, queue.size())
    }

    @Test
    fun `acknowledging removes exactly that event`() {
        val queue = ImportantEventQueue(file = null, capacity = 4)
        queue.add(UiEvent.RenameDone("one"))
        queue.add(UiEvent.RenameDone("two"))
        val first = queue.events.value.first()
        assertTrue(queue.acknowledge(first.id))
        assertEquals(1, queue.size())
        assertEquals("two", (queue.events.value.single().event as UiEvent.RenameDone).text)
        assertFalse(queue.acknowledge(first.id), "second ack of same id fails")
    }
}
