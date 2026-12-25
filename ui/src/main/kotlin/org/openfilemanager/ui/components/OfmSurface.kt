package org.openfilemanager.ui.components

import androidx.compose.ui.graphics.isSpecified
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.openfilemanager.ui.theme.OfmTheme

/** Flat surface with no elevation shadow; separates layers with 1dp hairlines instead. */
@Composable
fun OfmSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RectangleShape,
    color: Color = OfmTheme.colors.canvas,
    contentColor: Color = Color.Unspecified,
    borderColor: Color = Color.Transparent,
    borderWidth: Dp = 1.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val resolvedContent = if (contentColor.isSpecified) contentColor else contentColorFor(color)
    val shaped = modifier.clip(shape)
        .let { if (borderColor != Color.Transparent) it.border(borderWidth, borderColor, shape) else it }
        .background(color)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
    Box(shaped) {
        CompositionLocalProvider(
            LocalOfmContentColor provides resolvedContent,
            LocalOfmTextStyle provides OfmTheme.typography.body
        ) {
            content()
        }
    }
}

@Suppress("LongParameterList")
@Composable
fun OfmCard(
    modifier: Modifier = Modifier,
    color: Color = OfmTheme.colors.surface,
    borderColor: Color = if (OfmTheme.colors.isDark) Color.Transparent else OfmTheme.colors.borderDecorative,
    shape: Shape = OfmTheme.shapes.lg,
    contentColor: Color = Color.Unspecified,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    OfmSurface(
        modifier = modifier,
        shape = shape,
        color = color,
        contentColor = contentColor,
        borderColor = borderColor,
        onClick = onClick,
        content = content
    )
}

@Composable
fun OfmDivider(
    modifier: Modifier = Modifier,
    color: Color = OfmTheme.colors.borderDecorative,
    thickness: Dp = 1.dp
) {
    Box(modifier.fillMaxWidth().height(thickness).background(color))
}

@Composable
fun OfmVerticalDivider(
    modifier: Modifier = Modifier,
    color: Color = OfmTheme.colors.borderDecorative,
    thickness: Dp = 1.dp
) {
    Box(modifier.width(thickness).background(color))
}

@Composable
fun contentColorFor(background: Color): Color {
    val c = OfmTheme.colors
    return when (background) {
        c.accent -> c.onAccent
        c.danger -> c.onDanger
        c.accentContainer -> c.onAccentContainer
        c.dangerContainer -> c.onDangerContainer
        c.textPrimary -> c.canvas
        else -> c.textPrimary
    }
}
