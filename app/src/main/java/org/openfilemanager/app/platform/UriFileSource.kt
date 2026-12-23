package org.openfilemanager.app.platform

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import org.openfilemanager.core.FileSource

/**
 * [FileSource] for a ContentProvider URI. Metadata queries may block on the
 * provider, so callers run them off the main thread.
 */
class UriFileSource(
    context: Context,
    private val uri: Uri,
    private val knownName: String? = null,
    private val knownMimeType: String? = null
) : FileSource {

    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver

    private class ProviderMeta(
        val name: String?,
        val size: Long?,
        val lastModified: Long?,
        val flags: Int?
    )

    private val meta: ProviderMeta by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { queryMeta() }

    override val identity: String = uri.toString()
    override val sourceUri: String = uri.toString()
    override val localPath: String? = null

    override val displayName: String
        get() = knownName?.takeIf { it.isNotBlank() }
            ?: meta.name?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "file"

    override val mimeType: String?
        get() = knownMimeType ?: runCatching { resolver.getType(uri) }.getOrNull()

    override fun sizeBytes(): Long? = meta.size?.takeIf { it >= 0L }

    override fun lastModified(): Long? = meta.lastModified?.takeIf { it > 0L }

    // A granted read URI is the normal case; openInputStream still reports a
    // revoked or unavailable grant honestly.
    override fun canRead(): Boolean = true

    override fun canWrite(): Boolean {
        // Without provider flags a write cannot be proven; saving then stays
        // disabled instead of truncating a file we may not write.
        val flags = meta.flags ?: return false
        return flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE != 0
    }

    override fun openInputStream(): InputStream =
        resolver.openInputStream(uri) ?: throw FileNotFoundException("no read stream for $uri")

    override fun openOutputStream(): OutputStream =
        resolver.openOutputStream(uri, "wt") ?: throw FileNotFoundException("no write stream for $uri")

    // A seekable descriptor is provider-dependent; the cache layer probes it
    // before materializing.
    override fun requiresLocalCopyForRandomAccess(): Boolean = true

    private fun queryMeta(): ProviderMeta {
        var name: String? = null
        var size: Long? = null
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIndex >= 0 && !cursor.isNull(nameIndex)) name = cursor.getString(nameIndex)
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
                    }
                }
        }
        var modified: Long? = null
        var flags: Int? = null
        if (DocumentsContract.isDocumentUri(appContext, uri)) {
            runCatching {
                resolver.query(
                    uri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                        DocumentsContract.Document.COLUMN_FLAGS
                    ),
                    null, null, null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val modifiedIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                        if (modifiedIndex >= 0 && !cursor.isNull(modifiedIndex)) modified = cursor.getLong(modifiedIndex)
                        val flagsIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)
                        if (flagsIndex >= 0 && !cursor.isNull(flagsIndex)) flags = cursor.getInt(flagsIndex)
                    }
                }
            }
        }
        return ProviderMeta(name, size, modified, flags)
    }

    companion object {
        /** True when the temporary grant carried the persistable flag. */
        fun isPersistableGrant(intentFlags: Int): Boolean =
            intentFlags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0
    }
}
