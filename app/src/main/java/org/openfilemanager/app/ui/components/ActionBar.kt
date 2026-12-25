package org.openfilemanager.app.ui.components

import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.openfilemanager.ui.components.OfmDivider
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmSurface
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.avoidBySnackbar
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

data class ActionBarItem(val icon: ImageVector, val label: String, val destructive: Boolean = false, val onClick: () -> Unit)

@Composable
fun ActionBar(items: List<ActionBarItem>) {
    OfmSurface(modifier = Modifier.avoidBySnackbar(), color = OfmTheme.colors.surfaceRaised) {
        Column {
            OfmDivider(color = OfmTheme.colors.borderDecorative)
            Row(
                Modifier.navigationBarsPadding().fillMaxWidth().padding(vertical = Spacing.xs),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                items.forEach { a ->
                    val tint = if (a.destructive) OfmTheme.colors.danger else OfmTheme.colors.textPrimary
                    Column(
                        Modifier.weight(1f).heightIn(min = Dim.SheetItem)
                            .clickable(onClick = a.onClick)
                            .semantics { role = Role.Button }
                            .padding(horizontal = Spacing.xs, vertical = Spacing.xs),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                    ) {
                        OfmIcon(a.icon, contentDescription = null, tint = tint, size = Dim.BarIcon)
                        OfmText(
                            a.label, color = tint,
                            style = OfmTheme.typography.label.copy(lineHeight = 14.sp),
                            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
