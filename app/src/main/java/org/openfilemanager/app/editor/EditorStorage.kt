package org.openfilemanager.app.editor

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import org.openfilemanager.app.platform.FileLocations
import org.openfilemanager.core.AtomicIO

/** Thrown when a stream exceeds the editor limit before its size was known. */
internal class EditorTooLargeException : IOException("editor content exceeds the size limit")

/** Byte-level contract the editor needs from a path or provider URI. */
internal interface EditorStorage {
    fun exists(location: String): Boolean
    fun sizeBytes(location: String): Long?
    fun canWrite(location: String): Boolean
    fun readBytes(location: String): ByteArray

    /**
     * Writes [bytes]. [original] is the verified current content and is used
     * for rollback when [location] cannot be written atomically.
     */
    fun writeBytes(location: String, bytes: ByteArray, original: ByteArray)
}

/** Traditional filesystem storage with atomic replace. */
internal class PathEditorStorage : EditorStorage {
    override fun exists(location: String): Boolean = File(location).isFile

    override fun sizeBytes(location: String): Long? = File(location).takeIf { it.isFile }?.length()

    override fun canWrite(location: String): Boolean = File(location).let { it.exists() && it.canWrite() }

    override fun readBytes(location: String): ByteArray =
        File(location).inputStream().use { readBounded(it) }

    override fun writeBytes(location: String, bytes: ByteArray, original: ByteArray) {
        AtomicIO.atomicWrite(File(location).toPath()) { it.write(bytes) }
    }
}

/**
 * Storage that also accepts ContentProvider URIs. URI writes are not atomic:
 * the verified original content is kept as a rollback copy and restored when
 * the provider write fails.
 */
internal class LocationEditorStorage(private val context: Context) : EditorStorage {
    override fun exists(location: String): Boolean {
        val file = FileLocations.fileOf(location)
        if (file != null) return file.isFile
        return runCatching { FileLocations.openInput(context, location).use { true } }.getOrDefault(false)
    }

    override fun sizeBytes(location: String): Long? {
        val file = FileLocations.fileOf(location)
        if (file != null) return file.takeIf { it.isFile }?.length()
        return runCatching { FileLocations.source(context, location).sizeBytes() }.getOrNull()
    }

    override fun canWrite(location: String): Boolean {
        val file = FileLocations.fileOf(location)
        if (file != null) return file.exists() && file.canWrite()
        return runCatching { FileLocations.source(context, location).canWrite() }.getOrDefault(false)
    }

    override fun readBytes(location: String): ByteArray =
        FileLocations.openInput(context, location).use { readBounded(it) }

    override fun writeBytes(location: String, bytes: ByteArray, original: ByteArray) {
        val file = FileLocations.fileOf(location)
        if (file != null) {
            AtomicIO.atomicWrite(file.toPath()) { it.write(bytes) }
            return
        }
        val uri = FileLocations.androidUri(location)
        // Back up before truncating: the provider write itself is not atomic.
        val recovery = recoveryFile(location)
        AtomicIO.atomicWrite(recovery.toPath()) { it.write(original) }
        try {
            val out = context.contentResolver.openOutputStream(uri, "wt")
                ?: throw IOException("no write stream for $uri")
            out.use {
                it.write(bytes)
                it.flush()
            }
            recovery.delete()
        } catch (t: Throwable) {
            // Best effort: put the verified original content back. If the
            // provider refuses, the recovery copy stays on disk.
            runCatching {
                context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(original) }
            }
            throw t
        }
    }

    private fun recoveryFile(location: String): File {
        val dir = File(context.filesDir, "editor-recovery").apply { mkdirs() }
        pruneEditorRecovery(context.filesDir)
        val digest = MessageDigest.getInstance("SHA-256").digest(location.toByteArray(Charsets.UTF_8))
        return File(dir, digest.joinToString("") { "%02x".format(it) }.take(24) + ".bak")
    }
}

/** Recovery rollback copies older than this are pruned. */
internal const val EDITOR_RECOVERY_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L

/**
 * Deletes editor recovery .bak copies older than [EDITOR_RECOVERY_MAX_AGE_MS].
 * A failed provider write leaves its backup on disk forever; this bounds the
 * growth without touching recent backups that may still be needed.
 */
internal fun pruneEditorRecovery(filesDir: File, nowMs: Long = System.currentTimeMillis()) {
    val dir = File(filesDir, "editor-recovery")
    if (!dir.isDirectory) return
    val cutoff = nowMs - EDITOR_RECOVERY_MAX_AGE_MS
    dir.listFiles { f -> f.isFile && f.name.endsWith(".bak") && f.lastModified() < cutoff }
        ?.forEach { runCatching { it.delete() } }
}

/** Reads at most [TextEditorState.MAX_BYTES] from [input], rejecting larger content. */
internal fun readBounded(input: InputStream): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    var total = 0
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        total += n
        if (total > TextEditorState.MAX_BYTES) throw EditorTooLargeException()
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}
