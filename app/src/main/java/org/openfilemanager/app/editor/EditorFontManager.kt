package org.openfilemanager.app.editor

import java.io.File
import java.io.InputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Imported-font storage for the text editor (extracted from
 * TextEditorState; behavior unchanged).
 */
internal class EditorFontManager(
    private val fontsDir: File,
    private val io: CoroutineDispatcher,
    private val nowNs: () -> Long
) {

    fun listImportedFonts(): List<String> =
        fontsDir.listFiles { f -> f.isFile && !f.name.startsWith(".") }?.map { it.name }?.sorted().orEmpty()

    fun deleteImportedFont(name: String) {
        File(fontsDir, name).delete()
    }

    suspend fun importFont(
        display: String?,
        openStream: (() -> InputStream?)?,
        canLoad: (File) -> Boolean
    ): String? = withContext(io) {
        runCatching {
            display ?: return@runCatching null
            val ext = display.substringAfterLast('.', "").lowercase()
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
                if (target.exists()) target.delete()
                if (tmp.renameTo(target)) safe else null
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
