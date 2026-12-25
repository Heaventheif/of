package org.openfilemanager.ui.components

import org.openfilemanager.ui.uiStartAlign
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

@Composable
fun OfmTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    supporting: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    textStyle: TextStyle = OfmTheme.typography.body,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() }
) {
    val c = OfmTheme.colors
    val focused by interactionSource.collectIsFocusedAsState()
    val borderColor = fieldBorderColor(hasError = error != null, enabled = enabled, focused = focused)
    val shape = OfmTheme.shapes.md
    Column(modifier.fillMaxWidth()) {
        if (label != null) {
            OfmText(
                label, style = OfmTheme.typography.label, color = c.textSecondary,
                modifier = Modifier.padding(bottom = Spacing.xs)
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            readOnly = readOnly,
            textStyle = textStyle.copy(color = if (enabled) c.textPrimary else c.textSecondary),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            singleLine = singleLine,
            maxLines = maxLines,
            visualTransformation = visualTransformation,
            interactionSource = interactionSource,
            cursorBrush = SolidColor(c.accent),
            decorationBox = { inner ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = Dim.TouchTarget)
                        .clip(shape).background(c.surfaceRaised)
                        .border(if (focused) Dim.StrokeSelected else Dim.StrokeHairline, borderColor, shape)
                        .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                    verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top
                ) {
                    if (leadingIcon != null) {
                        leadingIcon()
                        Spacer(Modifier.width(Spacing.sm))
                    }
                    val textBoxAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart
                    Box(Modifier.weight(1f), contentAlignment = textBoxAlignment) {
                        if (value.isEmpty() && placeholder != null) {
                            OfmText(
                                placeholder, style = textStyle,
                                color = c.textSecondary
                            )
                        }
                        inner()
                    }
                    if (trailingIcon != null) {
                        Spacer(Modifier.width(Spacing.sm))
                        trailingIcon()
                    }
                }
            }
        )
        FieldMessage(error, supporting)
    }
}

@Composable
private fun fieldBorderColor(hasError: Boolean, enabled: Boolean, focused: Boolean): Color {
    val c = OfmTheme.colors
    return when {
        hasError -> c.danger
        !enabled -> c.borderDecorative
        focused -> c.accent
        else -> c.borderInteractive
    }
}

@Composable
private fun FieldMessage(error: String?, supporting: String?) {
    val message = error ?: supporting ?: return
    val c = OfmTheme.colors
    Row(
        Modifier.padding(top = Spacing.xs, start = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // The icon keeps the error state readable without color.
        if (error != null) {
            OfmIcon(Icons.Outlined.ErrorOutline, null, tint = c.danger, size = 16.dp)
            Spacer(Modifier.width(Spacing.xs))
        }
        OfmText(
            message, style = OfmTheme.typography.supporting,
            color = if (error != null) c.danger else c.textSecondary,
            textAlign = uiStartAlign(),
            modifier = Modifier.weight(1f)
        )
    }
}

/** Non-interactive preview wrapper that lets inner OfmText use a given style. */
@Composable
fun ProvideOfmTextStyle(style: TextStyle, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalOfmTextStyle provides style) { content() }
}
