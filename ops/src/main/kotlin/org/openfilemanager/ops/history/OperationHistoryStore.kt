package org.openfilemanager.ops.history
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets

enum class OperationOutcomeState { COMPLETED, PARTIAL, FAILED, CANCELLED }

fun outcomeStateOf(ok: Int, failed: Int, skipped: Int): OperationOutcomeState = when {
    ok > 0 && failed == 0 && skipped == 0 -> OperationOutcomeState.COMPLETED
    ok > 0 -> OperationOutcomeState.PARTIAL
    failed > 0 -> OperationOutcomeState.FAILED
    else -> OperationOutcomeState.CANCELLED
}

data class OperationHistoryEntry(
    val kind: String?,
    val ok: Int,
    val failed: Int,
    val skipped: Int,
    val state: OperationOutcomeState,
    val finishedAt: Long
)

class OperationHistoryStore(
    private val root: File,
    private val log: (message: String, error: Throwable?) -> Unit = { _, _ -> },
    // Injectable IO seam so read failures can be tested deterministically.
    private val reader: (File) -> List<String> = { f ->
        java.io.BufferedReader(
            java.io.InputStreamReader(java.io.FileInputStream(f), StandardCharsets.UTF_8)
        ).use { r -> r.readText().lines().filter { it.isNotBlank() } }
    }
) {

    private val dir: File get() = File(root, DIR_NAME)
    private val file: File get() = File(dir, FILE_NAME)

    @Synchronized
    fun record(kind: String?, ok: Int, failed: Int, skipped: Int) {
        val entry = OperationHistoryEntry(
            kind = kind?.takeIf { it.isNotBlank() },
            ok = ok.coerceIn(0, MAX_COUNT),
            failed = failed.coerceIn(0, MAX_COUNT),
            skipped = skipped.coerceIn(0, MAX_COUNT),
            state = outcomeStateOf(ok, failed, skipped),
            finishedAt = System.currentTimeMillis()
        )
        // A transient read failure must never wipe history: record() only
        // rewrites the log when the current content was read strictly.
        val current = try {
            readEntriesStrict()
        } catch (t: Throwable) {
            log("operation history read failed; preserving ${file.path}", t)
            null
        }
        if (current == null) return
        write(current + entry)
    }

    @Synchronized
    fun entries(): List<OperationHistoryEntry> {
        // Display path: unreadable history shows as empty rather than throwing.
        return try {
            readEntriesStrict()
        } catch (t: Throwable) {
            log("operation history read failed", t)
            emptyList()
        }
    }

    /** Reads and decodes the log; THROWS on I/O failure when the file exists. */
    private fun readEntriesStrict(): List<OperationHistoryEntry> {
        val f = file
        if (!f.isFile) return emptyList()
        val lines = reader(f)
        val out = lines.mapNotNull { decode(it) }
        return if (out.size > MAX_ENTRIES) out.takeLast(MAX_ENTRIES) else out
    }

    @Synchronized
    fun clear() {
        runCatching { file.delete() }
    }

    private fun write(all: List<OperationHistoryEntry>) {
        val kept = if (all.size > MAX_ENTRIES) all.takeLast(MAX_ENTRIES) else all
        try {
            if (!dir.isDirectory && !dir.mkdirs()) throw java.io.IOException("cannot create op-history directory")
            val temp = File(dir, ".tmp-$FILE_NAME-${System.nanoTime()}")
            try {
                FileOutputStream(temp).use { raw ->
                    BufferedWriter(OutputStreamWriter(raw, StandardCharsets.UTF_8)).use { w ->
                        for (e in kept) {
                            w.write(encode(e))
                            w.newLine()
                        }
                        w.flush()
                        raw.fd.sync()
                    }
                }
                try {
                    java.nio.file.Files.move(
                        temp.toPath(), file.toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING
                    )
                } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                    java.nio.file.Files.move(
                        temp.toPath(), file.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING
                    )
                }
            } catch (t: Throwable) {
                runCatching { temp.delete() }
                throw t
            }
        } catch (t: Throwable) {
            log("operation history write failed: ${t.javaClass.simpleName}", t)
        }
    }

    companion object {
        const val MAX_ENTRIES = 100

        const val MAX_COUNT = 999_999_999

        private const val DIR_NAME = "op-history"
        private const val FILE_NAME = "history.log"

        private val LINE = Regex("([A-Z]{0,16}),(\\d{1,9}),(\\d{1,9}),(\\d{1,9}),([A-Z]{1,16}),(\\d{1,15})")

        private fun encode(e: OperationHistoryEntry): String =
            "${e.kind ?: ""},${e.ok},${e.failed},${e.skipped},${e.state.name},${e.finishedAt}"

        private fun decode(line: String): OperationHistoryEntry? {
            val m = LINE.matchEntire(line.trim()) ?: return null
            val state = runCatching { OperationOutcomeState.valueOf(m.groupValues[5]) }.getOrNull() ?: return null
            return OperationHistoryEntry(
                kind = m.groupValues[1].ifEmpty { null },
                ok = m.groupValues[2].toInt(),
                failed = m.groupValues[3].toInt(),
                skipped = m.groupValues[4].toInt(),
                state = state,
                finishedAt = m.groupValues[6].toLong()
            )
        }
    }
}
