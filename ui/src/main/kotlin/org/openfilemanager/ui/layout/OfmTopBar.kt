package org.openfilemanager.ui.layout

import androidx.compose.runtime.CompositionLocalProvider
import org.openfilemanager.ui.components.LocalOfmContentColor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import org.openfilemanager.ui.uiStartAlign

/** Flat top bar: hairline bottom rule only, no elevation. */
@Composable
fun OfmTopBar(
    title: String,
    modifier: Modifier = Modifier,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    containerColor: Color = OfmTheme.colors.canvas,
    titleStyle: TextStyle = OfmTheme.typography.screenTitle,
    showDivider: Boolean = true,
    titleModifier: Modifier = Modifier
) {
    Column(modifier.fillMaxWidth().background(containerColor)) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = Dim.TopBarHeight)
                .padding(start = if (navigationIcon != null) Spacing.xs else Dim.Gutter, end = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CompositionLocalProvider(LocalOfmContentColor provides OfmTheme.colors.textPrimary) {
                navigationIcon?.invoke()
                OfmText(
                    title, style = titleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = uiStartAlign(),
                    modifier = titleModifier.weight(1f).padding(end = Spacing.sm)
                )
                actions()
            }
        }
        if (showDivider) {
            LightHairline()
        }
    }
}

@Composable
fun LightHairline(color: Color = OfmTheme.colors.borderDecorative) {
    androidx.compose.foundation.layout.Box(
        Modifier.fillMaxWidth().height(Dim.StrokeHairline).background(color)
    )
}
