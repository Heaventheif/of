package org.openfilemanager.core

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * A byte source that may be a plain filesystem file or an opaque,
 * provider-backed URI. Consumers must not assume that a real path exists.
 */
interface FileSource {
    /** Stable identity for cache and draft keys: `file:<path>` or the original URI. */
    val identity: String
    val displayName: String
    val mimeType: String?
    /** Original provider URI, or null for a plain filesystem file. */
    val sourceUri: String?
    /** Provable filesystem path, or null when the bytes are provider-backed. */
    val localPath: String?

    /** Declared size in bytes, or null when the source cannot report one. */
    fun sizeBytes(): Long?
    /** Last modification time in epoch millis, or null when unavailable. */
    fun lastModified(): Long?

    fun canRead(): Boolean

    /** Best-effort write capability; the actual write may still be refused. */
    fun canWrite(): Boolean

    fun openInputStream(): InputStream

    /** Callers check [canWrite] first; providers may still refuse with an exception. */
    fun openOutputStream(): OutputStream

    /**
     * True when operations that need random access (archive browsing, PDF
     * seek, in-place rewrite) must first materialize a local copy.
     */
    fun requiresLocalCopyForRandomAccess(): Boolean
}

/** [FileSource] for a plain filesystem file, the traditional path case. */
class LocalFileSource(private val file: File) : FileSource {
    override val identity: String get() = "file:" + file.absolutePath
    override val displayName: String get() = file.name
    override val mimeType: String? get() = MimeTypes.byExtension(file.name)
    override val sourceUri: String? get() = null
    override val localPath: String get() = file.absolutePath

    override fun sizeBytes(): Long? = file.length().takeIf { file.isFile }
    override fun lastModified(): Long? = file.lastModified().takeIf { it > 0L }
    override fun canRead(): Boolean = file.canRead()
    override fun canWrite(): Boolean = file.canWrite()
    override fun openInputStream(): InputStream = FileInputStream(file)
    override fun openOutputStream(): OutputStream = FileOutputStream(file)
    override fun requiresLocalCopyForRandomAccess(): Boolean = false
}
