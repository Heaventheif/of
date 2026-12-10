package org.openfilemanager.app.platform
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

object NotificationChannels {

    fun ensure(
        context: Context,
        channelId: String,
        name: String,
        description: String,
        importance: Int,
        vararg oldChannelIds: String
    ) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        oldChannelIds.forEach { nm.deleteNotificationChannel(it) }
        val channel = NotificationChannel(channelId, name, importance).apply {
            this.description = description
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannel(channel)
    }
}
