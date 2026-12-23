package org.openfilemanager.app.ui.feature.browser

import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.openfilemanager.core.FileOpJournal
import org.openfilemanager.core.OpKind
import org.openfilemanager.core.OpRecord
import org.openfilemanager.core.OpState
import org.openfilemanager.ops.OpOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Regression tests for the move-from-archive outcome race: the outcomes
 * SharedFlow has no replay, so the waiter must subscribe before the op can
 * finish and fall back to the journal when the event was missed.
 */
class ArchiveOutcomeRaceTest {

    @Test
    fun `quick outcome emitted before await is not lost`() = runBlocking {
        val dir = Files.createTempDirectory("ofm-outcome-fast")
        val journal = FileOpJournal(dir)
        val flow = MutableSharedFlow<OpOutcome>(extraBufferCapacity = 4)
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        try {
            val waiter = OpOutcomeWaiter(flow, scope, "fast1", journal)
            val outcome = OpOutcome("fast1", OpKind.EXTRACT, 2, 0, 0)
            assertTrue(flow.tryEmit(outcome), "subscriber must be active before the op finishes")
            val got = waiter.await(60_000)
            assertEquals(outcome, got)
        } finally {
            scope.cancel()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `journal fallback finds a terminal outcome when the event was missed`() = runBlocking {
        val dir = Files.createTempDirectory("ofm-outcome-journal")
        val journal = FileOpJournal(dir)
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        try {
            journal.startOp(
                OpRecord("late1", OpKind.EXTRACT, OpState.RUNNING, emptyList(), "", 1L),
                emptyList()
            )
            journal.finishOp("late1", OpState.FINISHED, 1, 0, 0, "done")
            val flow = MutableSharedFlow<OpOutcome>()
            val waiter = OpOutcomeWaiter(flow, scope, "late1", journal)
            val got = waiter.await(20)
            assertNotNull(got)
            assertEquals(1, got.ok)
            assertEquals(0, got.failed)
        } finally {
            scope.cancel()
            dir.toFile().deleteRecursively()
        }
    }
}
