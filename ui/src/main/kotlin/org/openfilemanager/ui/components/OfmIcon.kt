package org.openfilemanager.ui.components

import org.openfilemanager.ui.theme.Dim
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.openfilemanager.ui.theme.OfmTheme

@Composable
fun OfmIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
    size: Dp = Dim.BarIcon
) {
    val resolved = when {
        tint.isSpecified -> tint
        LocalOfmContentColor.current.isSpecified -> LocalOfmContentColor.current
        else -> OfmTheme.colors.textPrimary
    }
    Image(
        imageVector = imageVector,
        contentDescription = contentDescription,
        modifier = modifier.size(size),
        colorFilter = ColorFilter.tint(resolved)
    )
}
