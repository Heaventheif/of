package org.openfilemanager.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import org.openfilemanager.app.media.MusicPlaybackService
import org.openfilemanager.app.media.PlayerBus
import org.openfilemanager.app.R
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.components.avoidBySnackbar
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.app.media.MusicPlaybackLauncher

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
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.avoidBySnackbar().navigationBarsPadding().fillMaxWidth().clickable(onClick = onOpen)
    ) {
        Row(Modifier.padding(horizontal = Dim.Gutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                val bmp = cover
                if (bmp != null) Image(bmp.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Icon(Icons.Outlined.MusicNote, null, tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(12.dp))
            Text(BidiText.wrap(st.title), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            IconButton({ MusicPlaybackLauncher.command(ctx, MusicPlaybackService.ACTION_TOGGLE) }) {
                Icon(if (st.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, stringResource(R.string.ui_play_pause))
            }
            IconButton({ MusicPlaybackLauncher.command(ctx, MusicPlaybackService.ACTION_STOP) }) {
                Icon(Icons.Filled.Stop, stringResource(R.string.ui_stop), tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}
