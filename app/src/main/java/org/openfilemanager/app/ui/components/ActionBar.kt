package org.openfilemanager.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.openfilemanager.ui.components.BorderedIcon
import org.openfilemanager.ui.components.avoidBySnackbar

data class ActionBarItem(val icon: ImageVector, val label: String, val destructive: Boolean = false, val onClick: () -> Unit)

@Composable
fun ActionBar(items: List<ActionBarItem>) {
    Surface(modifier = Modifier.avoidBySnackbar(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.navigationBarsPadding().fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            items.forEach { a ->
                val tint = if (a.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                Column(
                    Modifier.weight(1f).heightIn(min = 52.dp)
                        .clickable(onClick = a.onClick)
                        .semantics { role = Role.Button }
                        .padding(vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                ) {
                    BorderedIcon(a.icon, tint = tint)
                    Text(
                        a.label, style = MaterialTheme.typography.labelMedium, color = tint,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
