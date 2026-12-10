package org.openfilemanager.app.platform

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.util.UUID

object IncomingFiles {
    private const val MAX_FILES = 50
    private const val MAX_BYTES = 512L * 1024 * 1024

    private const val TOTAL_CACHE_BUDGET = 2L * 1024 * 1024 * 1024

    /** Imports above this declared size need a user confirmation first. */
    const val CONFIRM_THRESHOLD_BYTES = 64L * 1024 * 1024

    fun isAcceptableScheme(scheme: String?): Boolean = scheme == "content"

    /** Sum of the sizes the sending app declares for the uris (0 when unknown). */
    fun declaredTotalBytes(ctx: Context, uris: List<Uri>): Long {
        var total = 0L
        for (uri in uris) {
            if (uri.scheme != "content") continue
            runCatching {
                ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) total += c.getLong(0).coerceAtLeast(0L) }
            }
        }
        return total
    }

    /** True when the import is large enough to ask the user before staging. */
    fun needsConfirmation(declaredBytes: Long): Boolean = declaredBytes > CONFIRM_THRESHOLD_BYTES

    /** Megabyte-rounded display size for the confirmation dialog. */
    fun toMegabytes(bytes: Long): Long = bytes / BYTES_PER_MB

    private const val BYTES_PER_MB = 1024L * 1024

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
        runCatching { intent.clipData?.let { c -> for (i in 0 until c.itemCount) add(c.getItemAt(i).uri) } }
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
        stagingRoot(ctx).listFiles { f -> f.isDirectory && f.lastModified() < cutoff }
            ?.forEach { runCatching { it.deleteRecursively() } }
        // Directories from the old incoming_<uuid> layout are unreachable by
        // any current code path; age-gated delete just like the new layout.
        ctx.cacheDir.listFiles { f ->
            f.isDirectory && f.name.startsWith(LEGACY_STAGING_PREFIX) && f.lastModified() < cutoff
        }?.forEach { runCatching { it.deleteRecursively() } }
    }

    private fun sizeOf(dir: File): Long =
        dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    private fun enforceTotalBudget(ctx: Context, extraBytes: Long, keep: File? = null) {
        val dirs = stagingRoot(ctx).listFiles { f -> f.isDirectory && f != keep }
            ?.sortedBy { it.lastModified() } ?: return
        var total = dirs.sumOf { runCatching { sizeOf(it) }.getOrDefault(0L) } + extraBytes
        for (old in dirs) {
            if (total <= TOTAL_CACHE_BUDGET) break
            val freed = runCatching { sizeOf(old) }.getOrDefault(0L)
            if (runCatching { old.deleteRecursively(); true }.getOrDefault(false)) {
                total -= freed
            }
        }
    }

    fun stage(ctx: Context, uris: List<Uri>): List<File> {
        if (uris.size > MAX_FILES) throw IOException("limit")
        purgeStale(ctx)
        enforceTotalBudget(ctx, extraBytes = 0L)
        val dir = File(stagingRoot(ctx), UUID.randomUUID().toString())
            .also { if (!it.mkdirs()) throw IOException("cache") }
        try {
            var total = 0L
            val out = ArrayList<File>()
            for (uri in uris) {
                var name: String? = null
                if (uri.scheme == "content") runCatching {
                    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) name = c.getString(0)
                    }
                }
                val safe = (name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file")
                    .replace(Regex("[\\\\/:*?\"<>|\u0000]"), "_").trim().ifEmpty { "file" }.let { s ->
                        var end = minOf(s.length, 120)
                        while (end > 0 && s.substring(0, end).toByteArray(Charsets.UTF_8).size > 200) end--
                        s.substring(0, end).ifEmpty { "file" }
                    }
                    .let { if (it == "." || it == "..") "file" else it }
                val unique = org.openfilemanager.core.NameRules.uniqueName(safe) { c -> File(dir, c).exists() }
                val target = File(dir, unique)
                val input = when (uri.scheme) {
                    "content" -> ctx.contentResolver.openInputStream(uri)
                    else -> null
                } ?: throw IOException("read")
                input.use { ins ->
                    target.outputStream().use { os ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val r = ins.read(buf); if (r < 0) break
                            total += r
                            if (total > MAX_BYTES) throw IOException("size")
                            os.write(buf, 0, r)
                        }
                    }
                }
                out += target
            }
            // MAX_BYTES (512 MiB) is far below TOTAL_CACHE_BUDGET (2 GiB), so a
            // single staged batch can never exceed the budget by itself; the
            // budget is enforced by evicting older staging dirs above.
            enforceTotalBudget(ctx, extraBytes = total, keep = dir)
            return out
        } catch (t: Throwable) {
            runCatching { dir.deleteRecursively() }
            throw t
        }
    }
}
