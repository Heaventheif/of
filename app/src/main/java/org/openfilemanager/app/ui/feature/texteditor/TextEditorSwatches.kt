@file:Suppress("MagicNumber")
@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package org.openfilemanager.app.ui.feature.texteditor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.openfilemanager.app.R
import org.openfilemanager.ui.components.OfmChip
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.theme.OfmContentColors
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

/** One container for an imported font and its delete button, so ownership is unmistakable. */
@Composable
internal fun ImportedFontPill(label: String, selected: Boolean, onSelect: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier.background(OfmTheme.colors.surfaceHighest, OfmTheme.shapes.lg).padding(start = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OfmChip(
            selected = selected, role = Role.RadioButton, onClick = onSelect,
            label = {
                OfmText(
                    label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 140.dp)
                )
            }
        )
        OfmIconButton(onClick = onDelete) {
            OfmIcon(Icons.Outlined.Close, stringResource(R.string.ui_delete), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun Swatches(colors: List<Color?>, selected: Int, themeColor: Color, onPick: (Int) -> Unit) {
    FlowRow {
        colors.forEachIndexed { i, c ->
            val fill = c ?: themeColor
            val chosen = i == selected
            Box(
                Modifier.size(48.dp)
                    .semantics {
                        contentDescription = (i + 1).toString()
                        this.selected = chosen
                    }
                    .clickable(role = Role.RadioButton) { onPick(i) },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(fill).border(
                        if (chosen) 2.dp else 1.dp,
                        if (chosen) OfmTheme.colors.accent else OfmTheme.colors.borderInteractive,
                        CircleShape
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    if (chosen) {
                        val luminance = fill.red * 0.299f + fill.green * 0.587f + fill.blue * 0.114f
                        OfmIcon(
                            Icons.Filled.Check, null,
                            tint = if (luminance > 0.55f) {
                                OfmContentColors.MediaBackground
                            } else {
                                OfmContentColors.OnMedia
                            },
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
