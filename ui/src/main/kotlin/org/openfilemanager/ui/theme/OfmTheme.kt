package org.openfilemanager.ui.theme

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

object ThemeManager {
    const val SYSTEM = "system"
    const val LIGHT = "light"
    const val DARK = "dark"

    private const val PREFS = "ofm_theme"
    private const val KEY_MODE = "mode"

    var mode: String by mutableStateOf(SYSTEM)
        private set

    fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        mode = p.getString(KEY_MODE, SYSTEM)?.takeIf { it == LIGHT || it == DARK } ?: SYSTEM
    }

    fun saveMode(context: Context, value: String) {
        mode = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString(KEY_MODE, value) }
    }
}

@Composable
fun isOfmDark(): Boolean = when (ThemeManager.mode) {
    ThemeManager.LIGHT -> false
    ThemeManager.DARK -> true
    else -> isSystemInDarkTheme()
}

private val DefaultTypography = OfmTypographyScale()
private val DefaultShapes = OfmShapeScale()

/** Provides the Calm Blue dark / light design system. No Material 3 dependency. */
@Composable
fun OfmTheme(content: @Composable () -> Unit) {
    val palette = if (isOfmDark()) CalmDarkPalette else CalmLightPalette
    CompositionLocalProvider(
        LocalOfmColors provides palette,
        LocalOfmTypography provides DefaultTypography,
        LocalOfmShapes provides DefaultShapes,
        content = content
    )
}

object OfmTheme {
    val colors: OfmColorPalette
        @Composable get() = LocalOfmColors.current
    val typography: OfmTypographyScale
        @Composable get() = LocalOfmTypography.current
    val shapes: OfmShapeScale
        @Composable get() = LocalOfmShapes.current
}
