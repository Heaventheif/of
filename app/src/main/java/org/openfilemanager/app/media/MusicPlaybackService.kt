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
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.ops.PendingRequestStore
import org.openfilemanager.app.platform.AppLog
import org.openfilemanager.app.settings.AppSettings
import org.openfilemanager.app.settings.applyLanguage
import org.openfilemanager.app.appContainer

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

/**
 * Gate for the service's CUSTOM command intents. The service is exported for
 * media3 controller discovery and media-button resumption, and started
 * services receive no caller identity, so without this check any installed
 * app could invoke the privileged actions (inject a playlist via EXTRA_URIS,
 * seek, stop, ...). The only senders of these actions are in-process
 * ([MusicPlaybackLauncher]); they attach the per-process [EXTRA_AUTH] token.
 * Constant-time comparison of the presented and expected token. Pure
 * function of primitive parameters, unit-testable.
 */
internal fun isCommandAuthorized(presented: String?, expected: String): Boolean {
    if (presented == null) return false
    return java.security.MessageDigest.isEqual(
        presented.toByteArray(Charsets.UTF_8),
        expected.toByteArray(Charsets.UTF_8)
    )
}

/**
 * Defense in depth for playlist entries: the player must only ever be pointed
 * at local paths or content-provider URIs (the two shapes every in-app
 * caller produces: browser paths, MediaStore items, staged imports). Network
 * playback was never a feature and the app holds no INTERNET permission, so
 * any other scheme is rejected outright. Pure, unit-testable.
 */
internal fun isPlayableUri(entry: String): Boolean =
    entry.startsWith("/") || entry.startsWith("content://") || entry.startsWith("file://")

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
    /** Bumped on every ACTION_START; stale token consumers check it before applying. */
    private var startGeneration = 0L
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
        // Custom actions are internal commands. Started services get no
        // caller identity and the service is exported, so an unauthenticated
        // command (no matter which app sent it) must never be executed —
        // see isCommandAuthorized. Platform intents (null-action restarts,
        // ACTION_MEDIA_BUTTON) are not custom actions and keep going to
        // media3 below, exactly as before.
        val action = intent?.action
        if (action in CUSTOM_ACTIONS && !isCommandAuthorized(intent?.getStringExtra(EXTRA_AUTH), COMMAND_TOKEN)) {
            return rejectUntrustedStart(intent, flags, startId)
        }
        // Only internal custom commands are stopped when nothing is playing.
        // Non-custom intents (null action, ACTION_MEDIA_BUTTON, media3
        // controller intents) must reach super.onStartCommand so media3 can
        // connect to the session.
        if (action in CUSTOM_ACTIONS && action != ACTION_START && playlist.isEmpty()) {
            return stopAfterUnhandledStart()
        }
        // ACTION_START can arrive via startForegroundService while tags are
        // still being read and the player has no items yet — media3 only
        // posts its notification once playback starts, so bridge the
        // 5-second startForeground window with the provider's initial
        // notification (same id/channel: media3 replaces it seamlessly).
        if (action == ACTION_START) {
            try {
                startForeground(
                    NOTIFICATION_ID,
                    notificationProvider.initialNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } catch (e: Exception) {
                AppLog.e("music", "failed to start the foreground service: ${e.javaClass.simpleName}")
                clearBus()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        when (action) {
            ACTION_SYNC -> publish()
            ACTION_START -> {
                val generation = ++startGeneration
                val token = intent.getStringExtra(EXTRA_TOKEN)
                val legacyUris = intent.getStringArrayListExtra(EXTRA_URIS).orEmpty()
                val start = intent.getIntExtra(EXTRA_INDEX, 0)
                if (token == null) {
                    if (!applyStartPlaylist(legacyUris, start) && playlist.isEmpty()) {
                        stopAfterUnhandledStart(); return START_NOT_STICKY
                    }
                } else {
                    // Consuming the pending playlist touches disk: keep the file
                    // IO off Main, then apply the result on Main. A newer START
                    // increments the generation, so a stale consume cannot win.
                    scope.launch {
                        val consumed = withContext(AppDispatchers.io) {
                            runCatching { PendingRequestStore.consumeViewerPlaylist(filesDir, token) }
                                .getOrNull()
                                ?.takeIf { it.kind == PendingRequestStore.KIND_PLAYER_URIS }
                                ?.items
                        }
                        if (generation != startGeneration) return@launch
                        if (!applyStartPlaylist(consumed ?: legacyUris, start) && playlist.isEmpty()) {
                            stopAfterUnhandledStart()
                        }
                    }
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
                player?.shuffleModeEnabled = shuffle
                publish()
            }
            ACTION_CYCLE_REPEAT -> {
                repeat = when (repeat) { RepeatMode.OFF -> RepeatMode.ALL; RepeatMode.ALL -> RepeatMode.ONE; RepeatMode.ONE -> RepeatMode.OFF }
                applyRepeatMode()
                publish()
            }
            ACTION_STOP -> { clearBus(); stopSelf(); return START_NOT_STICKY }
            // Non-custom intents are handled by media3 below.
            else -> Unit
        }
        // Controller/media-button connection intents are handled by media3.
        return super.onStartCommand(intent, flags, startId)
    }

    /**
     * Applies a start playlist to the player. Entries are filtered to the
     * playable shapes (local paths / provider URIs): a remote or exotic
     * scheme is not a feature of this player. Returns true when playback
     * was started.
     */
    private fun applyStartPlaylist(uris: List<String>, start: Int): Boolean {
        val playable = uris.filter(::isPlayableUri)
        if (playable.isEmpty()) return false
        playlist = playable
        index = start.coerceIn(0, playable.lastIndex)
        openCurrent(autoplay = true)
        return true
    }

    /**
     * An authenticated-but-empty START, an unknown action with nothing
     * playing, or an unhandled start: stop without acting. The service must
     * still observe the startForegroundService() contract first — a start
     * delivered through startForegroundService() crashes the app with
     * ForegroundServiceDidNotStartInTimeException when no startForeground()
     * call follows, and external apps can trigger exactly that on an
     * exported service — so the same minimal notification bridge ACTION_START
     * uses is posted (and immediately replaced/removed again by media3 or by
     * the stop itself) before stopping.
     */
    private fun stopAfterUnhandledStart(): Int {
        runCatching {
            startForeground(
                NOTIFICATION_ID,
                notificationProvider.initialNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        }
        clearBus()
        stopSelf()
        return START_NOT_STICKY
    }

    /**
     * Unauthenticated custom command from an untrusted caller. With nothing
     * playing the service stops (after honouring the startForegroundService
     * contract, see [stopAfterUnhandledStart]). With playback active the
     * command is ignored but the start is still acknowledged with the
     * foreground bridge, because stopping or restarting here would let any
     * app disrupt live playback; the service is already foreground through
     * media3, so the bridge is a seamless no-op.
     */
    private fun rejectUntrustedStart(intent: Intent?, flags: Int, startId: Int): Int {
        if (playlist.isEmpty()) return stopAfterUnhandledStart()
        runCatching {
            startForeground(
                NOTIFICATION_ID,
                notificationProvider.initialNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        }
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
            syncToPlayerIndex(newIndex)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) consecutiveFailures = 0
            if (playbackState == Player.STATE_ENDED) advance()
            publish()
        }

        override fun onPlayerError(error: PlaybackException) {
            consecutiveFailures++
            AppLog.e("music", "playback error: ${error.errorCodeName}")
            // Single error path: the classified report goes to bus.errorInbox
            // and is displayed either by OfmApp (outside the player screen) or
            // by PlayerScreen (on it). Emitting to bus.errors as well produced
            // a duplicate snackbar for the same failure.
            bus.reportError(PlaybackErrorClassifier.kindOfError(error.errorCode), error.errorCodeName)
            if (consecutiveFailures >= playlist.size) {
                consecutiveFailures = 0
                clearBus()
                stopSelf()
                return
            }
            next()
        }
    }

    private fun applyRepeatMode() {
        player?.repeatMode = if (repeat == RepeatMode.ONE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    // Keeps in-service bookkeeping aligned with the player's current item:
    // updates tags, cover art and lyrics for the new index without reloading
    // ExoPlayer's media item list (no setMediaItems/prepare here).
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
            // Building MediaItems reads every playlist entry: keep it off the main thread.
            val items = withContext(AppDispatchers.io) { playerItems.of(playlist) }
            if (playlist.getOrNull(i) != entry || index != i) return@launch
            if (items.size == 1) {
                p.setMediaItem(MediaItem.Builder().setUri(uri.toUri()).setMediaMetadata(meta).build(), 0L)
            } else {
                val withMeta = items.toMutableList().also { list -> list[i] = list[i].buildUpon().setMediaMetadata(meta).build() }
                p.setMediaItems(withMeta, i, 0L)
            }
            p.prepare()
            applyRepeatMode()
            p.shuffleModeEnabled = shuffle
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
                AppLog.e("music", "playback did not start after play() - retrying")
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

    private fun titleOf(uri: String): String {
        val name = android.net.Uri.decode(uri.substringAfterLast('/'))
        // A leading-dot file (".mp3") has no extension to strip: the whole
        // name is the title (M5).
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) else name
    }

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

        /** Extra carrying the per-process command token; see [isCommandAuthorized]. */
        internal const val EXTRA_AUTH = "command_auth"

        /**
         * Every action [onStartCommand] treats as an internal privileged
         * command. Platform intents (null action, ACTION_MEDIA_BUTTON) are
         * absent on purpose: they belong to media3 and the system.
         */
        internal val CUSTOM_ACTIONS = setOf(
            ACTION_START, ACTION_TOGGLE, ACTION_NEXT, ACTION_PREV, ACTION_STOP,
            ACTION_TOGGLE_SHUFFLE, ACTION_CYCLE_REPEAT, ACTION_SEEK, ACTION_SYNC
        )

        /**
         * Per-process capability token authenticating the custom command
         * actions: started services expose no caller identity, so the token
         * is the trust boundary between internal commands and anything an
         * external app may send to the exported service. Random per process
         * (256-bit), so it cannot be guessed or carried across restarts.
         */
        private val COMMAND_TOKEN: String by lazy {
            val bytes = ByteArray(32)
            java.security.SecureRandom().nextBytes(bytes)
            bytes.joinToString("") { "%02x".format(it) }
        }

        /** Internal callers attach the command token with this accessor. */
        internal fun commandAuthToken(): String = COMMAND_TOKEN

        internal const val CONTENT_INTENT_REQUEST_CODE = 43_001

    }
}
