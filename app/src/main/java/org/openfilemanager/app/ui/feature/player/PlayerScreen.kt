package org.openfilemanager.app.ui.feature.player

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import org.openfilemanager.ui.components.OfmSlider
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.RepeatOne
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.openfilemanager.app.R
import org.openfilemanager.app.media.LyricLine
import org.openfilemanager.app.media.MusicErrorKind
import org.openfilemanager.app.media.MusicPlaybackError
import org.openfilemanager.app.media.MusicPlaybackLauncher
import org.openfilemanager.app.media.MusicPlaybackService
import org.openfilemanager.app.media.PlaybackState
import org.openfilemanager.app.media.PlayerBus
import org.openfilemanager.app.media.RepeatMode
import org.openfilemanager.app.ui.components.OfmTopBar
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmIconButtonVariant
import org.openfilemanager.ui.components.OfmSurface
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.OfmTextButton
import org.openfilemanager.ui.layout.OfmScaffold
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

private fun clock(ms: Long): String {
    val t = (ms / 1000).coerceAtLeast(0)
    return "\u2066%d:%02d\u2069".format(t / 60, t % 60)
}

@Composable
fun PlayerScreen(bus: PlayerBus, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val st by bus.state.collectAsStateWithLifecycle()
    val cover by bus.cover.collectAsStateWithLifecycle()
    val lyrics by bus.lyrics.collectAsStateWithLifecycle()
    val errorInbox by bus.errorInbox.collectAsStateWithLifecycle()
    var drag by remember { mutableStateOf<Float?>(null) }
    BackHandler(onBack = onBack)

    OfmScaffold(
        topBar = {
            OfmTopBar(title = stringResource(R.string.ui_now_playing), onBack = onBack)
        }
    ) { pad ->
        val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
        val compact = (windowHeight - pad.calculateTopPadding() - pad.calculateBottomPadding()) < 540.dp
        val s = st
        if (s == null) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    OfmText(stringResource(R.string.ui_nothing_playing), color = OfmTheme.colors.textSecondary)
                    errorInbox.firstOrNull()?.let { error ->
                        Spacer(Modifier.height(Spacing.md))
                        MusicErrorRow(
                            error = error,
                            onDismiss = { bus.acknowledgeError(error.id) }
                        )
                    }
                }
            }
        } else Column(
            Modifier.padding(pad).fillMaxSize()
                .then(if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = Spacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            errorInbox.firstOrNull()?.let { error ->
                MusicErrorRow(
                    error = error,
                    onDismiss = { bus.acknowledgeError(error.id) }
                )
                Spacer(Modifier.height(Spacing.md))
            }
            Spacer(Modifier.height(Spacing.lg))
            Box(
                (
                    if (compact) {
                        Modifier.size(180.dp)
                    } else {
                        // Gives up height first, so the transport controls stay on screen.
                        Modifier.weight(2f, fill = false).widthIn(max = 320.dp).aspectRatio(1f)
                    }
                    )
                    .clip(OfmTheme.shapes.xl)
                    .background(OfmTheme.colors.surfaceRaised),
                contentAlignment = Alignment.Center
            ) {
                val bmp = cover
                if (bmp != null) Image(bmp.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else OfmIcon(Icons.Outlined.MusicNote, null, tint = OfmTheme.colors.accent, modifier = Modifier.size(96.dp))
            }
            Spacer(Modifier.height(Spacing.lg))
            OfmText(BidiText.wrap(s.title), style = OfmTheme.typography.sectionTitle, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            if (s.artist.isNotBlank()) OfmText(
                BidiText.wrap(s.artist), style = OfmTheme.typography.body,
                color = OfmTheme.colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            InfoOrLyrics(s, lyrics, (if (compact) Modifier.heightIn(min = 72.dp) else Modifier.weight(1f)).fillMaxWidth())
            val dur = s.durationMs.coerceAtLeast(1L).toFloat()
            OfmSlider(
                value = drag ?: (s.positionMs / dur).coerceIn(0f, 1f),
                onValueChange = { drag = it },
                onValueChangeFinished = {
                    drag?.let { MusicPlaybackLauncher.command(ctx, MusicPlaybackService.ACTION_SEEK, MusicPlaybackService.EXTRA_POSITION_MS, (it * dur).toLong()) }
                    drag = null
                }
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                OfmText(
                    clock((drag?.times(dur))?.toLong() ?: s.positionMs),
                    style = OfmTheme.typography.mono,
                    color = OfmTheme.colors.textSecondary
                )
                OfmText(
                    clock(s.durationMs),
                    style = OfmTheme.typography.mono,
                    color = OfmTheme.colors.textSecondary
                )
            }
            Spacer(Modifier.height(Spacing.md))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                OfmIconButton({ MusicPlaybackLauncher.command(ctx, MusicPlaybackService.ACTION_TOGGLE_SHUFFLE) }) {
                    OfmIcon(Icons.Outlined.Shuffle, stringResource(R.string.ui_shuffle),
                        tint = if (s.shuffle) OfmTheme.colors.accent else OfmTheme.colors.textSecondary)
                }
                OfmIconButton({ MusicPlaybackLauncher.command(ctx, MusicPlaybackService.ACTION_PREV) }, Modifier.size(56.dp)) {
                    OfmIcon(Icons.Outlined.SkipPrevious, stringResource(R.string.ui_previous), modifier = Modifier.size(36.dp))
                }
                OfmIconButton(
                    onClick = { MusicPlaybackLauncher.command(ctx, MusicPlaybackService.ACTION_TOGGLE) },
                    modifier = Modifier.size(72.dp),
                    variant = OfmIconButtonVariant.Filled,
                    shape = CircleShape
                ) {
                    OfmIcon(if (s.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, stringResource(R.string.ui_play_pause), modifier = Modifier.size(40.dp))
                }
                OfmIconButton({ MusicPlaybackLauncher.command(ctx, MusicPlaybackService.ACTION_NEXT) }, Modifier.size(56.dp)) {
                    OfmIcon(Icons.Outlined.SkipNext, stringResource(R.string.ui_next), modifier = Modifier.size(36.dp))
                }
                OfmIconButton({ MusicPlaybackLauncher.command(ctx, MusicPlaybackService.ACTION_CYCLE_REPEAT) }) {
                    OfmIcon(
                        if (s.repeat == RepeatMode.ONE) Icons.Outlined.RepeatOne else Icons.Outlined.Repeat, stringResource(R.string.ui_repeat),
                        tint = if (s.repeat == RepeatMode.OFF) OfmTheme.colors.textSecondary else OfmTheme.colors.accent
                    )
                }
            }
            Spacer(Modifier.height(Spacing.sm))
            OfmText(
                "\u2066${s.index + 1} / ${s.count}\u2069", style = OfmTheme.typography.mono,
                color = OfmTheme.colors.textSecondary
            )
            Spacer(Modifier.height(Spacing.xl))
        }
    }
}

@Composable
private fun InfoOrLyrics(s: PlaybackState, lyrics: List<LyricLine>?, modifier: Modifier = Modifier) {
    Box(modifier.padding(vertical = Spacing.sm), contentAlignment = Alignment.Center) {
        val synced = lyrics?.takeIf { l -> l.isNotEmpty() && l.first().timeMs >= 0 }
        if (synced != null) {
            val cur = remember(synced, s.positionMs) {
                synced.indexOfLast { it.timeMs <= s.positionMs }
            }
            val line = synced.getOrNull(cur)?.text.orEmpty()
            AnimatedContent(
                targetState = line,
                transitionSpec = {
                    (slideInVertically { it / 2 } + fadeIn()) togetherWith (slideOutVertically { -it / 2 } + fadeOut())
                },
                label = "lyric"
            ) { t ->
                OfmText(
                    BidiText.wrap(t.ifBlank { "♪" }),
                    style = OfmTheme.typography.itemTitle,
                    color = OfmTheme.colors.accent,
                    textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
        } else if (!lyrics.isNullOrEmpty()) {
            OfmText(
                BidiText.wrap(lyrics.joinToString("   •   ") { it.text }),
                style = OfmTheme.typography.itemTitle,
                color = OfmTheme.colors.accent,
                maxLines = 1, softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, velocity = 40.dp)
            )
        } else {
            val parts = listOf(s.artist, s.album).filter { it.isNotBlank() }
            if (parts.isNotEmpty()) OfmText(
                BidiText.wrap(parts.joinToString("  •  ")),
                style = OfmTheme.typography.body,
                color = OfmTheme.colors.textSecondary,
                maxLines = 1, softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, velocity = 30.dp)
            )
        }
    }
}

fun musicErrorMessage(ctx: android.content.Context, kind: MusicErrorKind, detail: String?): String = when (kind) {
    MusicErrorKind.BACKGROUND_EXECUTION -> ctx.getString(R.string.music_error_background, detail ?: "")
    MusicErrorKind.INVALID_URI -> ctx.getString(R.string.music_error_invalid_uri)
    MusicErrorKind.UNSUPPORTED -> ctx.getString(R.string.music_error_unsupported)
    MusicErrorKind.ACCESS_DENIED -> ctx.getString(R.string.music_error_access_denied)
    MusicErrorKind.FILE_MISSING -> ctx.getString(R.string.music_error_file_missing)
    MusicErrorKind.INIT_FAILED -> ctx.getString(R.string.music_error_init)
    MusicErrorKind.DECODE_FAILED -> ctx.getString(R.string.music_error_decode)
    MusicErrorKind.QUEUE_REJECTED -> ctx.getString(R.string.music_error_queue_rejected)
    MusicErrorKind.SERVICE_STOPPED -> ctx.getString(R.string.music_error_service_stopped)
    MusicErrorKind.UNEXPECTED -> ctx.getString(R.string.music_error_unexpected)
}

@Composable
fun musicErrorText(kind: MusicErrorKind, detail: String?): String =
    musicErrorMessage(LocalContext.current, kind, detail)

@Composable
fun MusicErrorRow(error: MusicPlaybackError, onDismiss: () -> Unit) {
    OfmSurface(
        shape = OfmTheme.shapes.md,
        color = OfmTheme.colors.dangerContainer,
        contentColor = OfmTheme.colors.onDangerContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OfmText(
                musicErrorText(error.kind, error.detail),
                style = OfmTheme.typography.body,
                modifier = Modifier.weight(1f)
            )
            OfmTextButton(onDismiss, color = OfmTheme.colors.onDangerContainer) {
                OfmText(stringResource(R.string.music_error_dismiss))
            }
        }
    }
}
