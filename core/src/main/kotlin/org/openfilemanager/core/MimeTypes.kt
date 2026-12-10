package org.openfilemanager.core

object MimeTypes {

    private val BY_EXTENSION = mapOf(
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif",
        "webp" to "image/webp", "bmp" to "image/bmp", "svg" to "image/svg+xml",
        "txt" to "text/plain", "md" to "text/markdown", "json" to "application/json",
        "xml" to "text/xml", "html" to "text/html", "css" to "text/css", "csv" to "text/csv",
        "pdf" to "application/pdf",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "zip" to "application/zip", "apk" to "application/vnd.android.package-archive",
        "jar" to "application/java-archive", "gz" to "application/gzip", "xz" to "application/x-xz",
        "tar" to "application/x-tar", "tgz" to "application/gzip", "txz" to "application/x-xz",
        "mp3" to "audio/mpeg", "ogg" to "audio/ogg", "flac" to "audio/flac", "wav" to "audio/wav",
        "m4a" to "audio/mp4", "aac" to "audio/aac", "opus" to "audio/ogg", "mid" to "audio/midi"
    )

    fun byExtension(name: String): String? =
        name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT).let { if (it.isEmpty()) null else BY_EXTENSION[it] }

    fun isImage(mime: String?): Boolean = mime != null && mime.startsWith("image/") && mime != "image/svg+xml"

    fun isAudio(mime: String?): Boolean = mime != null && mime.startsWith("audio/")

    fun isVideo(mime: String?): Boolean = mime != null && mime.startsWith("video/")
}
