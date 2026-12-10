package org.openfilemanager.app.media

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.collect.ImmutableList
import org.openfilemanager.app.R
import org.openfilemanager.app.platform.NotificationChannels

/**
 * Media3 notification provider for [MusicPlaybackService]. The service is a
 * [MediaSessionService], so media3 drives [createNotification] and owns the
 * foreground transitions.
 *
 * Product decision: the app requests no notification permission and shows no
 * custom notification UI, so this is the bare minimum media3 needs — a small
 * icon, a title and the channel. Playback itself never depends on the
 * notification being visible; on Android 13+ without the permission it is
 * simply hidden while the foreground service keeps running.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackNotificationProvider(
    private val context: Context
) : MediaNotification.Provider {

    fun createChannel() {
        NotificationChannels.ensure(
            context, CHANNEL_ID, context.getString(R.string.music_channel), context.getString(R.string.music_channel_desc),
            NotificationManager.IMPORTANCE_LOW, OLD_CHANNEL_ID, OLD_SILENT_CHANNEL_ID
        )
    }

    override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo =
        MediaNotification.Provider.NotificationChannelInfo(
            CHANNEL_ID, context.getString(R.string.music_channel)
        )

    override fun createNotification(
        session: MediaSession,
        customLayout: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback
    ): MediaNotification {
        val title = session.player.currentMediaItem?.mediaMetadata?.title
            ?: context.getString(R.string.music_channel)
        return MediaNotification(
            MusicPlaybackService.NOTIFICATION_ID,
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
        )
    }

    override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle): Boolean = false

    /**
     * Notification for the manual `startForeground` in the service's
     * [androidx.media3.session.MediaSessionService.onStartCommand]: ACTION_START
     * can arrive via startForegroundService while tags are still being read,
     * and media3 only posts its own notification once the player has items.
     * Same id and channel as the provider, so media3 replaces it seamlessly.
     */
    fun initialNotification(): Notification =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(context.getString(R.string.music_channel))
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    companion object {
        const val CHANNEL_ID = "music_media"
        private const val OLD_CHANNEL_ID = "music"
        private const val OLD_SILENT_CHANNEL_ID = "music_silent"
    }
}
