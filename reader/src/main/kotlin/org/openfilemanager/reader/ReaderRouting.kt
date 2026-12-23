package org.openfilemanager.reader

import java.io.File

object ReaderRouting {
    fun isBuiltInReader(name: String, mimeType: String? = null): Boolean =
        if (name.contains('.')) formatOf(name) != null || isLegacyDoc(name) || isPresentation(name)
        else when (mimeType?.lowercase()) {
            "application/pdf" -> true
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> true
            "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> true
            "application/msword" -> true
            else -> false
        }

    fun formatOf(name: String): ReaderFormat? = when (name.substringAfterLast('.', "").lowercase()) {
        "pdf" -> ReaderFormat.PDF
        "docx" -> ReaderFormat.DOCX
        else -> null
    }

    fun isPresentation(name: String): Boolean = name.substringAfterLast('.', "").equals("pptx", ignoreCase = true)

    fun isLegacyDoc(name: String): Boolean = name.substringAfterLast('.', "").equals("doc", ignoreCase = true)

    fun formatOf(file: File): ReaderFormat? = formatOf(file.name)
}
