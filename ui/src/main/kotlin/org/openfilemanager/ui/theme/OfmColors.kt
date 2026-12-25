package org.openfilemanager.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** Calm Blue dark palette. borderInteractive keeps 3:1+ contrast; borderDecorative is decorative only. */
val CalmDarkPalette = OfmColorPalette(
    canvas = Color(0xFF0F1216),
    surface = Color(0xFF181C22),
    surfaceRaised = Color(0xFF21262E),
    surfaceHighest = Color(0xFF2A303A),
    surfaceSelected = Color(0xFF1C2B42),
    textPrimary = Color(0xFFEEF1F5),
    textSecondary = Color(0xFF9AA4B2),
    accent = Color(0xFF7DB4FF),
    onAccent = Color(0xFF06203F),
    accentContainer = Color(0xFF1E3A5F),
    onAccentContainer = Color(0xFFD3E4FD),
    borderInteractive = Color(0xFF6F7A8A),
    borderDecorative = Color(0xFF2A303A),
    danger = Color(0xFFF07878),
    onDanger = Color(0xFF2D0707),
    dangerContainer = Color(0xFF5C2023),
    onDangerContainer = Color(0xFFFFDAD8),
    success = Color(0xFF8DD9A5),
    warning = Color(0xFFE9BD70),
    info = Color(0xFF6FD3D9),
    scrim = Color(0x99000000),
    isDark = true
)

/** Calm Blue light companion theme. Keeps the same structure and contrast rules. */
val CalmLightPalette = OfmColorPalette(
    canvas = Color(0xFFF5F7FA),
    surface = Color(0xFFFFFFFF),
    surfaceRaised = Color(0xFFECF0F5),
    surfaceHighest = Color(0xFFE3E8EF),
    surfaceSelected = Color(0xFFDCE9FB),
    textPrimary = Color(0xFF171B22),
    textSecondary = Color(0xFF545D6B),
    accent = Color(0xFF1760C4),
    onAccent = Color(0xFFFFFFFF),
    accentContainer = Color(0xFFD3E4FD),
    onAccentContainer = Color(0xFF0A2F63),
    borderInteractive = Color(0xFF737C8A),
    borderDecorative = Color(0xFFD5DBE4),
    danger = Color(0xFFBA1A1A),
    onDanger = Color(0xFFFFFFFF),
    dangerContainer = Color(0xFFFFDAD6),
    onDangerContainer = Color(0xFF410002),
    success = Color(0xFF1F6D3A),
    warning = Color(0xFF7A5310),
    info = Color(0xFF00696F),
    scrim = Color(0x99000000),
    isDark = false
)

@Immutable
data class OfmColorPalette(
    val canvas: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val surfaceHighest: Color,
    val surfaceSelected: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val onAccent: Color,
    val accentContainer: Color,
    val onAccentContainer: Color,
    val borderInteractive: Color,
    val borderDecorative: Color,
    val danger: Color,
    val onDanger: Color,
    val dangerContainer: Color,
    val onDangerContainer: Color,
    val success: Color,
    val warning: Color,
    val info: Color,
    val scrim: Color,
    val isDark: Boolean
)

val LocalOfmColors = staticCompositionLocalOf { CalmDarkPalette }
