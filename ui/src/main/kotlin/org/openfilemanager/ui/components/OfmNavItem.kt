package org.openfilemanager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import org.openfilemanager.ui.uiStartAlign

/** Flat editorial navigation row: an accent bar on the reading-start edge marks the selection. */
@Composable
fun OfmNavItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = OfmTheme.colors
    val content = if (selected) c.accent else c.textPrimary
    Row(
        modifier.fillMaxWidth().heightIn(min = Dim.SheetItem).height(IntrinsicSize.Min)
            .background(if (selected) c.surfaceSelected else Color.Transparent)
            .selectable(selected = selected, role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(if (selected) c.accent else Color.Transparent))
        OfmIcon(icon, null, tint = content, modifier = Modifier.padding(start = Spacing.md))
        OfmText(
            label, style = OfmTheme.typography.itemTitle, color = content,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = uiStartAlign(),
            modifier = Modifier.weight(1f).padding(horizontal = Spacing.lg)
        )
    }
}
