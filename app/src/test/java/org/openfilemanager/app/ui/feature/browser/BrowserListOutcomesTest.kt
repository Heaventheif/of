package org.openfilemanager.app.ui.feature.browser

import org.openfilemanager.app.platform.ListingResult
import org.openfilemanager.app.R
import org.openfilemanager.app.ui.common.BrowserUiState
import org.openfilemanager.app.ui.common.Location
import org.openfilemanager.app.ui.common.UiEvent
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.openfilemanager.app.ui.common.FileItem
import org.openfilemanager.ui.components.SnackKind

class BrowserListOutcomesTest {

    private val root = File("/storage")
    private val dirA = File("/storage/A")

    @Test
    fun `repository failure categories survive mapping without flattening`() {
        assertEquals(ListFailure.PermissionDenied, BrowserListOutcomes.failureOf(ListingResult.PermissionDenied))
        assertEquals(ListFailure.StorageUnavailable, BrowserListOutcomes.failureOf(ListingResult.StorageUnavailable))
        assertEquals(ListFailure.InvalidLocation, BrowserListOutcomes.failureOf(ListingResult.InvalidLocation))
        val cause = IOException("boom")
        val ioFailure = BrowserListOutcomes.failureOf(ListingResult.IoError(cause))
        assertIs<ListFailure.Io>(ioFailure)
        assertSame(cause, ioFailure.cause, "the original cause is preserved")
        assertNull(BrowserListOutcomes.failureOf(ListingResult.Ok(emptyList())))
    }

    @Test
    fun `each failure category maps to its own message`() {
        assertEquals(
            R.string.ui_err_permission_denied,
            BrowserListOutcomes.messageResOf(ListFailure.PermissionDenied)
        )
        assertEquals(
            R.string.ui_err_storage_unavailable,
            BrowserListOutcomes.messageResOf(ListFailure.StorageUnavailable)
        )
        assertEquals(
            R.string.ui_err_invalid_location,
            BrowserListOutcomes.messageResOf(ListFailure.InvalidLocation)
        )
        assertEquals(
            R.string.ui_err_read_folder,
            BrowserListOutcomes.messageResOf(ListFailure.Io(IOException("boom")))
        )
        assertEquals(
            R.string.ui_err_read_folder,
            BrowserListOutcomes.messageResOf(ListFailure.Archive(null, IOException("zip")))
        )
    }

    @Test
    fun `a failure for the current location clears items and resets loading`() {
        val state = BrowserUiState(Location.Dir(dirA), items = listOf(mockItem()), loading = true)
        val next = BrowserListOutcomes.applyFailure(state, Location.Dir(dirA))
        assertTrue(next.items.isEmpty())
        assertFalse(next.loading)
    }

    @Test
    fun `a stale failure never overwrites a newer location state`() {
        val state = BrowserUiState(Location.Dir(root), items = listOf(mockItem()), loading = false)
        val next = BrowserListOutcomes.applyFailure(state, Location.Dir(dirA))
        assertSame(state, next, "a superseded request cannot blank the newer state")
        assertEquals(1, next.items.size)
    }

    @Test
    fun `a stale success is also ignored`() {
        val state = BrowserUiState(Location.Dir(root), items = emptyList(), loading = false)
        val next = BrowserListOutcomes.applySuccess(state, Location.Dir(dirA), listOf(mockItem()), false)
        assertSame(state, next)
    }

    @Test
    fun `an empty directory is a successful empty result`() {
        val state = BrowserUiState(Location.Dir(dirA), items = emptyList(), loading = true)
        val next = BrowserListOutcomes.applySuccess(state, Location.Dir(dirA), emptyList(), false)
        assertTrue(next.items.isEmpty())
        assertFalse(next.loading, "an empty directory is not an error state")
    }

    @Test
    fun `restore applies only before the user has navigated and only at the default root`() {
        assertTrue(BrowserRestorePolicy.shouldApplyRestoredLocation(root, root, userNavigated = false))
        assertFalse(BrowserRestorePolicy.shouldApplyRestoredLocation(root, root, userNavigated = true))
        assertFalse(BrowserRestorePolicy.shouldApplyRestoredLocation(dirA, root, userNavigated = false))
        assertFalse(BrowserRestorePolicy.shouldApplyRestoredLocation(root, File("/other"), userNavigated = false))
    }

    private fun mockItem() = org.openfilemanager.app.ui.common.FileItem("id", "name", false, 1L, 2L, null, "/p")
}

class ImportantEventQueueTest {

    private fun openExtracted(path: String) = UiEvent.OpenExtracted(path, null)

    @Test
    fun `important events are retained without a collector and delivered to a late consumer`() {
        val queue = ImportantEventQueue()
        assertTrue(queue.add(openExtracted("/a")))
        assertTrue(queue.add(UiEvent.RenameDone("renamed")))
        assertEquals(2, queue.events.value.size)
        val seen = queue.events.value.map { it.event }
        assertEquals(listOf(openExtracted("/a"), UiEvent.RenameDone("renamed")), seen)
    }

    @Test
    fun `acknowledgment removes the event and duplicate ack is a no-op`() {
        val queue = ImportantEventQueue()
        queue.add(UiEvent.RenameDone("renamed"))
        val id = queue.events.value.single().id
        assertTrue(queue.acknowledge(id))
        assertFalse(queue.acknowledge(id))
        assertTrue(queue.events.value.isEmpty())
    }

    @Test
    fun `two independent events with equal data are not merged`() {
        val queue = ImportantEventQueue()
        assertTrue(queue.add(openExtracted("/a")))
        assertTrue(queue.add(openExtracted("/a")), "an independently generated event is never merged away")
        assertEquals(2, queue.events.value.size)
        val ids = queue.events.value.map { it.id }
        assertEquals(2, ids.toSet().size, "each independent event keeps its own stable id")
    }

    @Test
    fun `two identical RenameDone events are both retained with distinct ids`() {
        val queue = ImportantEventQueue()
        queue.add(UiEvent.RenameDone("renamed"))
        queue.add(UiEvent.RenameDone("renamed"))
        assertEquals(2, queue.events.value.size)
        assertEquals(2, queue.events.value.map { it.id }.toSet().size)
        queue.acknowledge(queue.events.value[0].id)
        assertEquals(1, queue.events.value.size, "acking one occurrence leaves the other undo opportunity")
    }

    @Test
    fun `two independent OpenExtracted events survive until each is acknowledged`() {
        val queue = ImportantEventQueue()
        queue.add(openExtracted("/a"))
        queue.add(openExtracted("/b"))
        assertEquals(listOf("/a", "/b"), queue.events.value.map { (it.event as UiEvent.OpenExtracted).path })
        queue.acknowledge(queue.events.value.first().id)
        assertEquals("/b", (queue.events.value.single().event as UiEvent.OpenExtracted).path)
    }

    @Test
    fun `a restarted collector sees only events it has not yet acknowledged`() {
        val queue = ImportantEventQueue()
        repeat(5) { i -> queue.add(openExtracted("/p$i")) }
        val firstPass = queue.events.value.map { it.id }
        queue.acknowledge(firstPass[0])
        queue.acknowledge(firstPass[1])
        val secondPass = queue.events.value.map { it.id }
        assertTrue(firstPass[0] !in secondPass && firstPass[1] !in secondPass)
        assertTrue(firstPass[2] in secondPass && firstPass[3] in secondPass && firstPass[4] in secondPass)
        assertEquals(3, secondPass.size, "no event is delivered twice and none is lost across the collector restart")
    }

    @Test
    fun `persistent queue keeps memory bounded and drains later events without dropping`() {
        val file = java.nio.file.Files.createTempDirectory("important-events").toFile().resolve("queue.log")
        val queue = ImportantEventQueue(file = file, capacity = 4)
        repeat(9) { i -> assertTrue(queue.add(openExtracted("/p$i"))) }
        assertEquals(4, queue.events.value.size, "only one bounded page is held in memory")
        assertEquals(0, queue.dropped())
        val delivered = ArrayList<String>()
        while (queue.events.value.isNotEmpty()) {
            val first = queue.events.value.first()
            delivered.add((first.event as UiEvent.OpenExtracted).path)
            assertTrue(queue.acknowledge(first.id))
        }
        assertEquals((0 until 9).map { "/p$it" }, delivered)
        assertTrue(queue.add(openExtracted("/late")))
        assertEquals("/late", (queue.events.value.single().event as UiEvent.OpenExtracted).path)
    }

    @Test
    fun `persistent important events survive queue recreation and are acknowledged once`() {
        val file = java.nio.file.Files.createTempDirectory("important-events-restart").toFile().resolve("queue.log")
        val first = ImportantEventQueue(file = file, capacity = 2)
        repeat(5) { i -> assertTrue(first.add(openExtracted("/p$i"))) }
        val firstId = first.events.value.first().id
        assertTrue(first.acknowledge(firstId))

        val restarted = ImportantEventQueue(file = file, capacity = 2)
        assertEquals(listOf("/p1", "/p2"), restarted.events.value.map { (it.event as UiEvent.OpenExtracted).path })
        val remaining = ArrayList<String>()
        while (restarted.events.value.isNotEmpty()) {
            val item = restarted.events.value.first()
            remaining.add((item.event as UiEvent.OpenExtracted).path)
            assertTrue(restarted.acknowledge(item.id))
        }
        assertEquals(listOf("/p1", "/p2", "/p3", "/p4"), remaining)
        assertFalse(restarted.acknowledge(firstId))
    }

    @Test
    fun `in memory queue rejects overflow instead of evicting an important event`() {
        val queue = ImportantEventQueue(capacity = 3)
        repeat(3) { assertTrue(queue.add(openExtracted("/p$it"))) }
        val overflows = ArrayList<Int>()
        assertFalse(queue.add(openExtracted("/overflow")) { overflows.add(it) })
        assertEquals(3, queue.events.value.size)
        assertEquals(listOf("/p0", "/p1", "/p2"), queue.events.value.map { (it.event as UiEvent.OpenExtracted).path })
        assertEquals(listOf(1), overflows)
        assertEquals(0, queue.dropped())
    }

    @Test
    fun `message events are distinct from important events`() {
        val queue = ImportantEventQueue()
        queue.add(UiEvent.Message("m", SnackKind.ERROR))
        assertEquals(1, queue.events.value.size)
    }
}
