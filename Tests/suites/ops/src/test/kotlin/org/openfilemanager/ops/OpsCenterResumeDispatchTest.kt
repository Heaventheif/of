package org.openfilemanager.ops

import kotlinx.coroutines.Dispatchers
import org.openfilemanager.ops.history.OperationHistoryStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * OpsCenter resume-dispatch bookkeeping (Phase 4 regression coverage):
 * `markResumeDispatched` must be visible immediately (so a second dispatch
 * attempt for the same op is detectable), and `markOpFinished` must clear
 * the flag so a *later* resume of the same op id is dispatched again - a
 * leaked flag would permanently suppress or duplicate recovery dispatches.
 */
class OpsCenterResumeDispatchTest {

    private val plainText = object : OpsTextProvider {
        override fun resolveRecordMessage(raw: String): String = raw
        override fun recoveryFailed(detail: String): String = "recovery failed: $detail"
        override fun replaceBackupRestored(): String = "replace backup restored"
        override fun replaceBackupKept(): String = "replace backup kept"
    }

    private fun newCenter(): OpsCenter {
        val root = Files.createTempDirectory("ofm-resume-dispatch").toFile()
        return OpsCenter(
            opsDir = java.io.File(root, "ops"),
            messages = plainText,
            operationHistory = OperationHistoryStore(root),
            ioDispatcher = Dispatchers.IO,
            log = { _, _, _ -> }
        )
    }

    @Test
    fun `markOpFinished releases the resume-dispatch flag so a later resume dispatches again`() {
        val center = newCenter()
        center.markResumeDispatched("op1")
        assertTrue(center.isResumeDispatched("op1"), "dispatch is observable immediately")

        center.markOpActive("op1")
        assertTrue("op1" in center.activeOps(), "op is active")
        center.markOpFinished("op1")
        assertFalse(center.isResumeDispatched("op1"), "finishing the op must release the dispatch flag")
        assertFalse("op1" in center.activeOps(), "finishing the op must release the active flag")

        // Repeated dispatch attempts must stay consistent: a new resume of
        // the same op id is dispatched again and released again.
        center.markResumeDispatched("op1")
        assertTrue(center.isResumeDispatched("op1"))
        center.markOpFinished("op1")
        assertFalse(center.isResumeDispatched("op1"))
    }

    @Test
    fun `markOpFinished for an unknown op id is a safe no-op`() {
        val center = newCenter()
        center.markOpFinished("never-dispatched")
        assertFalse(center.isResumeDispatched("never-dispatched"))
        assertTrue(center.activeOps().isEmpty())
        assertEquals(false, center.hasActiveServiceWork())
    }
}
