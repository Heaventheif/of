package org.openfilemanager.ui.components

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.uiStartAlign
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.openfilemanager.ui.R
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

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
    val c = OfmTheme.colors
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnClickOutside = dismissOnClickOutside,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val noIndication = remember { MutableInteractionSource() }
        Box(
            Modifier.fillMaxSize().background(c.scrim)
                // An outside tap dismisses only when the caller asked for it. Otherwise
                // the dialog must keep waiting for an explicit action.
                .then(
                    if (dismissOnClickOutside) {
                        Modifier.clickable(interactionSource = noIndication, indication = null, onClick = onDismiss)
                    } else {
                        Modifier
                    }
                )
                .statusBarsPadding().navigationBarsPadding().imePadding()
                .padding(horizontal = Spacing.xl, vertical = Spacing.xl),
            contentAlignment = Alignment.Center
        ) {
            OfmSurface(
                // Taps are absorbed without a click semantic, so TalkBack does
                // not announce the whole card as a button.
                modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth()
                    .pointerInput(Unit) { detectTapGestures { } },
                shape = OfmTheme.shapes.xl,
                color = c.surfaceRaised,
                borderColor = if (c.isDark) Color.Transparent else c.borderDecorative
            ) {
                Column(Modifier.padding(Spacing.xl)) {
                    OfmText(
                        title, style = OfmTheme.typography.sectionTitle, color = c.textPrimary,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        textAlign = uiStartAlign(), modifier = Modifier.fillMaxWidth()
                    )
                    if (text != null) {
                        CompositionLocalProvider(LocalOfmTextStyle provides OfmTheme.typography.body) {
                            // fill = false keeps short bodies compact and long bodies
                            // inside the dialog, so title and buttons stay visible.
                            Column(Modifier.padding(top = Spacing.md).weight(1f, fill = false)) { text() }
                        }
                    }
                    if (confirm != null || dismiss != null || neutral != null) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth().padding(top = Spacing.lg),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.End),
                            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                        ) {
                            neutral?.let { DialogButton(it, Color.Unspecified) }
                            dismiss?.let { DialogButton(it, c.textSecondary) }
                            confirm?.let { ConfirmButton(it) }
                        }
                    }
                }
            }
        }
    }
}

/** The single filled action of a dialog. */
@Composable
private fun ConfirmButton(action: DialogAction) {
    OfmButton(
        action.label, action.onClick, enabled = action.enabled,
        variant = if (action.destructive) OfmButtonVariant.Destructive else OfmButtonVariant.Primary
    )
}

@Composable
fun OfmInfoDialog(title: String, message: String, onDismiss: () -> Unit) {
    OfmDialog(
        title = title,
        onDismiss = onDismiss,
        text = { DialogMessage(message) },
        confirm = okAction(onDismiss)
    )
}

/** Plain dialog body that stays reachable in landscape and at large font sizes. */
@Composable
fun DialogMessage(message: String) {
    OfmText(message, modifier = Modifier.verticalScroll(rememberScrollState()))
}

@Composable
private fun DialogButton(action: DialogAction, color: Color) {
    OfmTextButton(action.label, action.onClick, enabled = action.enabled, color = color)
}

@Composable
fun SettingValueRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = Dim.SheetItem).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.lg + Spacing.xs, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OfmText(
            label, style = OfmTheme.typography.body, maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = uiStartAlign(), modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(Spacing.md))
        OfmText(value, color = OfmTheme.colors.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, supporting: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = Dim.SheetItem)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(
                horizontal = Spacing.lg + Spacing.xs,
                vertical = if (supporting != null) Spacing.sm else Spacing.xs
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            OfmText(label, style = OfmTheme.typography.body)
            if (supporting != null) {
                OfmText(supporting, style = OfmTheme.typography.supporting, color = OfmTheme.colors.textSecondary)
            }
        }
        Spacer(Modifier.width(Spacing.md))
        OfmSwitch(checked = checked, onCheckedChange = null)
    }
}

@Composable
fun SettingNavRow(label: String, supporting: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = Dim.SheetItem).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.lg + Spacing.xs, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            OfmText(label, style = OfmTheme.typography.body)
            if (supporting != null) {
                OfmText(supporting, style = OfmTheme.typography.supporting, color = OfmTheme.colors.textSecondary)
            }
        }
        OfmIcon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = OfmTheme.colors.textSecondary)
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    OfmText(
        text, style = OfmTheme.typography.label, color = OfmTheme.colors.accent,
        textAlign = uiStartAlign(),
        modifier = modifier.fillMaxWidth().padding(
            start = Spacing.lg + Spacing.xs,
            end = Spacing.lg,
            top = Spacing.lg,
            bottom = Spacing.xs
        )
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
            // Long option lists (landscape, large font) must scroll inside the
            // dialog body; OfmDialog itself stays non-scrolling.
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { (value, label) ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = Dim.TouchTarget)
                            .selectable(
                                selected = value == selected, role = Role.RadioButton,
                                onClick = {
                                    onPick(value)
                                    onDismiss()
                                }
                            ),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OfmRadio(selected = value == selected, onClick = null)
                        OfmText(label, modifier = Modifier.padding(start = Spacing.md))
                    }
                }
            }
        },
        dismiss = cancelAction(onDismiss)
    )
}

@Composable
fun SettingDivider() {
    OfmDivider(color = OfmTheme.colors.borderDecorative)
}
