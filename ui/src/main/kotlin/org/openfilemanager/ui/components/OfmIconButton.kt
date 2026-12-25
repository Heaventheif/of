@file:Suppress("LongParameterList")

package org.openfilemanager.ui.components

import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme

enum class OfmIconButtonVariant { Standard, Filled, Tonal, Raised }

private const val DISABLED_ICON_ALPHA = 0.4f

private class IconButtonColors(val fill: Color, val tint: Color, val outline: Color)

@Composable
private fun iconButtonColors(variant: OfmIconButtonVariant, enabled: Boolean): IconButtonColors {
    val c = OfmTheme.colors
    val (fill, tint) = when (variant) {
        OfmIconButtonVariant.Standard -> Color.Transparent to c.textPrimary
        OfmIconButtonVariant.Filled -> c.accent to c.onAccent
        OfmIconButtonVariant.Tonal -> c.accentContainer to c.onAccentContainer
        OfmIconButtonVariant.Raised -> c.surfaceRaised to c.textPrimary
    }
    if (enabled) return IconButtonColors(fill, tint, c.borderInteractive)
    // Disabled filled variants lose the bright fill, not only the icon colour.
    val filled = variant == OfmIconButtonVariant.Filled || variant == OfmIconButtonVariant.Tonal
    return IconButtonColors(
        fill = if (filled) c.surfaceHighest else fill,
        tint = if (filled) c.textSecondary else tint.copy(alpha = DISABLED_ICON_ALPHA),
        outline = c.borderDecorative
    )
}

@Composable
fun OfmIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    variant: OfmIconButtonVariant = OfmIconButtonVariant.Standard,
    size: Dp = Dim.TouchTarget,
    interactionSource: MutableInteractionSource? = null,
    onLongClick: (() -> Unit)? = null,
    shape: Shape? = null,
    content: @Composable () -> Unit
) {
    val c = OfmTheme.colors
    val colors = iconButtonColors(variant, enabled)
    val resolvedShape = shape ?: when (variant) {
        OfmIconButtonVariant.Filled, OfmIconButtonVariant.Tonal -> OfmTheme.shapes.md
        OfmIconButtonVariant.Raised -> OfmTheme.shapes.md
        OfmIconButtonVariant.Standard -> OfmTheme.shapes.xl
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(resolvedShape)
            .background(colors.fill)
            .let {
                if (variant == OfmIconButtonVariant.Raised) it.border(1.dp, colors.outline, resolvedShape) else it
            }
            // A caller-provided source observes the real press state (press-to-peek
            // in the image editor); the default indication keeps the ripple. The
            // long-press path lets a hold avoid the tap action without timing it.
            .combinedClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onLongClick = onLongClick,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(LocalOfmContentColor provides colors.tint) {
            content()
        }
    }
}

@Composable
fun OfmIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    variant: OfmIconButtonVariant = OfmIconButtonVariant.Standard,
    tint: Color = Color.Unspecified
) {
    OfmIconButton(onClick = onClick, modifier = modifier, enabled = enabled, variant = variant) {
        OfmIcon(icon, contentDescription, tint = tint)
    }
}
