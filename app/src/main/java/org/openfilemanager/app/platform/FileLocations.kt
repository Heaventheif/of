package org.openfilemanager.app.platform

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import org.openfilemanager.core.FileSource
import org.openfilemanager.core.LocalFileSource
import org.openfilemanager.core.MimeTypes

/**
 * Identity helpers for locations that may be a filesystem path or a content
 * URI. A location is a plain path unless it starts with `content://` or
 * `file://`, so existing path-based call sites keep working unchanged.
 */
object FileLocations {
    private data class Known(val name: String, val mime: String?)

    // Bounded provenance cache: providers are queried once, off the main
    // thread, when a file is received; UI code then reads names cheaply.
    private val known = object : LinkedHashMap<String, Known>(32, 0.75f, true) {}
    private const val MAX_KNOWN = 256

    fun isContentUri(location: String): Boolean = location.startsWith("content://")

    fun isFileUri(location: String): Boolean = location.startsWith("file://")

    fun isUri(location: String): Boolean = isContentUri(location) || isFileUri(location)

    /** Real file for a plain path (or `file://` URI); null for provider URIs. */
    fun fileOf(location: String): File? = when {
        isContentUri(location) -> null
        isFileUri(location) -> Uri.parse(location).path?.let(::File)
        else -> File(location)
    }

    /** Provable local path, or null when the bytes come from a provider. */
    fun localPathOf(location: String): String? = fileOf(location)?.absolutePath

    fun androidUri(location: String): Uri =
        if (isUri(location)) Uri.parse(location) else Uri.fromFile(File(location))

    fun source(ctx: Context, location: String): FileSource =
        fileOf(location)?.let { LocalFileSource(it) } ?: UriFileSource(ctx, androidUri(location))

    /** Coil accepts both File and Uri models and streams content URIs itself. */
    fun coilModel(location: String): Any = fileOf(location) ?: androidUri(location)

    fun remember(location: String, name: String, mime: String?) {
        if (name.isBlank()) return
        synchronized(known) {
            known[location] = Known(name, mime)
            while (known.size > MAX_KNOWN) {
                val oldest = known.entries.iterator()
                if (!oldest.hasNext()) break
                oldest.next()
                oldest.remove()
            }
        }
    }

    private fun knownOf(location: String): Known? = synchronized(known) { known[location] }

    /** MIME recorded when the location was received, without a provider call. */
    fun cachedMime(location: String): String? =
        fileOf(location)?.let { MimeTypes.byExtension(it.name) } ?: knownOf(location)?.mime

    /** Cheap display name: never queries a provider. */
    fun displayName(location: String): String =
        fileOf(location)?.name
            ?: knownOf(location)?.name
            ?: Uri.parse(location).lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: location

    /** MIME type; for provider URIs this may perform a binder call, so use off the main thread. */
    fun mimeType(ctx: Context, location: String): String? {
        val file = fileOf(location)
        if (file != null) return MimeTypes.byExtension(file.name)
        return knownOf(location)?.mime ?: runCatching { ctx.contentResolver.getType(androidUri(location)) }.getOrNull()
    }

    /**
     * Read-access check used when restoring routes after process death.
     * Provider-backed locations are probed with a short-lived descriptor
     * open; run on an I/O dispatcher.
     */
    fun exists(ctx: Context, location: String): Boolean {
        val file = fileOf(location)
        if (file != null) return file.exists()
        return runCatching {
            ctx.contentResolver.openAssetFileDescriptor(androidUri(location), "r")?.use { true } ?: false
        }.getOrDefault(false)
    }

    fun openInput(ctx: Context, location: String): InputStream =
        source(ctx, location).openInputStream()

    fun openOutput(ctx: Context, location: String): OutputStream =
        source(ctx, location).openOutputStream()
}
