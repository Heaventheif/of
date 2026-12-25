package org.openfilemanager.app.ui.shell

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.withContext
import org.openfilemanager.app.R
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.components.OfmDivider
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmNavItem
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import java.io.File

@Composable
fun AppDrawer(
    route: Route,
    pinned: List<String>,
    onHome: () -> Unit,
    onFiles: () -> Unit,
    onLibrary: () -> Unit,
    onRecent: () -> Unit,
    onOpenPinned: (File) -> Unit,
    onUnpin: (String) -> Unit,
    onSettings: () -> Unit,
    onAbout: () -> Unit
) {
    val c = OfmTheme.colors
    // The panel background stays edge to edge; only the content clears the
    // system bars.
    Column(
        Modifier
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(vertical = Spacing.md)
    ) {
        OfmText(
            stringResource(R.string.app_name), style = OfmTheme.typography.screenTitle,
            modifier = Modifier.padding(horizontal = Dim.Gutter + Spacing.md, vertical = Spacing.md)
        )
        DrawerItem(Icons.Outlined.Home, stringResource(R.string.ui_home), route is Route.Home, onHome)
        DrawerItem(Icons.Outlined.Folder, stringResource(R.string.ui_files), route is Route.Files, onFiles)
        DrawerItem(Icons.Outlined.PhotoLibrary, stringResource(R.string.ui_library), route is Route.Media, onLibrary)
        DrawerItem(Icons.Outlined.History, stringResource(R.string.drawer_recent), route is Route.Recent, onRecent)
        OfmDivider(Modifier.padding(vertical = Spacing.sm))
        OfmText(
            stringResource(R.string.drawer_pinned), style = OfmTheme.typography.label,
            color = c.accent,
            modifier = Modifier.padding(horizontal = Dim.Gutter + Spacing.md, vertical = Spacing.sm)
        )
        var checked by remember { mutableStateOf(false) }
        val existing by produceState(emptyList<File>(), pinned) {
            value = withContext(AppDispatchers.io) { pinned.map { File(it) }.filter { it.isDirectory } }
            checked = true
        }
        // Keyed on the request, so "no pinned folders" does not flash while they are checked.
        if (pinned.isEmpty() || existing.isEmpty() && checked) {
            OfmText(
                stringResource(R.string.drawer_no_pinned), style = OfmTheme.typography.supporting,
                color = c.textSecondary,
                modifier = Modifier.padding(horizontal = Dim.Gutter + Spacing.md, vertical = Spacing.sm)
            )
        }
        existing.forEach { dir ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                OfmNavItem(
                    Icons.Outlined.Folder, BidiText.wrap(dir.name.ifEmpty { dir.path }),
                    selected = false, onClick = { onOpenPinned(dir) }, modifier = Modifier.weight(1f)
                )
                OfmIconButton(onClick = { onUnpin(dir.path) }) {
                    OfmIcon(Icons.Outlined.PushPin, stringResource(R.string.drawer_unpin), tint = c.accent, size = 20.dp)
                }
            }
        }
        OfmDivider(Modifier.padding(vertical = Spacing.sm))
        DrawerItem(Icons.Outlined.Settings, stringResource(R.string.ui_settings), route is Route.Settings, onSettings)
        DrawerItem(Icons.Outlined.Info, stringResource(R.string.ui_settings_about), false, onAbout)
    }
}

@Composable
private fun DrawerItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    OfmNavItem(icon, label, selected, onClick)
}
