package org.openfilemanager.app.settings

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.openfilemanager.app.settings.DiskEdit.SupportedValue.Str

/**
 * Regression tests for the settings disk-edit queue's parked-replay ordering.
 * The queue is pure JVM logic (the DataStore is injected as a lambda), so it
 * is directly testable without Android.
 */
class SettingsDiskEditQueueTest {

    private val keyA = stringPreferencesKey("test_a")
    private val keyB = stringPreferencesKey("test_b")

    private fun set(key: Preferences.Key<String>, v: String) = DiskEdit.SetValue(key, Str(v))

    private class Harness(failWhen: (String) -> Boolean) {
        val applied = mutableListOf<String>()
        var gaveUp = 0
        val queue = SettingsDiskEditQueue(
            apply = { e ->
                when (e) {
                    is DiskEdit.Barrier -> e.done.complete(Unit)
                    is DiskEdit.SetValue -> {
                        val v = (e.value as Str).v
                        if (failWhen(v)) throw IOException("disk write failed")
                        applied += v
                    }
                    else -> {}
                }
            },
            retryMs = 1,
            maxAttempts = 2,
            onGiveUp = { _, _, _ -> gaveUp++ }
        )
    }

    @Test
    fun `newer same-key edit supersedes a parked older one`() = runTest {
        var diskDownForV1 = true
        val h = Harness(failWhen = { it == "v1" && diskDownForV1 })

        // v1 fails all attempts and gets parked.
        h.queue.submit(set(keyA, "v1"))
        assertTrue(h.applied.isEmpty(), "v1 never reached disk")
        assertTrue(h.queue.saveFailed.value)
        assertEquals(1, h.gaveUp)

        // The user sets a newer value for the same key while v1 is parked.
        // The parked v1 must be dropped: replaying it after v2 succeeded
        // would overwrite the newer value with the stale one.
        diskDownForV1 = false
        h.queue.submit(set(keyA, "v2"))
        h.queue.retryPending()

        assertEquals(listOf("v2"), h.applied, "only the newest value reaches disk")
        assertFalse(h.queue.saveFailed.value)
    }

    @Test
    fun `retryPending drains a parked edit once the disk recovers`() = runTest {
        // l1's writes keep failing while it is parked; m1's writes succeed.
        var diskDownForL1 = true
        val h = Harness(failWhen = { it == "l1" && diskDownForL1 })

        h.queue.submit(set(keyA, "l1"))
        assertTrue(h.applied.isEmpty())
        assertTrue(h.queue.saveFailed.value, "parked l1 flags save failure")

        // While l1 stays parked, another key's edit succeeds: the retry merge
        // must still leave the parked edit for a later recovery attempt
        // without losing or reordering the succeeded one.
        h.queue.submit(set(keyB, "m1"))
        assertEquals(listOf("m1"), h.applied)
        assertTrue(h.queue.saveFailed.value, "parked l1 still flags save failure")

        diskDownForL1 = false
        h.queue.retryPending()
        assertEquals(listOf("m1", "l1"), h.applied, "parked edit is replayed after recovery")
        assertFalse(h.queue.saveFailed.value)
    }

    @Test
    fun `barrier completes once earlier writes are drained`() = runTest {
        val h = Harness(failWhen = { false })
        h.queue.submit(set(keyA, "a1"))
        h.queue.submit(set(keyB, "b1"))
        val done = CompletableDeferred<Unit>()
        h.queue.submit(DiskEdit.Barrier(done))
        assertTrue(done.isCompleted, "flush barrier completed")
        assertEquals(listOf("a1", "b1"), h.applied)
        assertFalse(h.queue.saveFailed.value)
    }
}
