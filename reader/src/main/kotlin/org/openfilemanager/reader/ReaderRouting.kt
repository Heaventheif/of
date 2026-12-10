package org.openfilemanager.reader

import java.io.File

object ReaderRouting {
    fun isBuiltInReader(name: String): Boolean =
        formatOf(name) != null || isLegacyDoc(name) || isPresentation(name)

    fun formatOf(name: String): ReaderFormat? = when (name.substringAfterLast('.', "").lowercase()) {
        "pdf" -> ReaderFormat.PDF
        "docx" -> ReaderFormat.DOCX
        else -> null
    }

    fun isPresentation(name: String): Boolean = name.substringAfterLast('.', "").equals("pptx", ignoreCase = true)

    fun isLegacyDoc(name: String): Boolean = name.substringAfterLast('.', "").equals("doc", ignoreCase = true)

    fun formatOf(file: File): ReaderFormat? = formatOf(file.name)
}
