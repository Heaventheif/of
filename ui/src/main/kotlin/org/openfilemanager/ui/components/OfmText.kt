package org.openfilemanager.ui.components

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import org.openfilemanager.ui.theme.OfmTheme

/** Default style for OfmText inside custom field / panel containers. */
val LocalOfmTextStyle = staticCompositionLocalOf { TextStyle.Default }

/** Default tint for OfmIcon / OfmText inside custom containers. */
val LocalOfmContentColor = staticCompositionLocalOf { Color.Unspecified }

@Composable
fun OfmText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = LocalOfmTextStyle.current,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    fontStyle: FontStyle? = null,
    fontSize: TextUnit = TextUnit.Unspecified,
    lineHeight: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = resolveStyle(style, color) {
            var r = it
            if (fontWeight != null) r = r.copy(fontWeight = fontWeight)
            if (fontFamily != null) r = r.copy(fontFamily = fontFamily)
            if (fontStyle != null) r = r.copy(fontStyle = fontStyle)
            if (fontSize != TextUnit.Unspecified) r = r.copy(fontSize = fontSize)
            if (lineHeight != TextUnit.Unspecified) r = r.copy(lineHeight = lineHeight)
            if (textDecoration != null) r = r.copy(textDecoration = textDecoration)
            if (textAlign != null) r = r.copy(textAlign = textAlign)
            r
        },
        onTextLayout = onTextLayout,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines
    )
}

/** Styled-span variant; keeps the same default style and color rules. */
@Composable
fun OfmText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = LocalOfmTextStyle.current,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = resolveStyle(style, color) { it },
        onTextLayout = onTextLayout ?: {}
    )
}

@Composable
private fun resolveStyle(style: TextStyle, color: Color, override: (TextStyle) -> TextStyle): TextStyle {
    val theme = OfmTheme
    val base = if (style == TextStyle.Default) theme.typography.body else style
    val resolvedColor = when {
        color.isSpecified -> color
        LocalOfmContentColor.current.isSpecified -> LocalOfmContentColor.current
        else -> theme.colors.textPrimary
    }
    return override(base).copy(color = resolvedColor)
}
