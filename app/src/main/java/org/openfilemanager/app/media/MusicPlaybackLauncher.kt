package org.openfilemanager.app.media

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import org.openfilemanager.ops.PendingRequestStore

/**
 * Entry points used by UI code to start/control playback
 * (extracted from MusicPlaybackService's companion).
 */
object MusicPlaybackLauncher {
    private const val PLAYER_LIST_EXTRAS_LIMIT = 64


    internal val bigPlaylistQueue = PlaylistWorkQueue()

    fun start(context: Context, uris: List<String>, index: Int): Boolean {
        if (uris.isEmpty()) {
            MusicPlaybackService.playerBusOf(context).reportError(MusicErrorKind.INVALID_URI, "empty playlist")
            return false
        }
        if (uris.size > PLAYER_LIST_EXTRAS_LIMIT) {
            val appContext = context.applicationContext
            val accepted = bigPlaylistQueue.submit {
                var storedToken: String? = null
                try {
                    storedToken = PendingRequestStore.writeViewerPlaylist(
                        appContext.filesDir, PendingRequestStore.KIND_PLAYER_URIS, uris, index
                    )
                    val intent = Intent(appContext, MusicPlaybackService::class.java)
                        .setAction(MusicPlaybackService.ACTION_START)
                        .putExtra(MusicPlaybackService.EXTRA_INDEX, index)
                        .putExtra(MusicPlaybackService.EXTRA_TOKEN, storedToken)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    val first = uris[index.coerceIn(uris.indices)].toUri()
                    intent.clipData = android.content.ClipData.newUri(appContext.contentResolver, "Audio", first)
                    appContext.startForegroundService(intent)
                } catch (e: Exception) {
                    storedToken?.let { PendingRequestStore.deleteViewerPlaylist(appContext.filesDir, it) }
                    MusicPlaybackService.playerBusOf(context).reportError(MusicErrorKind.BACKGROUND_EXECUTION, e.javaClass.simpleName)
                }
            }
            if (!accepted) {
                MusicPlaybackService.playerBusOf(context).reportError(MusicErrorKind.QUEUE_REJECTED, "queue capacity ${bigPlaylistQueue.queueCapacity}")
                return false
            }
            return true
        }
        return startDirect(context, uris, index)
    }

    private fun startDirect(context: Context, uris: List<String>, index: Int): Boolean {
        return try {
            val intent = Intent(context, MusicPlaybackService::class.java)
                .setAction(MusicPlaybackService.ACTION_START)
                .putExtra(MusicPlaybackService.EXTRA_INDEX, index)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (uris.isNotEmpty()) {
                val first = uris[index.coerceIn(uris.indices)].toUri()
                intent.clipData = android.content.ClipData.newUri(context.contentResolver, "Audio", first)
            }
            intent.putExtra(MusicPlaybackService.EXTRA_URIS, ArrayList(uris))
            context.startForegroundService(intent)
            true
        } catch (e: Exception) {
            MusicPlaybackService.playerBusOf(context).reportError(MusicErrorKind.BACKGROUND_EXECUTION, e.javaClass.simpleName)
            false
        }
    }


    fun command(context: Context, action: String) {
        if (!MusicPlaybackService.running) {
            MusicPlaybackService.playerBusOf(context).state.value = null
            MusicPlaybackService.playerBusOf(context).cover.value = null
            MusicPlaybackService.playerBusOf(context).lyrics.value = null
            return
        }
        runCatching { context.startService(Intent(context, MusicPlaybackService::class.java).setAction(action)) }
    }

    fun command(context: Context, action: String, extraName: String, value: Long) {
        if (!MusicPlaybackService.running) return
        runCatching {
            context.startService(
                Intent(context, MusicPlaybackService::class.java)
                    .setAction(action)
                    .putExtra(extraName, value)
            )
        }
    }
}
