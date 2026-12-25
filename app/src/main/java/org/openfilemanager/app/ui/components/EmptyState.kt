package org.openfilemanager.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.openfilemanager.ui.components.OfmButton
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

@Suppress("LongParameterList")
@Composable
fun EmptyState(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Column(
        modifier.padding(Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Box(
            Modifier.size(76.dp).background(OfmTheme.colors.surfaceRaised, OfmTheme.shapes.xl),
            contentAlignment = Alignment.Center
        ) {
            OfmIcon(icon, null, tint = OfmTheme.colors.accent, size = 34.dp)
        }
        Spacer(Modifier.height(Spacing.lg))
        if (title != null) {
            OfmText(title, style = OfmTheme.typography.sectionTitle, textAlign = TextAlign.Center)
            Spacer(Modifier.height(Spacing.xs))
        }
        OfmText(text, style = OfmTheme.typography.body, color = OfmTheme.colors.textSecondary, textAlign = TextAlign.Center)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(Spacing.lg))
            OfmButton(actionLabel, onAction)
        }
    }
}
