package org.openfilemanager.imageedit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import org.openfilemanager.imageedit.R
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
        modifier.background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilledTonalIconButton(onClick = { onZoom(zoom / 1.5f) }, enabled = zoom > 1.01f, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Outlined.Remove, stringResource(R.string.ie_zoom_out), Modifier.size(18.dp))
        }
        Surface(
            onClick = onReset,
            shape = RoundedCornerShape(12.dp),
            color = Color.Transparent,
            modifier = Modifier.padding(horizontal = 4.dp)
        ) {
            Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${(zoom * 100f).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White
                )
                if (zoom > 1.01f || panned) {
                    Icon(
                        Icons.Outlined.FitScreen, stringResource(R.string.ie_zoom_fit),
                        tint = Color.White, modifier = Modifier.padding(start = 4.dp).size(16.dp)
                    )
                }
            }
        }
        FilledTonalIconButton(onClick = { onZoom(zoom * 1.5f) }, enabled = zoom < 5.99f, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Outlined.Add, stringResource(R.string.ie_zoom_in), Modifier.size(18.dp))
        }
    }
}

