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
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock

object AppLog {
    private const val MAX_LOG_FILES = 5
    private const val MAX_LOG_FILE_BYTES = 1L * 1024L * 1024L
    private const val MAX_ENTRY_CHARS = 16_384
    private const val DATE_FORMAT = "yyyy-MM-dd"
    private val STAMP_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val DATE_ONLY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern(DATE_FORMAT)

    /** Bounded FIFO between callers and the single writer thread. */
    private const val QUEUE_CAPACITY = 512

    /** Lock serializing file writes, rotate() and prune(). */
    private val writeLock = ReentrantLock(true)

    private val queue = ArrayBlockingQueue<String>(QUEUE_CAPACITY)

    /** Entries dropped because the queue was full (non-fatal levels only). */
    private val dropped = AtomicLong(0L)

    @Volatile
    private var writer: Thread? = null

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
        // Single dedicated daemon writer thread per install() (install() is
        // called once from Application.onCreate): it owns all file writes,
        // rotation and pruning under writeLock, so callers never touch disk.
        synchronized(this) {
            if (writer == null) {
                writer = Thread({ drainLoop() }, "applog-writer").apply {
                    isDaemon = true
                    start()
                }
            }
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Bounded crash path: never wait on the queue or spin on a lock.
            writeFatal(
                "crash",
                "uncaught exception on thread ${thread.name}: ${error.javaClass.name}",
                error
            )
            // Always chain to the previous handler regardless of log success.
            previous?.uncaughtException(thread, error)
        }
    }

    fun e(tag: String, message: String, error: Throwable? = null) = write("E", tag, message, error)
    fun i(tag: String, message: String) = write("I", tag, message, null)

    /**
     * Non-fatal levels: enqueue without blocking. On overflow the entry is
     * dropped and counted; a summary of the drop count is logged when the
     * queue drains, so the loss is visible in the log itself.
     */
    private fun write(level: String, tag: String, message: String, error: Throwable?) {
        val entry = format(level, tag, message, error)
        if (!queue.offer(entry)) {
            dropped.incrementAndGet()
            return
        }
        // Opportunistic: if the writer already drained and a slot stayed free,
        // surface any accumulated drop count with the next entry.
        reportDropsIfAny()
    }

    /**
     * Fatal (crash) path: bounded time, no queue wait, no unbounded lock.
     * Tries the lock briefly; if the writer is stalled on disk, the crash
     * goes to an independent emergency file instead.
     */
    private fun writeFatal(tag: String, message: String, error: Throwable?) {
        val entry = format("F", tag, message, error)
        try {
            if (writeLock.tryLock(2, java.util.concurrent.TimeUnit.SECONDS)) {
                try {
                    append(entry)
                } finally {
                    writeLock.unlock()
                }
                return
            }
        } catch (ignored: InterruptedException) {
            // Crash path must stay bounded; fall through to the emergency file.
        }
        // Lock not acquired in time (writer stalled): independent crash file,
        // never touching the active log or its rotation/pruning state.
        runCatching {
            val dir = logsDir
            if (dir != null) {
                val crash = dir.resolve("crash-${System.currentTimeMillis()}.log")
                Files.write(
                    crash,
                    (entry + "\n").toByteArray(Charsets.UTF_8),
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND
                )
            }
        }
    }

    /** Writer loop: strict FIFO drain; disk errors never throw or spin. */
    private fun drainLoop() {
        while (true) {
            val entry = try {
                queue.take()
            } catch (e: InterruptedException) {
                continue
            }
            reportDropsIfAny()
            writeLock.lock()
            try {
                append(entry)
            } catch (t: Throwable) {
                // Disk-write failure is contained: never throw, never spin.
            } finally {
                writeLock.unlock()
            }
        }
    }

    /** Logs a summary line when entries were dropped (bounded, at most one). */
    private fun reportDropsIfAny() {
        val n = dropped.get()
        if (n <= 0L) return
        if (dropped.compareAndSet(n, 0L)) {
            if (!queue.offer(format("I", "applog", "$n log entries dropped (queue overflow)", null))) {
                // Queue still full: restore the count so the next drain reports it.
                dropped.addAndGet(n)
            }
        }
    }

    private fun format(level: String, tag: String, message: String, error: Throwable?): String {
        val stamp = LocalDateTime.now().format(STAMP_FORMAT)
        val unboundedBody = buildString {
            append(stamp).append(' ').append(level).append('/').append(tag).append(": ")
            append(PathRedactor.redact(message, redactionRoots))
            error?.let { append('\n').append(PathRedactor.redact(it.stackTraceToString(), redactionRoots)) }
        }
        return if (unboundedBody.length <= MAX_ENTRY_CHARS) unboundedBody else
            unboundedBody.take(MAX_ENTRY_CHARS) + "\n[log entry truncated]"
    }

    /** Appends one entry (rotation/pruning included); caller holds writeLock. */
    private fun append(body: String) {
        val dir = logsDir ?: return
        runCatching {
            val current = dir.resolve("app-${LocalDate.now().format(DATE_ONLY_FORMAT)}.log")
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
