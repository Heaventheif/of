package org.openfilemanager.ui.layout

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onSizeChanged
import org.openfilemanager.ui.theme.Spacing
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.openfilemanager.ui.theme.OfmTheme

/** Insets-safe slot layout: top bar, content, optional floating button and bottom bar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OfmScaffold(
    modifier: Modifier = Modifier,
    containerColor: Color = OfmTheme.colors.canvas,
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit
) {
    // A bottom bar draws into the navigation-bar inset itself. Without one (or when
    // it renders nothing) the content has to stay above that inset.
    var hasBottomBar by remember { mutableStateOf(false) }
    val contentInsets = if (hasBottomBar) {
        Modifier.consumeWindowInsets(WindowInsets.navigationBars)
    } else {
        Modifier.navigationBarsPadding()
    }
    Column(modifier.fillMaxSize().background(containerColor)) {
        topBar()
        Box(Modifier.weight(1f).fillMaxWidth().then(contentInsets)) {
            content(PaddingValues(0.dp))
            Box(Modifier.align(Alignment.BottomEnd).padding(Spacing.lg)) {
                floatingActionButton()
            }
        }
        Box(Modifier.onSizeChanged { hasBottomBar = it.height > 0 }) { bottomBar() }
    }
}
