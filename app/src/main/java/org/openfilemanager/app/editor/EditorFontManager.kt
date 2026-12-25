package org.openfilemanager.app.editor

import android.graphics.Typeface
import java.io.File
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.openfilemanager.core.NameRules

/**
 * Imported-font storage for the text editor (extracted from
 * TextEditorState; behavior unchanged).
 */
internal class EditorFontManager(
    private val fontsDir: File,
    private val io: CoroutineDispatcher,
    private val nowNs: () -> Long
) {

    /**
     * Cache of imported font files resolved to [Typeface]s, keyed by file
     * name. Owned here so import/delete of a font can evict its entry;
     * entries are otherwise unbounded in a process-lifetime map.
     */
    private val resolvedBaseFonts = ConcurrentHashMap<String, Typeface?>()

    fun resolveBaseFont(name: String): Typeface? =
        resolvedBaseFonts.computeIfAbsent(name) {
            runCatching { Typeface.Builder(File(fontsDir, it)).build() }.getOrNull()
        }

    private fun evictResolved(name: String) {
        resolvedBaseFonts.remove(name)
    }

    fun listImportedFonts(): List<String> =
        fontsDir.listFiles { f -> f.isFile && !f.name.startsWith(".") }?.map { it.name }?.sorted().orEmpty()

    fun deleteImportedFont(name: String) {
        evictResolved(name)
        File(fontsDir, name).delete()
    }

    suspend fun importFont(
        display: String?,
        openStream: (() -> InputStream?)?,
        canLoad: (File) -> Boolean
    ): String? = withContext(io) {
        runCatching {
            display ?: return@runCatching null
            val ext = NameRules.extensionOf(display).lowercase()
            if (ext != "ttf" && ext != "otf") return@runCatching null
            val safe = sanitize(display) ?: return@runCatching null
            val dir = fontsDir.apply { mkdirs() }
            val tmp = File(dir, ".import-${nowNs()}.tmp")
            try {
                val input = openStream?.invoke() ?: return@runCatching null
                input.use { inp ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > TextEditorState.MAX_FONT_BYTES) return@runCatching null
                            out.write(buf, 0, n)
                        }
                    }
                }
                if (!canLoad(tmp)) return@runCatching null
                val target = File(dir, safe)
                try {
                    Files.move(
                        tmp.toPath(), target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                evictResolved(safe)
                safe
            } finally {
                tmp.delete()
            }
        }.getOrNull()
    }

    internal fun sanitize(display: String): String? {
        val safe = display.replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").trimStart('.').take(80)
        return if (safe.isBlank()) null else safe
    }
}
