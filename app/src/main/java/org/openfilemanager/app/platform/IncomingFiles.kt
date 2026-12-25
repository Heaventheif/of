package org.openfilemanager.app.platform

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import org.openfilemanager.core.FileKind
import org.openfilemanager.core.FileKinds
import org.openfilemanager.reader.ReaderRouting
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers

object IncomingFiles {
    private const val MAX_FILES = 50
    internal const val MAX_BYTES = 512L * 1024 * 1024

    /**
     * Daemon scheduler that closes stalled streams; independent of the IO
     * dispatcher. A task body is fully wrapped, so an Error in one task can
     * never kill the process-wide worker.
     */
    private val streamWatchdog: java.util.concurrent.ScheduledThreadPoolExecutor =
        java.util.concurrent.ScheduledThreadPoolExecutor(1) { r ->
            Thread(r, "ofm-incoming-watchdog").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }

    private const val TOTAL_CACHE_BUDGET = 2L * 1024 * 1024 * 1024

    /** Imports above this declared size need a user confirmation first. */
    const val CONFIRM_THRESHOLD_BYTES = 64L * 1024 * 1024

    fun isAcceptableScheme(scheme: String?): Boolean = scheme == "content"

    /** Provider metadata for one received URI. */
    data class Received(val displayName: String, val mimeType: String?)

    /**
     * True when the app's current internal workflow still requires a File
     * path: archives (random access) and the built-in reader kinds (pdf, docx,
     * pptx, legacy doc) whose engines open a real File. Staging these keeps
     * [org.openfilemanager.app.ui.shell.OfmActivity] from bouncing them to an
     * external app (DEBT-1 deliberate fallback).
     */
    internal fun requiresStaging(displayName: String, mimeType: String? = null): Boolean =
        when (FileKinds.of(displayName, mimeType)) {
            FileKind.ARCHIVE -> true
            else -> ReaderRouting.isBuiltInReader(displayName, mimeType)
        }

    /** True when the in-app viewer/player/editor can consume this kind straight from a URI. */
    internal fun canOpenDirectly(displayName: String, mimeType: String? = null): Boolean =
        when (FileKinds.of(displayName, mimeType)) {
            FileKind.IMAGE, FileKind.AUDIO, FileKind.TEXT, FileKind.CODE -> true
            else -> false
        }

    /**
     * Safe staging filename: strips control and BiDi characters, replaces
     * path-hostile characters, and appends an extension inferred from the MIME
     * type when the display name has none (the built-in readers and archive
     * detection route by extension).
     */
    internal fun stagedNameFor(raw: String, mimeType: String?): String {
        val cleaned = buildString(raw.length) {
            var i = 0
            while (i < raw.length) {
                val cp = raw.codePointAt(i)
                val n = Character.charCount(cp)
                i += n
                if (cp <= 0x1F || cp == 0x7F) continue
                if (cp in 0x202A..0x202E || cp in 0x2066..0x2069) continue
                // Unpaired surrogates would become broken bytes on disk.
                if (cp in 0xD800..0xDFFF) append('_') else appendCodePoint(cp)
            }
        }.let { NAME_FORBIDDEN.replace(it, "_") }.trim().trimEnd('.').ifEmpty { "file" }
        val dot = cleaned.lastIndexOf('.')
        val hasExt = dot > 0 && dot < cleaned.length - 1
        val stemRaw = if (hasExt) cleaned.substring(0, dot) else cleaned
        val rawSuffix = if (hasExt) cleaned.substring(dot)
        else extensionForIncomingMime(mimeType)?.let { ".$it" }.orEmpty()
        // Bound the suffix first (leaving room for a fallback stem), so a huge
        // extension can never push the whole name over the limit.
        val suffix = if (rawSuffix.isEmpty()) "" else {
            val cut = truncateUtf8(rawSuffix, MAX_STAGED_CHARS - 4, MAX_STAGED_BYTES - 4)
                .trimEnd('.', ' ')
            if (cut.startsWith(".") && cut.length > 1) cut else ""
        }
        val suffixBytes = suffix.toByteArray(Charsets.UTF_8).size
        val stem = truncateUtf8(stemRaw, MAX_STAGED_CHARS - suffix.length, MAX_STAGED_BYTES - suffixBytes)
            .trimEnd('.', ' ')
            .ifEmpty { "file" }
        return (stem + suffix).trimEnd('.', ' ').ifEmpty { "file" }
    }

    /** Truncates on code-point boundaries within character and UTF-8 byte budgets. */
    private fun truncateUtf8(text: String, maxChars: Int, maxBytes: Int): String {
        if (text.isEmpty() || maxChars <= 0 || maxBytes <= 0) return ""
        val out = StringBuilder()
        var chars = 0
        var bytes = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val n = Character.charCount(cp)
            if (chars + n > maxChars) break
            val encoded = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
            if (bytes + encoded > maxBytes) break
            out.appendCodePoint(cp)
            chars += n
            bytes += encoded
            i += n
        }
        return out.toString()
    }

    private const val MAX_STAGED_CHARS = 120
    private const val MAX_STAGED_BYTES = 200

    private val NAME_FORBIDDEN = Regex("[\\\\/:*?\"<>|]")

    /** Extension inferred from a provider MIME type (null when unknown). */
    internal fun extensionForIncomingMime(mimeType: String?): String? =
        when (mimeType?.substringBefore(';')?.trim()?.lowercase(java.util.Locale.ROOT)) {
            "application/pdf" -> "pdf"
            "application/msword" -> "doc"
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
            "application/vnd.ms-powerpoint" -> "ppt"
            "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "pptx"
            "application/vnd.ms-excel" -> "xls"
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
            "application/vnd.oasis.opendocument.text" -> "odt"
            "application/vnd.oasis.opendocument.presentation" -> "odp"
            "application/vnd.oasis.opendocument.spreadsheet" -> "ods"
            "application/rtf", "text/rtf" -> "rtf"
            "application/epub+zip" -> "epub"
            "application/zip", "application/x-zip-compressed" -> "zip"
            "application/gzip" -> "gz"
            "application/x-tar" -> "tar"
            "application/x-xz" -> "xz"
            "application/json" -> "json"
            "application/xml", "text/xml" -> "xml"
            "text/plain" -> "txt"
            "text/csv" -> "csv"
            "text/markdown", "text/x-markdown" -> "md"
            "text/html" -> "html"
            "image/png" -> "png"
            "image/jpeg" -> "jpg"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            "image/bmp" -> "bmp"
            "image/heic", "image/heif" -> "heic"
            "audio/mpeg" -> "mp3"
            "audio/mp4", "audio/x-m4a" -> "m4a"
            "audio/ogg" -> "ogg"
            "audio/flac" -> "flac"
            "audio/wav", "audio/x-wav" -> "wav"
            "audio/aac" -> "aac"
            "video/mp4" -> "mp4"
            "video/webm" -> "webm"
            "video/x-matroska" -> "mkv"
            else -> null
        }

    /**
     * Reads display name and MIME type for one incoming URI on the isolated
     * untrusted-I/O dispatcher and caches them for cheap UI reads.
     */
    suspend fun describe(ctx: Context, uri: Uri): Received? =
        withContext(AppDispatchers.untrustedIo) {
            if (!isAcceptableScheme(uri.scheme)) return@withContext null
            var displayName: String? = null
            runCatching {
                ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) displayName = c.getString(0)
                }
            }
            val name = displayName?.takeIf { it.isNotBlank() }
                ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: return@withContext null
            val mime = runCatching { ctx.contentResolver.getType(uri) }.getOrNull()
            FileLocations.remember(uri.toString(), name, mime)
            Received(name, mime)
        }

    /**
     * Keeps a URI grant across process death ONLY when the intent offered a
     * persistable grant; share intents are temporary and must not be forced.
     */
    fun retainPersistableGrant(ctx: Context, uri: Uri, intentFlags: Int) {
        if (!isAcceptableScheme(uri.scheme)) return
        if (intentFlags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION == 0) return
        val mode = intentFlags and
            (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (mode == 0) return
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, mode) }
    }

    /** Wall-clock budget for copying one untrusted stream; a sender that stalls longer aborts the import. */
    private const val STREAM_TIMEOUT_MS = 120_000L

    /**
     * Sum of the sizes the sending app declares for the uris (0 when unknown).
     * Runs on the dedicated untrusted lane: the query talks to a foreign
     * ContentProvider that can block its caller.
     */
    suspend fun declaredTotalBytes(ctx: Context, uris: List<Uri>): Long =
        withContext(AppDispatchers.untrustedIo) { declaredTotalBytesLocal(ctx, uris) }

    /**
     * Adds one untrusted provider-reported size without allowing Long overflow.
     * The result is always in 0..MAX_BYTES; MAX_BYTES is also the sentinel for
     * an unknown/over-limit aggregate because the streaming path enforces its
     * own independent cap.
     */
    internal fun saturatingDeclaredSizeTotal(total: Long, reportedSize: Long): Long {
        val boundedTotal = total.coerceIn(0L, MAX_BYTES)
        val size = reportedSize.coerceAtLeast(0L)
        if (boundedTotal >= MAX_BYTES || size >= MAX_BYTES - boundedTotal) return MAX_BYTES
        return boundedTotal + size
    }

    private fun declaredTotalBytesLocal(ctx: Context, uris: List<Uri>): Long {
        var total = 0L
        for (uri in uris) {
            if (uri.scheme != "content") continue
            runCatching {
                ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                    ?.use { c ->
                        if (c.moveToFirst()) {
                            // Provider metadata is untrusted. Saturate BEFORE
                            // addition so Long.MAX_VALUE cannot wrap the sum
                            // negative and bypass the confirmation threshold.
                            total = saturatingDeclaredSizeTotal(total, c.getLong(0))
                        }
                    }
            }
        }
        return total
    }

    /** True when the import is large enough to ask the user before staging. */
    fun needsConfirmation(declaredBytes: Long): Boolean = declaredBytes > CONFIRM_THRESHOLD_BYTES

    /**
     * Batch-level byte cap enforced while streaming. The cap is determined by
     * user confirmation alone: an unconfirmed batch is capped at
     * [CONFIRM_THRESHOLD_BYTES], a user-confirmed batch at [MAX_BYTES].
     * [declaredBytes] (the untrusted `OpenableColumns.SIZE` sum) no longer
     * selects the cap: it must never be able to widen the ceiling, so the
     * parameter stays only for source compatibility of existing callers.
     */
    @Suppress("UnusedParameter") // kept for call-site compatibility; see KDoc
    fun streamingCapFor(declaredBytes: Long, confirmed: Boolean = false): Long =
        if (confirmed) MAX_BYTES else CONFIRM_THRESHOLD_BYTES

    /** True when [copiedBytes] has passed the dynamic [streamingCapFor] cap. */
    fun exceedsStreamingCap(copiedBytes: Long, cap: Long): Boolean = copiedBytes > cap

    /** Megabyte-rounded display size for the confirmation dialog. */
    fun toMegabytes(bytes: Long): Long = bytes / BYTES_PER_MB

    private const val BYTES_PER_MB = 1024L * 1024

    /** Read chunk size used while streaming one uri into staging. */
    internal const val CHUNK_BYTES = 64 * 1024

    @Suppress("DEPRECATION")
    fun uris(intent: Intent): List<Uri> {
        val found = LinkedHashMap<String, Uri>()
        fun add(u: Uri?) { if (u != null && isAcceptableScheme(u.scheme)) found.putIfAbsent(u.toString(), u) }
        when (intent.action) {
            Intent.ACTION_VIEW -> add(intent.data)
            Intent.ACTION_SEND -> add(runCatching { intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) }.getOrNull())
            Intent.ACTION_SEND_MULTIPLE -> runCatching { intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) }
                .getOrNull().orEmpty().forEach(::add)
        }
        runCatching { intent.clipData?.let { c -> for (i in 0 until c.itemCount.coerceAtMost(MAX_FILES + 1)) add(c.getItemAt(i).uri) } }
        return found.values.toList()
    }


    /**
     * Staging root under [android.content.Context.getCacheDir]. Must match the
     * `incoming` cache-path in res/xml/file_paths.xml exactly: FileProvider
     * matches roots by string prefix and then strips one separator character,
     * so the XML path must be this whole directory ("incoming/"), never a
     * prefix of the final directory name.
     */
    internal const val STAGING_DIR = "incoming"

    /** Legacy pre-layout dirs (cacheDir/incoming_*) kept only for age-based cleanup. */
    private const val LEGACY_STAGING_PREFIX = "incoming_"

    private fun stagingRoot(ctx: Context): File = File(ctx.cacheDir, STAGING_DIR)


    private fun purgeStale(ctx: Context) {
        val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        // Live (registered) batches are never pruned: an import still in
        // progress owns its dir, whatever the age heuristic says.
        stagingRoot(ctx).listFiles { f -> f.isDirectory && !guard.isLive(f.name) && f.lastModified() < cutoff }
            ?.forEach { runCatching { it.deleteRecursively() }; forgetSourcesUnder(it) }
        // Directories from the old incoming_<uuid> layout are unreachable by
        // any current code path; age-gated delete just like the new layout.
        ctx.cacheDir.listFiles { f ->
            f.isDirectory && f.name.startsWith(LEGACY_STAGING_PREFIX) && !guard.isLive(f.name) && f.lastModified() < cutoff
        }?.forEach { runCatching { it.deleteRecursively() }; forgetSourcesUnder(it) }
    }

    /**
     * Runs one provider metadata query with a timeout on a SHARED daemon
     * lane (M15): the old code created and destroyed a single-thread
     * executor for every query (name + mime per incoming uri). On a
     * timeout the lane is replaced, so a provider that swallowed its
     * interrupt cannot poison every later query.
     */
    private fun <T> boundedMetadata(block: () -> T): T? {
        val future = metadataExecutor().submit(java.util.concurrent.Callable { block() })
        return try {
            future.get(METADATA_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (_: java.util.concurrent.TimeoutException) {
            future.cancel(true)
            discardMetadataExecutor()
            null
        } catch (_: java.util.concurrent.ExecutionException) {
            null
        } catch (_: java.util.concurrent.CancellationException) {
            null
        }
    }

    private val metadataPoolLock = Any()
    private var metadataPool: java.util.concurrent.ExecutorService? = null

    private fun metadataExecutor(): java.util.concurrent.ExecutorService = synchronized(metadataPoolLock) {
        metadataPool ?: java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "ofm-incoming-meta").apply { isDaemon = true }
        }.also { metadataPool = it }
    }

    private fun discardMetadataExecutor() {
        synchronized(metadataPoolLock) {
            runCatching { metadataPool?.shutdownNow() }
            metadataPool = null
        }
    }

    private const val METADATA_TIMEOUT_MS = 3_000L

    private fun sizeOf(dir: File): Long =
        dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    /**
     * Re-anchors the shared staging pool before a batch allocates, so drift
     * self-heals at every batch boundary: purges stale dirs, scans the REAL
     * disk usage of everything still staged, anchors the pool, then evicts
     * oldest-first (never touching live batches) until the cache fits the
     * budget. Bytes consumed by user file operations out of staging or
     * abandoned by a crashed batch are absorbed here because the pool is
     * recomputed from disk, not from history.
     */
    private fun reconcileCache(ctx: Context) = guard.underLock {
        purgeStale(ctx)
        val all = stagingRoot(ctx).listFiles { f -> f.isDirectory } ?: emptyArray()
        val sizes = HashMap<File, Long>(all.size * 2)
        var usage = 0L
        for (d in all) {
            val s = runCatching { sizeOf(d) }.getOrDefault(0L)
            sizes[d] = s
            usage += s
        }
        guard.anchor(usage)
        if (usage > TOTAL_CACHE_BUDGET) {
            val evictable = all.filter { !guard.isLive(it.name) }.sortedBy { it.lastModified() }
            for (old in evictable) {
                if (usage <= TOTAL_CACHE_BUDGET) break
                if (runCatching { old.deleteRecursively(); true }.getOrDefault(false)) {
                    usage -= sizes[old] ?: 0L
                    forgetSourcesUnder(old)
                }
            }
            guard.anchor(usage)
        }
    }

    private fun enforceTotalBudget(ctx: Context, extraBytes: Long) {
        // Live batches are never evicted: a concurrent import's dir must not
        // be deleted mid-write (the shared pool already bounds concurrent
        // allocation; this trim is the cache-policy safety net).
        val dirs = stagingRoot(ctx).listFiles { f -> f.isDirectory && !guard.isLive(f.name) }
            ?.sortedBy { it.lastModified() } ?: return
        var total = dirs.sumOf { runCatching { sizeOf(it) }.getOrDefault(0L) } + extraBytes
        for (old in dirs) {
            if (total <= TOTAL_CACHE_BUDGET) break
            val freed = runCatching { sizeOf(old) }.getOrDefault(0L)
            if (runCatching { old.deleteRecursively(); true }.getOrDefault(false)) {
                total -= freed
                forgetSourcesUnder(old)
            }
        }
    }

    /**
     * Atomic byte budget shared by every stream in one staging batch.
     *
     * Chunks are reserved before they are read (CAS on the remaining
     * budget) so concurrent readers can never overbook the batch cap;
     * only the unused part of a partial read is refunded, and bytes that
     * were actually read are never refunded — even when the later staging
     * or writing of the file fails, so a lying sender cannot retry the
     * same batch budget away.
     */
    internal class BatchBudget(cap: Long) {
        private val remaining = java.util.concurrent.atomic.AtomicLong(cap)

        /** Bytes still reservable in this batch (never negative). */
        fun remaining(): Long = remaining.get().coerceAtLeast(0L)

        /** Reserve [n] bytes up front; false when they no longer fit.
         *  Zero reserves nothing (trivially granted); a negative request is
         *  refused instead of silently INFLATING the budget. */
        fun tryReserve(n: Long): Boolean {
            if (n <= 0L) return n == 0L
            while (true) {
                val left = remaining.get()
                if (n > left) return false
                if (remaining.compareAndSet(left, left - n)) return true
            }
        }

        /**
         * Give back the part of a reservation that was not read. Refunds
         * are capped at what was actually reserved (and the caller only
         * refunds the unread remainder, so read bytes never return).
         */
        fun refund(unused: Long) {
            if (unused > 0) remaining.addAndGet(unused)
        }
    }

    /**
     * Process-wide accounting for the [TOTAL_CACHE_BUDGET] staging-cache
     * cap, shared by every import batch. Reads reserve bytes from this pool
     * BEFORE they happen (on top of the per-batch budget), so concurrent
     * imports cannot jointly over-allocate the cache; bytes that landed on
     * disk stay debited, unread remainders are refunded, and the pool is
     * re-anchored from real disk usage at each batch start ([reconcileCache])
     * so drift self-heals. All operations run under one lock: chunk-level
     * critical sections are tiny, and the batch-start scan briefly pauses
     * other batches' reservations instead of letting them over-allocate.
     */
    internal class StagingGuard(private val budgetBytes: Long) {
        private val lock = Any()
        private var remaining = budgetBytes
        private val live = HashMap<String, Long>()

        fun <T> underLock(block: () -> T): T = synchronized(lock, block)

        fun isLive(batchId: String): Boolean = synchronized(lock) { batchId in live }

        fun register(batchId: String) {
            synchronized(lock) { live.putIfAbsent(batchId, 0L) }
        }

        fun release(batchId: String) {
            synchronized(lock) { live.remove(batchId) }
        }

        fun remainingBytes(): Long = synchronized(lock) { remaining }

        /**
         * Recompute the pool from measured disk usage plus other batches'
         * in-flight reservations. Called at batch start (under [underLock])
         * after a fresh scan.
         */
        fun anchor(diskUsageBytes: Long) {
            synchronized(lock) {
                remaining = (budgetBytes - diskUsageBytes - inflightBytes()).coerceIn(0L, budgetBytes)
            }
        }

        private fun inflightBytes(): Long = live.values.sum()

        fun tryReserve(batchId: String, n: Long): Boolean = synchronized(lock) {
            if (n <= 0L) return true
            if (n > remaining) return false
            remaining -= n
            live.merge(batchId, n, Long::plus)
            true
        }

        fun refund(batchId: String, n: Long) {
            if (n <= 0L) return
            synchronized(lock) {
                remaining += n
                live.merge(batchId, -n, Long::plus)
            }
        }

        /**
         * [n] read bytes were written to disk: the pool stays debited (the
         * bytes are on disk now, visible to the next disk scan), but they
         * leave the batch's in-flight count.
         */
        fun written(batchId: String, n: Long) {
            if (n <= 0L) return
            synchronized(lock) { live.merge(batchId, -n, Long::plus) }
        }
    }

    private val guard = StagingGuard(TOTAL_CACHE_BUDGET)

    // Bounded process-local provenance for staged files. The URI is metadata,
    // not a filesystem path and not a retained permission grant.
    private val sourceUris = object : LinkedHashMap<String, String>(32, 0.75f, true) {}
    private const val MAX_SOURCE_RECORDS = 256

    internal fun sourceUriFor(stagedPath: String): String? = synchronized(sourceUris) {
        sourceUris[File(stagedPath).absolutePath]
    }

    /** Cache copy recorded for [sourceUri], if one is still present. */
    internal fun stagedCopyFor(sourceUri: String): String? = synchronized(sourceUris) {
        sourceUris.entries.firstOrNull { it.value == sourceUri }?.key
    }

    private fun rememberSource(staged: File, source: Uri) = synchronized(sourceUris) {
        sourceUris[staged.absolutePath] = source.toString()
        while (sourceUris.size > MAX_SOURCE_RECORDS) {
            val oldest = sourceUris.entries.iterator()
            if (!oldest.hasNext()) break
            oldest.next()
            oldest.remove()
        }
    }

    /** Drops provenance entries of a staging dir that was evicted or purged. */
    private fun forgetSourcesUnder(dir: File) = synchronized(sourceUris) {
        val prefix = dir.absolutePath + File.separator
        val it = sourceUris.keys.iterator()
        while (it.hasNext()) if (it.next().startsWith(prefix)) it.remove()
    }

    /**
     * Copies the untrusted streams into a fresh staging dir. Runs entirely on
     * [AppDispatchers.untrustedIo] so a slow or hostile sender can never
     * starve the app's general-purpose I/O lane, and enforces the one
     * batch-level cap from [streamingCapFor] atomically while copying.
     */
    suspend fun stage(
        ctx: Context,
        uris: List<Uri>,
        confirmed: Boolean = false
    ): List<File> = withContext(AppDispatchers.untrustedIo) {
        if (uris.size > MAX_FILES) throw IOException("limit")
        // The batch dir is registered for its whole lifetime: eviction and
        // the stale purge must never delete a dir another batch (or this
        // one) is still writing into.
        val batchId = UUID.randomUUID().toString()
        guard.register(batchId)
        val dir = File(stagingRoot(ctx), batchId)
        try {
            // Reconcile the shared pool with the real disk state, then
            // create the batch dir and copy under the batch + global caps.
            reconcileCache(ctx)
            if (!dir.mkdirs()) throw IOException("cache")
            // One aggregate cap for the whole batch; declared sizes of the
            // individual uris are untrusted and never widen it (streamingCapFor
            // ignores the declared value entirely).
            val budget = BatchBudget(streamingCapFor(0L, confirmed))
            val out = ArrayList<File>(uris.size)
            for (uri in uris) {
                val staged = copyOneToStaging(ctx, uri, dir, budget, batchId)
                rememberSource(staged, uri)
                out += staged
            }
            // Trim policy safety net under the pool lock (live dirs excluded,
            // this batch's own bytes counted through extraBytes), then re-anchor
            // the shared pool to the real disk state after the eviction pass.
            guard.underLock {
                enforceTotalBudget(ctx, extraBytes = totalBytesOf(out))
                val after = stagingRoot(ctx).listFiles { f -> f.isDirectory }
                    ?.sumOf { d -> runCatching { sizeOf(d) }.getOrDefault(0L) } ?: 0L
                guard.anchor(after)
            }
            return@withContext out
        } catch (t: Throwable) {
            runCatching { dir.deleteRecursively() }
            throw t
        } finally {
            guard.release(batchId)
        }
    }

    /**
     * Streams one untrusted uri into [dir] under a collision-free name,
     * reserving every read chunk from the shared [budget] before it is read
     * (partial reads refund only the unread part; read bytes never return).
     */
    private fun copyOneToStaging(ctx: Context, uri: Uri, dir: File, budget: BatchBudget, batchId: String): File {
        var name: String? = null
        var mime: String? = null
        if (uri.scheme == "content") {
            name = boundedMetadata {
                var found: String? = null
                runCatching {
                    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) found = c.getString(0)
                    }
                }
                found
            }
            mime = boundedMetadata { runCatching { ctx.contentResolver.getType(uri) }.getOrNull() }
        }
        val rawName = name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        val safe = stagedNameFor(rawName, mime)
        val unique = org.openfilemanager.core.NameRules.uniqueName(safe) { c -> File(dir, c).exists() }
        val target = File(dir, unique)
        val input = when (uri.scheme) {
            "content" -> ctx.contentResolver.openInputStream(uri)
            else -> null
        } ?: throw IOException("read")
        // withTimeout cannot interrupt a blocking InputStream.read():
        // close the descriptor from an independent scheduler thread so a
        // hung ContentProvider cannot wedge an untrustedIo lane forever.
        val watchdog = streamWatchdog.schedule(
            java.lang.Runnable {
                try { runCatching { input.close() } } catch (_: Throwable) { /* never kill the watchdog */ }
            },
            STREAM_TIMEOUT_MS,
            java.util.concurrent.TimeUnit.MILLISECONDS
        )
        try {
            input.use { ins ->
                target.outputStream().use { os ->
                    copyStreamUnderBudget(ins, os, budget, guard, batchId)
                }
            }
        } finally {
            watchdog.cancel(false)
        }
        return target
    }

    /**
     * Streams [input] into [output] under the batch-level [budget] and the
     * process-wide staging pool [guard] (batch id [batchId]). Reservations
     * are CLAMPED to the remaining budget — a partial final chunk must not
     * require a whole CHUNK_BYTES reservation, or any stream whose size
     * lands within CHUNK_BYTES of the cap would be wrongly rejected. At
     * exactly zero remaining, a one-byte EOF probe distinguishes "the
     * stream ended exactly at the cap" (accepted) from "data beyond the
     * cap" (rejected). Read bytes are never refunded to either budget.
     * Android-free (java.io only) so the boundary behavior is unit-testable
     * on the JVM. Returns the copied byte count.
     */
    internal fun copyStreamUnderBudget(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        budget: BatchBudget,
        guard: StagingGuard,
        batchId: String
    ): Long {
        val buf = ByteArray(CHUNK_BYTES)
        var copied = 0L
        while (true) {
            val left = budget.remaining()
            if (left <= 0L) {
                // At the cap: EOF accepts (exact fit), any data rejects. A
                // stream may legally return 0 before EOF, so retry the probe.
                var probe = input.read(buf, 0, 1)
                while (probe == 0) probe = input.read(buf, 0, 1)
                if (probe < 0) break
                throw IOException("size")
            }
            val want = minOf(CHUNK_BYTES.toLong(), left).toInt()
            if (!budget.tryReserve(want.toLong())) throw IOException("size")
            if (!guard.tryReserve(batchId, want.toLong())) {
                budget.refund(want.toLong())
                throw IOException("size")
            }
            val r: Int
            try {
                r = input.read(buf, 0, want)
            } catch (t: Throwable) {
                budget.refund(want.toLong())
                guard.refund(batchId, want.toLong())
                throw t
            }
            if (r < 0) {
                budget.refund(want.toLong())
                guard.refund(batchId, want.toLong())
                break
            }
            copied += r
            budget.refund((want - r).toLong())
            guard.refund(batchId, (want - r).toLong())
            // Single per-stream ceiling, checked through the same predicate
            // the cap tests exercise.
            if (exceedsStreamingCap(copied, MAX_BYTES)) throw IOException("size")
            output.write(buf, 0, r)
            // Written bytes stay debited in the pool; they leave the
            // in-flight count (visible to disk scans now). On a write
            // failure they stay counted as in-flight: conservative.
            guard.written(batchId, r.toLong())
        }
        return copied
    }

    private fun totalBytesOf(files: List<File>): Long = files.sumOf { it.length() }
}
