package org.openfilemanager.core

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

class DraftStore(private val dir: Path) {

    private fun ensureDir() {
        if (!Files.isDirectory(dir)) Files.createDirectories(dir)
    }

    fun keyOf(filePath: String): String =
        MessageDigest.getInstance("SHA-256").digest(filePath.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }.take(16)

    private fun draftPath(key: String): Path = dir.resolve("$key.draft")

    fun save(filePath: String, text: String) {
        ensureDir()
        val payload = filePath + "\n\u0000\n" + text
        AtomicIO.atomicWrite(draftPath(keyOf(filePath))) { out ->
            out.write(payload.toByteArray(StandardCharsets.UTF_8))
        }
    }

    fun load(filePath: String): String? {
        val f = draftPath(keyOf(filePath))
        if (!Files.exists(f)) return null
        return runCatching {
            val content = String(Files.readAllBytes(f), StandardCharsets.UTF_8)
            val sep = content.indexOf("\n\u0000\n")
            if (sep < 0) null
            else {
                val storedPath = content.substring(0, sep)
                if (storedPath != filePath) null else content.substring(sep + 3)
            }
        }.getOrNull()
    }

    fun remove(filePath: String) {
        Files.deleteIfExists(draftPath(keyOf(filePath)))
    }

    fun exists(filePath: String): Boolean = Files.exists(draftPath(keyOf(filePath)))

    fun prune(maxAgeMillis: Long): Int {
        if (!Files.isDirectory(dir)) return 0
        val cutoff = System.currentTimeMillis() - maxAgeMillis
        var removed = 0
        Files.list(dir).use { stream ->
            stream.filter { it.fileName.toString().endsWith(".draft") }.forEach { f ->
                // The file may disappear between listing and stat/delete.
                val modified = runCatching { Files.getLastModifiedTime(f).toMillis() }.getOrNull() ?: return@forEach
                if (modified < cutoff) {
                    if (runCatching { Files.deleteIfExists(f) }.getOrDefault(false)) removed++
                }
            }
        }
        return removed
    }
}
