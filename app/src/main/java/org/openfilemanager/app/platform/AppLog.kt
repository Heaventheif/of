package org.openfilemanager.app.platform
import android.content.Context
import org.openfilemanager.core.PathRedactor
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

object AppLog {
    private const val MAX_LOG_FILES = 5
    private const val MAX_LOG_FILE_BYTES = 1L * 1024L * 1024L
    private const val MAX_ENTRY_CHARS = 16_384
    private const val DATE_FORMAT = "yyyy-MM-dd"

    @Volatile
    private var logsDir: Path? = null

    /** App-private roots whose paths must be redacted from log lines. */
    @Volatile
    private var redactionRoots: List<String> = emptyList()

    fun install(context: Context) {
        val dir = Paths.get(context.filesDir.path, "logs")
        runCatching { Files.createDirectories(dir) }
        logsDir = dir
        redactionRoots = buildList {
            add(context.filesDir.path)
            add(context.cacheDir.path)
            runCatching { context.getExternalFilesDir(null)?.path }.getOrNull()?.let(::add)
            runCatching { android.os.Environment.getExternalStorageDirectory()?.path }.getOrNull()?.let(::add)
        }
        Thread { prune() }.start()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            write("F", "crash", "استثناء غير معالج على الخيط ${thread.name}: ${error.javaClass.name}", error)
            previous?.uncaughtException(thread, error)
        }
    }

    fun e(tag: String, message: String, error: Throwable? = null) = write("E", tag, message, error)
    fun i(tag: String, message: String) = write("I", tag, message, null)

    @Synchronized
    private fun write(level: String, tag: String, message: String, error: Throwable?) {
        val dir = logsDir ?: return
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        val unboundedBody = buildString {
            append(stamp).append(' ').append(level).append('/').append(tag).append(": ")
            append(PathRedactor.redact(message, redactionRoots))
            error?.let { append('\n').append(PathRedactor.redact(it.stackTraceToString(), redactionRoots)) }
        }
        val body = if (unboundedBody.length <= MAX_ENTRY_CHARS) unboundedBody else
            unboundedBody.take(MAX_ENTRY_CHARS) + "\n[log entry truncated]"
        runCatching {
            val current = dir.resolve("app-${LocalDate.now().format(DateTimeFormatter.ofPattern(DATE_FORMAT))}.log")
            val bytes = (body + "\n").toByteArray(Charsets.UTF_8)
            if (Files.exists(current) && Files.size(current) + bytes.size > MAX_LOG_FILE_BYTES) {
                rotate(current)
                prune()
            }
            Files.write(
                current,
                bytes,
                StandardOpenOption.CREATE,
                StandardOpenOption.APPEND
            )
        }
    }

    private fun rotate(current: Path) {
        for (index in MAX_LOG_FILES - 2 downTo 1) {
            val source = current.resolveSibling(current.fileName.toString().removeSuffix(".log") + "-$index.log")
            val target = current.resolveSibling(current.fileName.toString().removeSuffix(".log") + "-${index + 1}.log")
            if (Files.exists(source)) {
                Files.deleteIfExists(target)
                Files.move(source, target)
            }
        }
        val first = current.resolveSibling(current.fileName.toString().removeSuffix(".log") + "-1.log")
        Files.deleteIfExists(first)
        if (Files.exists(current)) Files.move(current, first)
    }

    private fun prune() {
        val dir = logsDir ?: return
        runCatching {
            val files = Files.list(dir).use { stream ->
                val out = ArrayList<Path>()
                stream.filter { it.fileName.toString().startsWith("app-") }.forEach { out.add(it) }
                out.sortedWith(compareByDescending<Path> { runCatching { Files.getLastModifiedTime(it).toMillis() }.getOrDefault(0L) }
                    .thenByDescending { it.fileName.toString() })
            }
            files.drop(MAX_LOG_FILES).forEach { runCatching { Files.deleteIfExists(it) } }
        }
    }
}
