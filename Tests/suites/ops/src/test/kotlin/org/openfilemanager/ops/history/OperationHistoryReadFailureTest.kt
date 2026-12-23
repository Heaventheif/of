package org.openfilemanager.ops.history

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression: record() must never overwrite history.log when reading the
 * existing content fails (previously a transient read error wiped history).
 */
class OperationHistoryReadFailureTest {

    private fun freshRoot(): File = java.nio.file.Files.createTempDirectory("oph").toFile()

    @Test
    fun `unreadable history log is preserved untouched by record`() {
        val root = freshRoot()
        val dir = File(root, "op-history")
        dir.mkdirs()
        val logFile = File(dir, "history.log")
        logFile.writeText("COPY,1,0,0,COMPLETED,1000\n")
        val before = logFile.readText()
        val s = OperationHistoryStore(
            root = root, log = { _, _ -> },
            reader = { throw java.io.IOException("transient") }
        )
        s.record("DELETE", 2, 0, 0)
        assertEquals(before, logFile.readText(), "the log must be byte-identical after a failed read")
    }

    @Test
    fun `healthy history still records new entries`() {
        val s = OperationHistoryStore(root = freshRoot(), log = { _, _ -> })
        s.record("COPY", 1, 0, 0)
        assertEquals(1, s.entries().size)
        assertEquals("COPY", s.entries().single().kind)
    }
}
