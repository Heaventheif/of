package org.openfilemanager.imageedit.draft

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

class EditorDraftStore(private val dir: File) {

    private fun fileFor(imagePath: String) = File(dir, sha1(imagePath) + ".draft")

    fun exists(imagePath: String): Boolean = fileFor(imagePath).isFile

    fun write(draft: EditorDraft): Boolean = runCatching {
        val text = EditorDraftCodec.encode(draft)
        if (text.length > MAX_CHARS) return@runCatching false
        dir.mkdirs()
        val target = fileFor(draft.imagePath)
        // Unique temp name: two concurrent writes for the same image must not
        // share (and delete) each other's temp file.
        val tmp = File(dir, target.name + "." + java.util.UUID.randomUUID() + ".tmp")
        tmp.writeText(text, Charsets.UTF_8)
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        true
    }.getOrDefault(false)

    fun read(imagePath: String): EditorDraft? {
        val f = fileFor(imagePath)
        if (!f.isFile) return null
        val draft = runCatching { EditorDraftCodec.decode(f.readText(Charsets.UTF_8)) }.getOrNull()
        val src = File(imagePath)
        val valid = draft != null && draft.imagePath == imagePath && src.isFile &&
            src.length() == draft.imageSize && src.lastModified() == draft.imageModified
        if (!valid) { f.delete(); return null }
        return draft
    }

    fun delete(imagePath: String) { fileFor(imagePath).delete() }

    fun pruneOlderThan(maxAgeMs: Long, now: Long = System.currentTimeMillis()) {
        dir.listFiles()?.forEach { if (it.isFile && now - it.lastModified() > maxAgeMs) it.delete() }
    }

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    companion object {
        const val MAX_CHARS = 8_000_000

        /** Directory name under `filesDir`; shared with overlay pruning. */
        const val DIR_NAME = "imageedit_drafts"
    }
}
