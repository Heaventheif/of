package org.openfilemanager.ui.components

import androidx.compose.ui.text.style.TextOverflow
import org.openfilemanager.ui.theme.Spacing
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme

private const val DISABLED_ALPHA = 0.38f

/** Checkbox with a 3:1 interactive outline. Pass a null callback to draw it inside a toggleable parent row. */
@Composable
fun OfmCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val c = OfmTheme.colors
    val shape = OfmTheme.shapes.xs
    val boxModifier = Modifier.size(22.dp).clip(shape)
        .alpha(if (enabled) 1f else DISABLED_ALPHA)
        .background(if (checked) c.accent else Color.Transparent)
        .border(2.dp, if (checked) c.accent else if (enabled) c.borderInteractive else c.borderDecorative, shape)
    val content = @Composable {
        Box(Modifier.size(Dim.TouchTarget), contentAlignment = Alignment.Center) {
            Box(boxModifier, contentAlignment = Alignment.Center) {
                if (checked) OfmIcon(Icons.Filled.Check, null, tint = c.onAccent, size = 16.dp)
            }
        }
    }
    if (onCheckedChange != null) {
        Box(
            modifier.toggleable(
                value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange
            )
        ) { content() }
    } else {
        Box(modifier) { content() }
    }
}

@Composable
fun OfmRadio(
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val c = OfmTheme.colors
    val ring = if (selected) c.accent else if (enabled) c.borderInteractive else c.borderDecorative
    val content = @Composable {
        Box(Modifier.size(Dim.TouchTarget), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(22.dp)
                    .alpha(if (enabled) 1f else DISABLED_ALPHA)
                    .clip(CircleShape).border(2.dp, ring, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (selected) Box(Modifier.size(10.dp).background(c.accent, CircleShape))
            }
        }
    }
    if (onClick != null) {
        Box(
            modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        ) { content() }
    } else {
        Box(modifier) { content() }
    }
}

@Composable
fun OfmSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val c = OfmTheme.colors
    val track by animateColorAsState(if (checked) c.accent else c.surfaceHighest, label = "switchTrack")
    val edge by animateColorAsState(if (checked) c.accent else c.borderInteractive, label = "switchEdge")
    val thumb by animateColorAsState(if (checked) c.onAccent else c.textSecondary, label = "switchThumb")
    // 52x32 track centered in a 52x48 touch box; the thumb keeps a 3 dp inset
    // on both ends in both states.
    val thumbOffset by animateDpAsState(if (checked) 27.dp else 3.dp, label = "switchThumbOffset")
    val trackShape = OfmTheme.shapes.lg
    val content = @Composable {
        Box(Modifier.size(width = 52.dp, height = Dim.TouchTarget), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(width = 52.dp, height = 32.dp)
                    .alpha(if (enabled) 1f else DISABLED_ALPHA)
                    .clip(trackShape)
                    .background(track).border(1.dp, edge, trackShape)
            ) {
                Box(
                    Modifier.offset(x = thumbOffset, y = 5.dp).size(22.dp)
                        .background(thumb, CircleShape)
                )
            }
        }
    }
    if (onCheckedChange != null) {
        Box(
            modifier.toggleable(
                value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange
            )
        ) { content() }
    } else {
        Box(modifier) { content() }
    }
}

/**
 * Filter chip: selection is never color-only; the active chip gets a thicker accent
 * border and, unless it already has a leading icon, a check mark.
 */
@Suppress("LongParameterList")
@Composable
fun OfmChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Role = Role.Tab,
    leadingIcon: (@Composable () -> Unit)? = null,
    showCheckWhenSelected: Boolean = leadingIcon == null
) {
    val c = OfmTheme.colors
    val shape = OfmTheme.shapes.md
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = Dim.TouchTarget)
            // A selected chip dims too when it is disabled.
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .clip(shape)
            .background(if (selected) c.accentContainer else Color.Transparent)
            .border(
                if (selected) Dim.StrokeSelected else Dim.StrokeHairline,
                if (selected) c.accent else c.borderInteractive,
                shape
            )
            .selectable(selected = selected, enabled = enabled, role = role, onClick = onClick)
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        if (leadingIcon != null) leadingIcon()
        if (selected && showCheckWhenSelected) {
            OfmIcon(Icons.Filled.Check, null, tint = c.onAccentContainer, size = 16.dp)
        }
        val labelColor = when {
            selected -> c.onAccentContainer
            enabled -> c.textPrimary
            else -> c.textSecondary
        }
        CompositionLocalProvider(
            LocalOfmContentColor provides labelColor,
            LocalOfmTextStyle provides OfmTheme.typography.body
        ) { label() }
    }
}

@Suppress("LongParameterList")
@Composable
fun OfmChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Role = Role.Tab
) {
    OfmChip(
        selected = selected,
        onClick = onClick,
        label = {
            OfmText(text, style = OfmTheme.typography.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        modifier = modifier,
        enabled = enabled,
        role = role
    )
}
