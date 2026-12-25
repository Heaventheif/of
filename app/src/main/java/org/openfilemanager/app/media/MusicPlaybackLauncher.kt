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

    /**
     * Binder transactions cap ClipData at ~1 MB; 64 content URIs stay far
     * below that while covering the playable part of any real queue
     * (startDirect also passes the full list in EXTRA_URIS).
     */
    private const val CLIP_DATA_MAX_URIS = 64


    internal val bigPlaylistQueue = PlaylistWorkQueue()

    /**
     * Requests playback for [uris] starting at [index].
     *
     * For oversized playlists the request is serialized through
     * [bigPlaylistQueue]; a `true` return means the request was ACCEPTED and
     * will be dispatched by the queue, not that the service already started.
     * Failures after acceptance are reported asynchronously through the player
     * bus error inbox (surfaced as snackbars by the UI shell).
     */
    fun start(context: Context, uris: List<String>, index: Int): Boolean {
        val appContext = context.applicationContext
        if (uris.isEmpty()) {
            MusicPlaybackService.playerBusOf(appContext).reportError(MusicErrorKind.INVALID_URI, "empty playlist")
            return false
        }
        if (uris.size > PLAYER_LIST_EXTRAS_LIMIT) {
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
                        .putExtra(MusicPlaybackService.EXTRA_AUTH, MusicPlaybackService.commandAuthToken())
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    intent.clipData = audioClipData(appContext, uris, index)
                    appContext.startForegroundService(intent)
                } catch (e: Exception) {
                    storedToken?.let { PendingRequestStore.deleteViewerPlaylist(appContext.filesDir, it) }
                    // Use the application context here: the queue may run this
                    // after the calling Activity is gone, so it must not be
                    // captured (that would leak the Activity).
                    MusicPlaybackService.playerBusOf(appContext).reportError(MusicErrorKind.BACKGROUND_EXECUTION, e.javaClass.simpleName)
                }
            }
            if (!accepted) {
                MusicPlaybackService.playerBusOf(appContext).reportError(MusicErrorKind.QUEUE_REJECTED, "queue capacity ${bigPlaylistQueue.queueCapacity}")
                return false
            }
            return true
        }
        return startDirect(appContext, uris, index)
    }

    private fun startDirect(context: Context, uris: List<String>, index: Int): Boolean {
        return try {
            val intent = Intent(context, MusicPlaybackService::class.java)
                .setAction(MusicPlaybackService.ACTION_START)
                .putExtra(MusicPlaybackService.EXTRA_INDEX, index)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.clipData = audioClipData(context, uris, index)
            intent.putExtra(MusicPlaybackService.EXTRA_URIS, ArrayList(uris))
            intent.putExtra(MusicPlaybackService.EXTRA_AUTH, MusicPlaybackService.commandAuthToken())
            context.startForegroundService(intent)
            true
        } catch (e: Exception) {
            MusicPlaybackService.playerBusOf(context).reportError(MusicErrorKind.BACKGROUND_EXECUTION, e.javaClass.simpleName)
            false
        }
    }

    /**
     * Grants the service read access to the playable window of content
     * URIs, starting at the selected track: with more URIs than the binder
     * cap allows, the tracks most likely to play next (the selected one
     * first, then the following ones) must be granted, not the first ones.
     * Local paths need no grant.
     */
    private fun audioClipData(context: Context, uris: List<String>, selectedIndex: Int): android.content.ClipData? {
        val contentUris = clipGrantWindow(uris, selectedIndex)
            .filter { it.startsWith("content:") }
            .mapNotNull { runCatching { it.toUri() }.getOrNull() }
            .take(CLIP_DATA_MAX_URIS)
            .toList()
        if (contentUris.isEmpty()) return null
        return android.content.ClipData.newUri(context.contentResolver, "Audio", contentUris.first())
            .also { clip -> contentUris.drop(1).forEach { clip.addItem(android.content.ClipData.Item(it)) } }
    }

    /**
     * The ClipData grant window of [uris] for playback starting at
     * [selectedIndex]: the [CLIP_DATA_MAX_URIS] entries starting with the
     * selected track, so a deep selection (e.g. 150 of 200) keeps its grant
     * instead of being cut off by the first-64 window.
     */
    internal fun clipGrantWindow(uris: List<String>, selectedIndex: Int): List<String> {
        if (uris.isEmpty()) return emptyList()
        val start = selectedIndex.coerceIn(0, uris.size - 1)
        val end = minOf(uris.size, start + CLIP_DATA_MAX_URIS)
        return uris.subList(start, end)
    }

    /**
     * Explicit stopped-state report instead of silently blanking the screens:
     * a stranded "Nothing playing" view is replaced by an honest notice through
     * the error inbox, and the stale state, cover and lyrics are cleared.
     */
    private fun reportStopped(context: Context, action: String) {
        MusicPlaybackService.playerBusOf(context).state.value = null
        MusicPlaybackService.playerBusOf(context).cover.value = null
        MusicPlaybackService.playerBusOf(context).lyrics.value = null
        MusicPlaybackService.playerBusOf(context)
            .reportError(MusicErrorKind.SERVICE_STOPPED, action)
    }

    fun command(context: Context, action: String) {
        if (!MusicPlaybackService.running) {
            reportStopped(context, action)
            return
        }
        runCatching {
            context.startService(
                Intent(context, MusicPlaybackService::class.java)
                    .setAction(action)
                    .putExtra(MusicPlaybackService.EXTRA_AUTH, MusicPlaybackService.commandAuthToken())
            )
        }
    }

    fun command(context: Context, action: String, extraName: String, value: Long) {
        if (!MusicPlaybackService.running) {
            reportStopped(context, action)
            return
        }
        runCatching {
            context.startService(
                Intent(context, MusicPlaybackService::class.java)
                    .setAction(action)
                    .putExtra(extraName, value)
                    .putExtra(MusicPlaybackService.EXTRA_AUTH, MusicPlaybackService.commandAuthToken())
            )
        }
    }
}
