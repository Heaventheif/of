package org.openfilemanager.core

enum class FileKind {
    IMAGE, VIDEO, AUDIO, ARCHIVE, PDF,
    DOCUMENT, SPREADSHEET, PRESENTATION, CODE, TEXT, OTHER
}

object FileKinds {
    private val BY_EXTENSION: Map<String, FileKind> = buildMap {
        fun register(kind: FileKind, vararg extensions: String) {
            for (extension in extensions) put(extension, kind)
        }
        register(FileKind.IMAGE, "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "svg")
        register(FileKind.VIDEO, "mp4", "mkv", "avi", "mov", "webm", "3gp")
        register(FileKind.AUDIO, "mp3", "wav", "flac", "aac", "ogg", "m4a", "opus")
        register(FileKind.ARCHIVE, "zip", "rar", "7z", "tar", "gz", "xz", "jar", "apk", "cbz", "epub", "tgz", "txz")
        register(FileKind.PDF, "pdf")
        register(FileKind.DOCUMENT, "doc", "docx", "odt", "rtf")
        register(FileKind.SPREADSHEET, "xls", "xlsx", "csv", "ods")
        register(FileKind.PRESENTATION, "ppt", "pptx", "odp")
        register(FileKind.CODE, "kt", "java", "py", "js", "ts", "html", "css", "xml", "json", "c", "cpp", "h")
        register(FileKind.TEXT, "txt", "md", "log", "yml", "yaml", "ini", "conf", "properties", "sh")
    }

    private val UNEXTRACTABLE_EXTENSIONS = setOf("rar", "7z")

    fun of(name: String): FileKind =
        BY_EXTENSION[extensionOf(name)] ?: FileKind.OTHER

    /**
     * Shared routing decision for extension-less incoming files: a known
     * extension wins; otherwise the provider MIME type decides the kind.
     */
    fun of(name: String, mimeType: String?): FileKind {
        BY_EXTENSION[extensionOf(name)]?.let { return it }
        return kindOfMime(mimeType) ?: FileKind.OTHER
    }

    private fun kindOfMime(mimeType: String?): FileKind? =
        when (mimeType?.substringBefore(';')?.trim()?.lowercase(java.util.Locale.ROOT)) {
        "application/pdf" -> FileKind.PDF
        "application/zip", "application/x-zip-compressed" -> FileKind.ARCHIVE
        "application/gzip", "application/x-tar", "application/x-xz" -> FileKind.ARCHIVE
        "application/msword", "application/rtf", "text/rtf",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.oasis.opendocument.text" -> FileKind.DOCUMENT
        "application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.oasis.opendocument.presentation" -> FileKind.PRESENTATION
        "application/vnd.ms-excel", "text/csv",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.oasis.opendocument.spreadsheet" -> FileKind.SPREADSHEET
        else -> when {
            mimeType == null -> null
            mimeType.startsWith("image/", ignoreCase = true) -> FileKind.IMAGE
            mimeType.startsWith("audio/", ignoreCase = true) -> FileKind.AUDIO
            mimeType.startsWith("video/", ignoreCase = true) -> FileKind.VIDEO
            mimeType.startsWith("text/", ignoreCase = true) -> FileKind.TEXT
            else -> null
        }
    }

    fun isImage(name: String): Boolean = of(name) == FileKind.IMAGE

    fun isVideo(name: String): Boolean = of(name) == FileKind.VIDEO

    fun isArchive(name: String): Boolean = of(name) == FileKind.ARCHIVE

    fun isExtractableArchive(name: String): Boolean =
        isArchive(name) && extensionOf(name) !in UNEXTRACTABLE_EXTENSIONS

    private fun extensionOf(name: String): String =
        name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
}
