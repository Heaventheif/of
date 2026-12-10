package org.openfilemanager.ops
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.openfilemanager.core.ConflictDecision
import org.openfilemanager.core.ConflictPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.openfilemanager.ops.awaitConflictDecision

@OptIn(ExperimentalCoroutinesApi::class)
class ConflictWaitTest {

    private val timeoutMs = 10L * 60 * 1000
    private val refreshMs = 60L * 1000

    @Test
    fun `no response for full timeout returns SKIP after exactly the timeout`() = runTest {
        val deferred = CompletableDeferred<ConflictDecision>()
        val refreshes = ArrayList<Int>()

        val decision = awaitConflictDecision(
            deferred, timeoutMs, refreshMs,
            onElapsedMinutes = { refreshes += it },
            now = { testScheduler.currentTime }
        )

        assertEquals(ConflictPolicy.SKIP, decision.policy, "timeout must fall back to SKIP")
        assertEquals(false, decision.applyToAll)
        assertEquals(timeoutMs, testScheduler.currentTime,
            "total wait must be exactly the 10-minute timeout, was ${testScheduler.currentTime}ms")
    }

    @Test
    fun `refresh notification fires roughly every 60 seconds with real elapsed minutes`() = runTest {
        val deferred = CompletableDeferred<ConflictDecision>()
        val refreshes = ArrayList<Int>()

        awaitConflictDecision(
            deferred, timeoutMs, refreshMs,
            onElapsedMinutes = { refreshes += it },
            now = { testScheduler.currentTime }
        )

        assertEquals((1..10).toList(), refreshes,
            "refreshes must show real elapsed minutes 1..10 (not the old iteration counter)")
        assertTrue(testScheduler.currentTime == timeoutMs)
    }

    @Test
    fun `decision after first interval returns immediately with the user's choice`() = runTest {
        val deferred = CompletableDeferred<ConflictDecision>()
        val refreshes = ArrayList<Int>()

        val job = async {
            awaitConflictDecision(
                deferred, timeoutMs, refreshMs,
                onElapsedMinutes = { refreshes += it },
                now = { testScheduler.currentTime }
            )
        }
        advanceTimeBy(90_000)
        runCurrent()
        assertEquals(listOf(1), refreshes, "one refresh after the first minute")

        deferred.complete(ConflictDecision(ConflictPolicy.REPLACE, applyToAll = true))
        runCurrent()
        val decision = job.await()

        assertEquals(ConflictPolicy.REPLACE, decision.policy)
        assertTrue(decision.applyToAll)
        assertTrue(testScheduler.currentTime < timeoutMs,
            "decision must return before the timeout (was ${testScheduler.currentTime}ms)")
        assertEquals(listOf(1), refreshes, "no further refreshes after the decision")
    }

    @Test
    fun `decision near the timeout returns correctly`() = runTest {
        val deferred = CompletableDeferred<ConflictDecision>()
        val refreshes = ArrayList<Int>()

        val job = async {
            awaitConflictDecision(
                deferred, timeoutMs, refreshMs,
                onElapsedMinutes = { refreshes += it },
                now = { testScheduler.currentTime }
            )
        }
        advanceTimeBy(570_000)
        runCurrent()
        assertEquals((1..9).toList(), refreshes)

        deferred.complete(ConflictDecision(ConflictPolicy.KEEP_BOTH, false))
        runCurrent()
        val decision = job.await()

        assertEquals(ConflictPolicy.KEEP_BOTH, decision.policy)
        assertEquals(false, decision.applyToAll)
        assertTrue(testScheduler.currentTime < timeoutMs)
    }

    @Test
    fun `timeout does not restart after each refresh`() = runTest {
        val deferred = CompletableDeferred<ConflictDecision>()
        val refreshes = ArrayList<Int>()

        val decision = awaitConflictDecision(
            deferred, timeoutMs, refreshMs,
            onElapsedMinutes = { refreshes += it },
            now = { testScheduler.currentTime }
        )

        assertEquals(ConflictPolicy.SKIP, decision.policy)
        assertEquals(timeoutMs, testScheduler.currentTime,
            "the wait must end at the 10-minute mark, not restart per refresh")
    }
}
