package org.openfilemanager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

private const val DISABLED_CONTENT_ALPHA = 0.45f

enum class OfmButtonVariant { Primary, Secondary, Outlined, Ghost, Destructive }

private val BorderedVariants = setOf(OfmButtonVariant.Outlined, OfmButtonVariant.Secondary)

@Suppress("LongParameterList", "CyclomaticComplexMethod")
@Composable
fun OfmButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    variant: OfmButtonVariant = OfmButtonVariant.Primary,
    loading: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.md),
    content: @Composable RowScope.() -> Unit
) {
    val c = OfmTheme.colors
    val active = enabled && !loading
    // A disabled filled button turns neutral: a faded accent under dark ink is unreadable.
    val filled = variant == OfmButtonVariant.Primary || variant == OfmButtonVariant.Destructive
    val background = when (variant) {
        OfmButtonVariant.Primary -> c.accent
        OfmButtonVariant.Destructive -> c.danger
        OfmButtonVariant.Secondary, OfmButtonVariant.Outlined, OfmButtonVariant.Ghost -> Color.Transparent
    }
    val foreground = when (variant) {
        OfmButtonVariant.Primary -> c.onAccent
        OfmButtonVariant.Destructive -> c.onDanger
        OfmButtonVariant.Secondary, OfmButtonVariant.Outlined, OfmButtonVariant.Ghost -> c.accent
    }.let {
        when {
            active -> it
            filled -> c.textSecondary
            else -> it.copy(alpha = DISABLED_CONTENT_ALPHA)
        }
    }
    val fill = when {
        active -> background
        filled -> c.surfaceHighest
        else -> background
    }
    val outline = if (active) c.borderInteractive else c.borderDecorative
    val shape = OfmTheme.shapes.md
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = Dim.TouchTarget)
            .clip(shape)
            .background(fill)
            .let {
                if (variant in BorderedVariants) it.border(1.dp, outline, shape) else it
            }
            .clickable(enabled = active, role = Role.Button, onClick = onClick)
            .padding(contentPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompositionLocalProvider(
            LocalOfmContentColor provides foreground,
            LocalOfmTextStyle provides OfmTheme.typography.button
        ) {
            if (loading) {
                OfmCircularProgress(size = 18.dp, color = foreground)
            } else {
                content()
            }
        }
    }
}

@Composable
fun OfmButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    variant: OfmButtonVariant = OfmButtonVariant.Primary,
    loading: Boolean = false
) {
    OfmButton(onClick = onClick, modifier = modifier, enabled = enabled, variant = variant, loading = loading) {
        OfmText(text, style = OfmTheme.typography.button, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Borderless text action with custom content (dialog buttons, inline links, ghost rows). */
@Suppress("LongParameterList")
@Composable
fun OfmTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = Color.Unspecified,
    contentPadding: PaddingValues = PaddingValues(horizontal = Spacing.md, vertical = Spacing.sm),
    content: @Composable () -> Unit
) {
    val resolved = if (color.isSpecified) color else OfmTheme.colors.accent
    // A row, so an icon placed next to the label sits beside it instead of on top.
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = Dim.TouchTarget)
            .clip(OfmTheme.shapes.md)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(contentPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompositionLocalProvider(
            LocalOfmContentColor provides (if (enabled) resolved else resolved.copy(alpha = DISABLED_CONTENT_ALPHA)),
            LocalOfmTextStyle provides OfmTheme.typography.button
        ) { content() }
    }
}

/** Borderless text action (dialog buttons, inline links, ghost rows). */
@Suppress("LongParameterList")
@Composable
fun OfmTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = Color.Unspecified,
    contentPadding: PaddingValues = PaddingValues(horizontal = Spacing.md, vertical = Spacing.sm)
) {
    val resolved = if (color.isSpecified) color else OfmTheme.colors.accent
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = Dim.TouchTarget)
            .clip(OfmTheme.shapes.md)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(contentPadding),
        contentAlignment = Alignment.Center
    ) {
        OfmText(
            text,
            style = OfmTheme.typography.button,
            color = if (enabled) resolved else resolved.copy(alpha = DISABLED_CONTENT_ALPHA),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
