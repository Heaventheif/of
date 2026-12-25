package org.openfilemanager.app.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import org.openfilemanager.app.R
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.layout.OfmTopBar as UiOfmTopBar
import org.openfilemanager.ui.theme.OfmTheme

data class TopBarAction(val icon: ImageVector, val label: Int, val onClick: () -> Unit)

@Composable
fun OfmTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: List<TopBarAction> = emptyList(),
    selectingCount: Int? = null,
    onClearSelection: (() -> Unit)? = null,
    extraActions: (@Composable () -> Unit)? = null
) {
    val container = if (selectingCount != null) OfmTheme.colors.surfaceSelected else OfmTheme.colors.canvas
    UiOfmTopBar(
        title = if (selectingCount != null) stringResource(R.string.ui_selected_count, selectingCount) else title,
        containerColor = container,
        navigationIcon = when {
            selectingCount != null && onClearSelection != null -> {
                {
                    OfmIconButton(
                        onClick = onClearSelection,
                        modifier = Modifier.semantics { role = Role.Button }
                    ) { OfmIcon(Icons.Outlined.Close, stringResource(R.string.ui_cancel)) }
                }
            }
            onBack != null -> {
                {
                    OfmIconButton(
                        onClick = onBack,
                        modifier = Modifier.semantics { role = Role.Button }
                    ) { OfmIcon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.ui_back)) }
                }
            }
            else -> null
        },
        actions = {
            actions.forEach { a ->
                OfmIconButton(
                    onClick = a.onClick,
                    modifier = Modifier.semantics { role = Role.Button }
                ) { OfmIcon(a.icon, stringResource(a.label)) }
            }
            extraActions?.invoke()
        }
    )
}

/** Shared row-scope helper so screens can add custom actions next to icon buttons. */
@Composable
fun RowScope.TopBarActionButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    OfmIconButton(onClick = onClick) { OfmIcon(icon, label) }
}
