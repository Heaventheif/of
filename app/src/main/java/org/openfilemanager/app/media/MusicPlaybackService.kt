package org.openfilemanager.app.media
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.IBinder
import java.io.File
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.app.R
import org.openfilemanager.ops.PendingRequestStore
import org.openfilemanager.app.platform.AppLog
import org.openfilemanager.app.settings.AppSettings
import org.openfilemanager.app.settings.applyLanguage
import org.openfilemanager.app.appContainer
import org.openfilemanager.ui.BidiText

/**
 * External media controllers allowed to connect to [MusicPlaybackService]:
 * the app's own package, the system (uid [android.os.Process.SYSTEM_UID] —
 * includes SystemUI, which drives the media-button/resume path), and the
 * well-known controller packages below. Everything else gets no session at
 * all: the service is exported for media-button resumption, so without this
 * gate any installed app could control playback or push media items onto
 * the player. Pure function of primitive parameters, unit-testable.
 */
internal fun isTrustedMediaController(packageName: String?, uid: Int, ownPackage: String?): Boolean {
    if (ownPackage != null && packageName == ownPackage) return true
    return uid == android.os.Process.SYSTEM_UID ||
        (packageName != null && packageName in TRUSTED_MEDIA_CONTROLLER_PACKAGES)
}

/**
 * Known external media controller packages; extend only deliberately, each
 * entry is an app allowed to browse and control this player.
 */
private val TRUSTED_MEDIA_CONTROLLER_PACKAGES = setOf(
    "com.google.android.projection.gearhead", // Android Auto (phone projection)
    "com.google.android.googlequicksearchbox", // Assistant / Google app
    "com.android.car.media", // Automotive OS media center
)

class MusicPlaybackService : MediaSessionService() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(newBase.applyLanguage())
    }

    private lateinit var bus: PlayerBus
    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private lateinit var notifications: NotificationManager
    private val scope = CoroutineScope(SupervisorJob() + AppDispatchers.main)

    private var playlist: List<String> = emptyList()
    private var index = 0
    private var repeat = RepeatMode.OFF
    private var shuffle = false
    private var consecutiveFailures = 0
    private var tags: TrackTags = TrackTags()
    private var tickerJob: Job? = null
    private var openJob: Job? = null

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        bus = appContainer.playerBus
        running = true
        scope.launch {
            AppSettings.get(applicationContext).ensureLoaded()
            repeat = AppSettings.get(applicationContext).defaultRepeat
            applyRepeatMode()
        }
        notifications = getSystemService(NotificationManager::class.java)
        createChannel()
        // media3 owns the playback notification (minimal, see the provider)
        // and the foreground transitions tied to playback.
        setMediaNotificationProvider(notificationProvider)
        val exo = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
            .also { it.addListener(playerListener) }
        player = exo
        session = MediaSession.Builder(this, exo)
            .setSessionActivity(
                android.app.PendingIntent.getActivity(
                    this,
                    CONTENT_INTENT_REQUEST_CODE,
                    Intent(this, org.openfilemanager.app.ui.shell.OfmActivity::class.java).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    ),
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                        android.app.PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()
    }

    // MediaSessionService returns the session binder here (in-process
    // controllers bind to the service); returning null would break them.
    override fun onBind(intent: Intent?): IBinder? = super.onBind(intent)

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        // The service is exported (media-button resumption + external
        // controllers): hand the session only to trusted controllers — any
        // other installed app gets no session, so it can neither control
        // playback nor inject media items.
        return if (isTrustedMediaController(controllerInfo.packageName, controllerInfo.uid, packageName)) {
            session
        } else {
            null
        }
    }

    private fun clearBus() {
        bus.state.value = null
        bus.cover.value = null
        bus.lyrics.value = null
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        clearBus()
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // ACTION_START can arrive via startForegroundService while tags are
        // still being read and the player has no items yet — media3 only
        // posts its notification once playback starts, so bridge the
        // 5-second startForeground window with the provider's initial
        // notification (same id/channel: media3 replaces it seamlessly).
        if (intent?.action == ACTION_START) {
            try {
                startForeground(
                    NOTIFICATION_ID,
                    notificationProvider.initialNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } catch (e: Exception) {
                AppLog.e("music", "تعذّر بدء الخدمة الأمامية: ${e.javaClass.simpleName}")
                clearBus()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (intent?.action != ACTION_START && playlist.isEmpty()) {
            clearBus()
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_SYNC -> publish()
            ACTION_START -> {
                val uris = intent.getStringExtra(EXTRA_TOKEN)?.let { token ->
                    runCatching { PendingRequestStore.consumeViewerPlaylist(filesDir, token) }
                        .getOrNull()
                        ?.takeIf { it.kind == PendingRequestStore.KIND_PLAYER_URIS }
                        ?.items
                } ?: intent.getStringArrayListExtra(EXTRA_URIS).orEmpty()
                val start = intent.getIntExtra(EXTRA_INDEX, 0)
                if (uris.isNotEmpty()) {
                    playlist = uris
                    index = start.coerceIn(0, uris.lastIndex)
                    openCurrent(autoplay = true)
                } else if (playlist.isEmpty()) {
                    clearBus(); stopSelf(); return START_NOT_STICKY
                }
            }
            ACTION_TOGGLE -> if (player?.isPlaying == true) pause() else startPlayback()
            ACTION_NEXT -> next()
            ACTION_PREV -> previous()
            ACTION_SEEK -> {
                intent.getLongExtra(EXTRA_POSITION_MS, -1).takeIf { it >= 0 }?.let { player?.seekTo(it) }
                publish()
            }
            ACTION_TOGGLE_SHUFFLE -> {
                shuffle = !shuffle
                publish()
            }
            ACTION_CYCLE_REPEAT -> {
                repeat = when (repeat) { RepeatMode.OFF -> RepeatMode.ALL; RepeatMode.ALL -> RepeatMode.ONE; RepeatMode.ONE -> RepeatMode.OFF }
                applyRepeatMode()
                publish()
            }
            ACTION_STOP -> { clearBus(); stopSelf(); return START_NOT_STICKY }
            else -> if (playlist.isEmpty()) { clearBus(); stopSelf() }
        }
        // Controller/media-button connection intents are handled by media3.
        return super.onStartCommand(intent, flags, startId)
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            publish()
            if (isPlaying) {
                consecutiveFailures = 0
                startTicker()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            publish()
        }

        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
            publish()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                reason != Player.MEDIA_ITEM_TRANSITION_REASON_SEEK
            ) return
            val newIndex = player?.currentMediaItemIndex ?: return
            if (newIndex !in playlist.indices || newIndex == index) return
            if (shuffle && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                player?.pause()
                index = newIndex
                next()
                return
            }
            syncToPlayerIndex(newIndex)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) consecutiveFailures = 0
            if (playbackState == Player.STATE_ENDED) advance()
            publish()
        }

        override fun onPlayerError(error: PlaybackException) {
            consecutiveFailures++
            AppLog.e("music", "خطأ تشغيل: ${error.errorCodeName}")
            bus.reportError(PlaybackErrorClassifier.kindOfError(error.errorCode), error.errorCodeName)
            if (consecutiveFailures >= playlist.size) {
                consecutiveFailures = 0
                clearBus()
                stopSelf()
                return
            }
            bus.errors.tryEmit(getString(R.string.music_error_skipping, BidiText.wrap(titleOf(playlist[index]))))
            next()
        }
    }

    private fun applyRepeatMode() {
        player?.repeatMode = if (repeat == RepeatMode.ONE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    private fun syncToPlayerIndex(newIndex: Int) {
        index = newIndex
        val entry = playlist[newIndex]
        openJob?.cancel()
        openJob = scope.launch {
            val loadedTags = playlistLoader.readTags(entry)
            if (index != newIndex) return@launch
            tags = loadedTags
            bus.cover.value = tags.artwork?.let { playlistLoader.decodeCoverOffMain(it) }
            bus.lyrics.value = playlistLoader.readLyrics(entry)
            publish()
        }
        publish()
    }

    private fun openCurrent(autoplay: Boolean) {
        val p = player ?: return
        if (playlist.isEmpty()) return
        val i = index
        val entry = playlist[i]
        openJob?.cancel()
        openJob = scope.launch {
            val loadedTags = playlistLoader.readTags(entry)
            if (playlist.getOrNull(i) != entry || index != i) {
                return@launch
            }
            tags = loadedTags
            val uri = playbackUriOf(entry)
            val meta = MediaMetadata.Builder()
                .setTitle(tags.title ?: titleOf(entry))
                .setArtist(tags.artist ?: "")
                .setAlbumTitle(tags.album ?: "")
                .apply { tags.artwork?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) } }
                .build()
            val items = playerItems.of(playlist)
            if (items.size == 1) {
                p.setMediaItem(MediaItem.Builder().setUri(uri.toUri()).setMediaMetadata(meta).build(), 0L)
            } else {
                val withMeta = items.toMutableList().also { list -> list[i] = list[i].buildUpon().setMediaMetadata(meta).build() }
                p.setMediaItems(withMeta, i, 0L)
            }
            p.prepare()
            applyRepeatMode()
            bus.cover.value = tags.artwork?.let { playlistLoader.decodeCoverOffMain(it) }
            bus.lyrics.value = playlistLoader.readLyrics(entry)
            if (autoplay) startPlayback() else publish()
        }
    }

    private fun playbackUriOf(entry: String): String =
        if (entry.startsWith("/")) android.net.Uri.fromFile(File(entry)).toString() else entry

    private val playerItems = PlayerItemsCache { playbackUriOf(it) }
    private val playlistLoader by lazy { PlaylistLoader(this) }
    private val notificationProvider by lazy { PlaybackNotificationProvider(this) }

    private fun createChannel() = notificationProvider.createChannel()

    private fun startPlayback() {
        val p = player ?: return
        if (p.mediaItemCount == 0 && playlist.isNotEmpty()) {
            openCurrent(autoplay = true)
            return
        }
        when (p.playbackState) {
            Player.STATE_IDLE -> p.prepare()
            Player.STATE_ENDED -> p.seekToDefaultPosition()
            else -> {}
        }
        p.play()
        publish()
        scope.launch {
            delay(700)
            if (!p.isPlaying && p.playWhenReady &&
                p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE
            ) {
                AppLog.e("music", "لم يبدأ التشغيل بعد play() — إعادة محاولة")
                runCatching { p.play() }
                publish()
            }
        }
    }

    private fun pause() {
        player?.pause()
        publish()
    }

    private fun next() {
        if (playlist.isEmpty()) return
        index = if (shuffle && playlist.size > 1) {
            var candidate = index
            while (candidate == index) candidate = (0..playlist.lastIndex).random()
            candidate
        } else (index + 1) % playlist.size
        openCurrent(autoplay = true)
    }

    private fun previous() {
        if (playlist.isEmpty()) return
        index = if (index > 0) index - 1 else playlist.lastIndex
        openCurrent(autoplay = true)
    }

    private fun advance() {
        if (repeat == RepeatMode.OFF && index == playlist.lastIndex) {
            player?.pause()
            player?.seekTo(0)
            return
        }
        if (repeat != RepeatMode.ONE) next()
    }

    private fun titleOf(uri: String): String =
        android.net.Uri.decode(uri.substringAfterLast('/')).substringBeforeLast('.')

    private fun publish() {
        val p = player
        bus.state.value = PlaybackState(
            playing = p?.isPlaying == true,
            index = index,
            count = playlist.size,
            title = if (playlist.isEmpty()) "" else (tags.title ?: titleOf(playlist[index])),
            artist = tags.artist ?: "",
            album = tags.album ?: "",
            positionMs = p?.currentPosition ?: 0L,
            durationMs = p?.duration?.takeIf { it != C.TIME_UNSET } ?: 0L,
            repeat = repeat,
            shuffle = shuffle
        )
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive && player?.isPlaying == true) {
                delay(500)
                publish()
            }
        }
    }

    override fun onDestroy() {
        running = false
        session?.release()
        session = null
        player?.release()
        player = null
        tickerJob?.cancel()
        scope.cancel()
        bus.state.value = null
        bus.cover.value = null
        bus.lyrics.value = null
        notifications.cancel(NOTIFICATION_ID)
        super.onDestroy()
    }

    companion object {
        const val NOTIFICATION_ID = 43

        internal fun playerBusOf(context: Context): PlayerBus = context.appContainer.playerBus
        const val ACTION_START = "org.openfilemanager.app.music.START"
        const val ACTION_TOGGLE = "org.openfilemanager.app.music.TOGGLE"
        const val ACTION_NEXT = "org.openfilemanager.app.music.NEXT"
        const val ACTION_PREV = "org.openfilemanager.app.music.PREV"
        const val ACTION_STOP = "org.openfilemanager.app.music.STOP"
        const val ACTION_TOGGLE_SHUFFLE = "org.openfilemanager.app.music.SHUFFLE"
        const val ACTION_CYCLE_REPEAT = "org.openfilemanager.app.music.REPEAT"
        const val ACTION_SEEK = "org.openfilemanager.app.music.SEEK"
        const val ACTION_SYNC = "org.openfilemanager.app.music.SYNC"

        @Volatile
        var running: Boolean = false
            private set
        const val EXTRA_URIS = "uris"
        const val EXTRA_INDEX = "index"
        const val EXTRA_POSITION_MS = "position_ms"

        const val EXTRA_TOKEN = "playlist_token"

        internal const val CONTENT_INTENT_REQUEST_CODE = 43_001

    }
}
