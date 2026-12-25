package org.openfilemanager.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.ui.unit.dp

object Spacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

object Dim {
    val Gutter = Spacing.lg
    val TopBarHeight = 56.dp
    val RowMinHeight = 64.dp
    val Tile = 40.dp
    val TouchTarget = 48.dp
    val GridCell = 108.dp
    val HomeCard = 72.dp
    val GridThumb = 64.dp
    val SheetItem = 56.dp
    val BarIcon = 24.dp
    val TileIcon = 20.dp
    val IconBox = 40.dp
    val StrokeHairline = 1.dp
    val StrokeSelected = 2.dp
    val AccentBarWidth = 3.dp
}

/** Fast, purposeful motion. Durations in milliseconds. */
object OfmMotion {
    const val PressMillis = 90
    const val FadeMillis = 140
    const val DialogMillis = 180
    const val SheetMillis = 210

    val StandardEasing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
}
