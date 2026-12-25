package org.openfilemanager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme

@Composable
fun BorderedIcon(
    icon: ImageVector, modifier: Modifier = Modifier,
    tint: Color = OfmTheme.colors.textPrimary,
    boxSize: Dp = Dim.IconBox, iconSize: Dp = Dim.TileIcon
) {
    Box(
        modifier.size(boxSize).background(OfmTheme.colors.surfaceHighest, OfmTheme.shapes.sm),
        contentAlignment = Alignment.Center
    ) {
        OfmIcon(icon, contentDescription = null, tint = tint, size = iconSize)
    }
}
