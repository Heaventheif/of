package org.openfilemanager.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.openfilemanager.app.R
import org.openfilemanager.app.media.MusicPlaybackLauncher
import org.openfilemanager.app.media.MusicPlaybackService
import org.openfilemanager.app.media.PlayerBus
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.components.OfmDivider
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmSurface
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.avoidBySnackbar
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import org.openfilemanager.ui.uiStartAlign

@Composable
fun MiniPlayer(bus: org.openfilemanager.app.media.PlayerBus, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val s by bus.state.collectAsStateWithLifecycle()
    val cover by bus.cover.collectAsStateWithLifecycle()
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        if (MusicPlaybackService.running) MusicPlaybackLauncher.command(ctx, MusicPlaybackService.ACTION_SYNC)
        else {
            bus.state.value = null
            bus.cover.value = null
            bus.lyrics.value = null
        }
    }
    val st = s?.takeIf { it.count > 0 && MusicPlaybackService.running } ?: return
    OfmSurface(
        color = OfmTheme.colors.surfaceRaised,
        modifier = Modifier.avoidBySnackbar().fillMaxWidth().clickable(onClick = onOpen)
    ) {
        Column(Modifier.navigationBarsPadding()) {
            OfmDivider(color = OfmTheme.colors.borderDecorative)
            Row(
                Modifier.padding(horizontal = Dim.Gutter, vertical = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(40.dp).clip(OfmTheme.shapes.sm)
                        .background(OfmTheme.colors.surfaceHighest),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = cover
                    if (bmp != null) {
                        Image(
                            bmp.asImageBitmap(), null, contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        OfmIcon(Icons.Outlined.MusicNote, null, tint = OfmTheme.colors.accent)
                    }
                }
                Spacer(Modifier.width(Spacing.md))
                OfmText(
                    BidiText.wrap(st.title), style = OfmTheme.typography.body,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = uiStartAlign(),
                    modifier = Modifier.weight(1f)
                )
                OfmIconButton({ MusicPlaybackLauncher.command(ctx, MusicPlaybackService.ACTION_TOGGLE) }) {
                    OfmIcon(
                        if (st.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        stringResource(R.string.ui_play_pause)
                    )
                }
                OfmIconButton({ MusicPlaybackLauncher.command(ctx, MusicPlaybackService.ACTION_STOP) }) {
                    OfmIcon(Icons.Filled.Stop, stringResource(R.string.ui_stop), tint = OfmTheme.colors.danger)
                }
            }
        }
    }
}
