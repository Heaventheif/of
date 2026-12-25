@file:Suppress("MagicNumber", "TooManyFunctions")

package org.openfilemanager.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Colors that belong to content, not to the app chrome: they stay the same in
 * light and dark themes because they sit on photos, pages or a canvas.
 */
object OfmContentColors {
    /** Backdrop behind photos and the editor canvas. */
    val MediaBackground = Color.Black

    /** Text and icons drawn over media. */
    val OnMedia = Color.White

    /** Document page colors in the PDF reader. */
    val PageLight = Color.White
    val PageDark = Color.Black
    val PagePlaceholder = Color.Gray

    /** Search and selection highlight on a document page. */
    val Highlight = Color(0x66FFD600)

    /** Image editor tool overlays. */
    val Guide = Color(0xFF00E5FF)
    val CutKeep = Color(0xFF00E5FF)
    val CutErase = Color(0xFFFF5252)
    val CutRestore = Color(0xFF00E676)
    val CutMosaic = Color(0xFFFFB300)
    val BackdropRed = Color(0xFFB3261E)

    /** Text editor presets picked by the user; null means "follow the theme". */
    val EditorBackgrounds: List<Color?> = listOf(
        null, Color(0xFF1E1E1E), Color(0xFF0D1B2A), Color(0xFF14261A),
        Color(0xFF2B2118), Color(0xFFFFFFFF), Color(0xFFF5ECD9), Color(0xFFE8EAED)
    )
    val EditorForegrounds: List<Color?> = listOf(
        null, Color(0xFFFFFFFF), Color(0xFFD4D4D4), Color(0xFF00E476),
        Color(0xFFFFC857), Color(0xFF7FDBFF), Color(0xFF111111), Color(0xFF3B2F1E)
    )
}

/** Muted per-kind tones for file icons, paired for dark and light surfaces. */
object OfmKindColors {
    private fun tone(dark: Long, light: Long, isDark: Boolean) = Color(if (isDark) dark else light)

    fun folder(isDark: Boolean) = if (isDark) CalmDarkPalette.accent else CalmLightPalette.accent
    fun apk(isDark: Boolean) = tone(0xFF9CCB7E, 0xFF3F6B21, isDark)
    fun image(isDark: Boolean) = tone(0xFF86B7D8, 0xFF1F5F8B, isDark)
    fun video(isDark: Boolean) = tone(0xFFD89B86, 0xFF8E4A33, isDark)
    fun audio(isDark: Boolean) = tone(0xFFC49BD8, 0xFF7A3F94, isDark)
    fun archive(isDark: Boolean) = tone(0xFFD8C486, 0xFF7A6215, isDark)
    fun pdf(isDark: Boolean) = tone(0xFFD88686, 0xFFA33A3A, isDark)
    fun document(isDark: Boolean) = tone(0xFF86A8D8, 0xFF2D5493, isDark)
    fun spreadsheet(isDark: Boolean) = tone(0xFF86D8A0, 0xFF1B6B3A, isDark)
    fun presentation(isDark: Boolean) = tone(0xFFD8A886, 0xFF8E5426, isDark)
    fun code(isDark: Boolean) = tone(0xFFA0D886, 0xFF467021, isDark)
    fun text(isDark: Boolean) = tone(0xFFB8BFB9, 0xFF5A615B, isDark)
    fun other(isDark: Boolean) = tone(0xFFA7AEA8, 0xFF5F665F, isDark)
}
