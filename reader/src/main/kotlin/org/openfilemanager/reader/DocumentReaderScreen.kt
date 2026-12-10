package org.openfilemanager.reader

import androidx.compose.runtime.Composable

@Composable
fun DocumentReaderScreen(
    path: String,
    readerStore: ReaderStore,
    openWithSystem: (android.content.Context, String) -> Boolean,
    onBack: () -> Unit
) {
    when (ReaderRouting.formatOf(path)) {
        ReaderFormat.PDF -> PdfReaderScreen(path, readerStore, openWithSystem, onBack)
        ReaderFormat.DOCX -> DocxReaderScreen(path, readerStore, openWithSystem, onBack)
        null -> when {
            ReaderRouting.isPresentation(path) -> PptxReaderScreen(path, readerStore, openWithSystem, onBack)
            ReaderRouting.isLegacyDoc(path) -> LegacyDocScreen(path, openWithSystem, onBack)
            else -> onBack()
        }
    }
}
