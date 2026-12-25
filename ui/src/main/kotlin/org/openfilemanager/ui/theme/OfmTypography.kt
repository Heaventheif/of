package org.openfilemanager.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Typography scale. letterSpacing stays 0.sp everywhere: tracking breaks the
 * joining of Arabic letters. Monospace is reserved for numbers, clocks, paths
 * and technical values; localized text always uses sans.
 */
@Immutable
data class OfmTypographyScale(
    val display: TextStyle = TextStyle(
        fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp
    ),
    val screenTitle: TextStyle = TextStyle(
        fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp
    ),
    val sectionTitle: TextStyle = TextStyle(
        fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp
    ),
    val itemTitle: TextStyle = TextStyle(
        fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp
    ),
    val body: TextStyle = TextStyle(
        fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp
    ),
    val supporting: TextStyle = TextStyle(
        fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp
    ),
    val label: TextStyle = TextStyle(
        fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp
    ),
    val mono: TextStyle = TextStyle(
        fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium,
        fontFamily = FontFamily.Monospace, letterSpacing = 0.sp, fontFeatureSettings = "tnum"
    ),
    val monoSmall: TextStyle = TextStyle(
        fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium,
        fontFamily = FontFamily.Monospace, letterSpacing = 0.sp, fontFeatureSettings = "tnum"
    ),
    val button: TextStyle = TextStyle(
        fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp
    )
)

val LocalOfmTypography = staticCompositionLocalOf { OfmTypographyScale() }
