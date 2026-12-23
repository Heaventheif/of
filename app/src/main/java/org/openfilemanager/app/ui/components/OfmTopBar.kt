package org.openfilemanager.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import org.openfilemanager.app.R

data class TopBarAction(val icon: ImageVector, val label: Int, val onClick: () -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfmTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: List<TopBarAction> = emptyList(),
    selectingCount: Int? = null,
    onClearSelection: (() -> Unit)? = null,
    extraActions: (@Composable () -> Unit)? = null,
    scrollBehavior: TopAppBarScrollBehavior? = null
) {
    TopAppBar(
        title = {
            if (selectingCount != null) {
                Text(stringResource(R.string.ui_selected_count, selectingCount))
            } else {
                Text(title, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        },
        navigationIcon = {
            if (selectingCount != null && onClearSelection != null) {
                IconButton(onClearSelection) { Icon(IconButtonDefaults.closeIcon, stringResource(R.string.ui_cancel)) }
            } else if (onBack != null) {
                IconButton(onBack) { Icon(IconButtonDefaults.backIcon, stringResource(R.string.ui_back)) }
            }
        },
        actions = {
            actions.forEach { a ->
                IconButton(
                    a.onClick,
                    modifier = Modifier.semantics { role = Role.Button }
                ) { Icon(a.icon, stringResource(a.label)) }
            }
            extraActions?.invoke()
        },
        colors = if (selectingCount != null) {
            TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            TopAppBarDefaults.topAppBarColors()
        },
        scrollBehavior = scrollBehavior
    )
}

private object IconButtonDefaults {
    val backIcon: ImageVector = Icons.AutoMirrored.Outlined.ArrowBack
    val closeIcon: ImageVector = Icons.Outlined.Close
}
