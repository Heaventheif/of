package org.openfilemanager.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.openfilemanager.ui.R
import org.openfilemanager.ui.theme.Spacing
import androidx.compose.ui.res.stringResource

data class DialogAction(
    val label: String,
    val onClick: () -> Unit,
    val destructive: Boolean = false,
    val enabled: Boolean = true
)

@Composable
fun okAction(onDismiss: () -> Unit): DialogAction =
    DialogAction(stringResource(R.string.ui_ok), onDismiss)

@Composable
fun cancelAction(onDismiss: () -> Unit): DialogAction =
    DialogAction(stringResource(R.string.ui_cancel), onDismiss)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OfmDialog(
    title: String,
    onDismiss: () -> Unit,
    text: (@Composable () -> Unit)? = null,
    confirm: DialogAction? = null,
    dismiss: DialogAction? = null,
    neutral: DialogAction? = null,
    dismissOnClickOutside: Boolean = false
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = dismissOnClickOutside),
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = text,
        confirmButton = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
                neutral?.let { DialogButton(it) }
                dismiss?.let { DialogButton(it) }
                confirm?.let { DialogButton(it) }
            }
        }
    )
}

@Composable
fun OfmInfoDialog(title: String, message: String, onDismiss: () -> Unit) {
    OfmDialog(
        title = title,
        onDismiss = onDismiss,
        text = { Text(message) },
        confirm = okAction(onDismiss)
    )
}

@Composable
private fun DialogButton(action: DialogAction) {
    TextButton(onClick = action.onClick, enabled = action.enabled) {
        Text(
            action.label,
            color = if (action.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
fun SettingValueRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick)
            .padding(horizontal = Spacing.lg + Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(value, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, supporting: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = Spacing.lg + Spacing.xs, vertical = if (supporting != null) Spacing.sm else Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (supporting != null) {
                Text(supporting, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
fun SettingNavRow(label: String, supporting: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick)
            .padding(horizontal = Spacing.lg + Spacing.xs, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (supporting != null) {
                Text(supporting, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = Spacing.lg + Spacing.xs, end = Spacing.lg, top = 20.dp, bottom = Spacing.xs)
    )
}

@Composable
fun <T> SingleChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onDismiss: () -> Unit,
    onPick: (T) -> Unit
) {
    OfmDialog(
        title = title,
        onDismiss = onDismiss,
        dismissOnClickOutside = true,
        text = {
            Column {
                options.forEach { (value, label) ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable {
                                onPick(value)
                                onDismiss()
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = value == selected, onClick = null)
                        Text(label, modifier = Modifier.padding(start = Spacing.md))
                    }
                }
            }
        },
        dismiss = cancelAction(onDismiss)
    )
}

@Composable
fun SettingDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}
