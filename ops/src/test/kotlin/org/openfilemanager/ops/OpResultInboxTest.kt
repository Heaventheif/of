package org.openfilemanager.ops
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.openfilemanager.core.OpKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.openfilemanager.ops.OpOutcome
import org.openfilemanager.ops.OpResultInbox
import org.openfilemanager.ops.PendingResult

class OpResultInboxTest {

    private fun TestScope.inbox(buffer: Int = 16): OpResultInbox = OpResultInbox(
        fallbackScope = CoroutineScope(coroutineContext + Job()),
        outcomeBufferCapacity = buffer
    )

    private fun TestScope.inboxScope(buffer: Int = 16): Pair<OpResultInbox, CoroutineScope> {
        val scope = CoroutineScope(coroutineContext + Job())
        return OpResultInbox(scope, outcomeBufferCapacity = buffer) to scope
    }

    @Test
    fun `identical unacknowledged messages collapse but distinct ones do not`() = runTest {
        val (inbox, scope) = inboxScope()
        assertTrue(inbox.publish("copy done", "op1", isError = false))
        assertFalse(inbox.publish("copy done", "op1", isError = false), "duplicate collapses")
        assertTrue(inbox.publish("copy done", "op2", isError = false), "same text other op stays")
        assertTrue(inbox.publish("copy failed", "op1", isError = true), "different text stays")
        assertEquals(3, inbox.entries.value.size)
        inbox.acknowledge(inbox.entries.value[0].seq)
        assertTrue(inbox.publish("copy done", "op1", isError = false), "re-publishable after acknowledgement")
        assertEquals(3, inbox.entries.value.size)
        scope.cancel()
    }

    @Test
    fun `entries survive having no collector and are readable by a later collector`() = runTest {
        val (inbox, scope) = inboxScope()
        inbox.publish("result A", "a", isError = false)
        inbox.publish("result B", "b", isError = false)
        val collected = ArrayList<List<PendingResult>>()
        val job = launch { inbox.entries.collect { collected += it } }
        runCurrent()
        assertEquals(2, collected.last().size, "a late collector sees every entry")
        job.cancel()
        scope.cancel()
    }

    @Test
    fun `outcome attaches to the matching unacknowledged entry`() = runTest {
        val (inbox, scope) = inboxScope()
        inbox.publish("copy running", "op9", isError = false)
        val outcome = OpOutcome("op9", OpKind.COPY, 4, 1, 0)
        inbox.publishOutcome(outcome)
        val entry = inbox.entries.value.single { it.opId == "op9" }
        assertEquals(outcome, entry.outcome)
        scope.cancel()
    }

    @Test
    fun `acknowledgement removes the entry and returns it`() = runTest {
        val (inbox, scope) = inboxScope()
        inbox.publish("m", "op1", isError = false)
        val seq = inbox.entries.value.single().seq
        val acknowledged = inbox.acknowledge(seq)
        assertNotNull(acknowledged)
        assertEquals("op1", acknowledged.opId)
        assertNull(inbox.next())
        assertNull(inbox.acknowledge(seq), "double acknowledgement is a no-op")
        scope.cancel()
    }

    @Test
    fun `the entry list is bounded and refuses overflow without evicting pending results`() = runTest {
        val (inbox, scope) = inboxScope()
        repeat(8) { assertTrue(inbox.publish("m$it", "op$it", isError = false)) }
        repeat(12) { assertFalse(inbox.publish("overflow$it", "overflow$it", isError = false)) }
        assertEquals(8, inbox.entries.value.size)
        assertEquals((0 until 8).map { "op$it" }, inbox.entries.value.mapNotNull { it.opId },
            "existing unacknowledged entries are never evicted")
        scope.cancel()
    }

    @Test
    fun `slow collector receives every outcome even when tryEmit cannot buffer`() = runTest {
        val (inbox, scope) = inboxScope(buffer = 0)
        val received = ArrayList<OpOutcome>()
        val collector = scope.launch {
            inbox.outcomes.collect { outcome ->
                kotlinx.coroutines.delay(1000)
                received += outcome
            }
        }
        runCurrent()

        repeat(10) { i -> inbox.publishOutcome(OpOutcome("burst$i", OpKind.COPY, 1, 0, 0)) }
        kotlinx.coroutines.delay(15_000)
        collector.cancel()
        assertEquals((0 until 10).map { "burst$it" }, received.mapNotNull { it.opId },
            "the fallback path delivers every outcome a slow collector would otherwise miss")
        scope.cancel()
    }
}
