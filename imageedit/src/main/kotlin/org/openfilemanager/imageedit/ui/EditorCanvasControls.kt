package org.openfilemanager.imageedit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.openfilemanager.imageedit.R
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmIconButtonVariant
import org.openfilemanager.ui.components.OfmSurface
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.theme.OfmContentColors
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import kotlin.math.roundToInt


@Composable
internal fun ZoomControls(
    zoom: Float,
    panned: Boolean,
    onZoom: (Float) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier.background(OfmContentColors.MediaBackground.copy(alpha = 0.45f), OfmTheme.shapes.xl)
            .padding(horizontal = Spacing.xs, vertical = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OfmIconButton(
            variant = OfmIconButtonVariant.Tonal,
            onClick = { onZoom(zoom / 1.5f) },
            enabled = zoom > 1.01f,
            modifier = Modifier.size(48.dp)
        ) {
            OfmIcon(Icons.Outlined.Remove, stringResource(R.string.ie_zoom_out), Modifier.size(18.dp))
        }
        OfmSurface(
            onClick = onReset,
            shape = OfmTheme.shapes.lg,
            color = Color.Transparent,
            modifier = Modifier.padding(horizontal = Spacing.xs)
        ) {
            Row(
                Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OfmText(
                    "\u2066${(zoom * 100f).roundToInt()}%\u2069",
                    style = OfmTheme.typography.mono,
                    color = OfmContentColors.OnMedia
                )
                if (zoom > 1.01f || panned) {
                    OfmIcon(
                        Icons.Outlined.FitScreen, stringResource(R.string.ie_zoom_fit),
                        tint = OfmContentColors.OnMedia, modifier = Modifier.padding(start = Spacing.xs).size(16.dp)
                    )
                }
            }
        }
        OfmIconButton(
            variant = OfmIconButtonVariant.Tonal,
            onClick = { onZoom(zoom * 1.5f) },
            enabled = zoom < 5.99f,
            modifier = Modifier.size(48.dp)
        ) {
            OfmIcon(Icons.Outlined.Add, stringResource(R.string.ie_zoom_in), Modifier.size(18.dp))
        }
    }
}

