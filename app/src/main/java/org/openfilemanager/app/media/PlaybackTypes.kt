package org.openfilemanager.app.media

import androidx.core.net.toUri
import androidx.media3.common.MediaItem

enum class RepeatMode { OFF, ALL, ONE }

internal class PlayerItemsCache(private val uriOf: (String) -> String) {
    // Guarded by the monitor: of() is invoked from openJob coroutines that can
    // overlap (a cancelled openCurrent relaunches while the old coroutine is
    // still inside the build), so the cache swap must be atomic. Strictly
    // non-suspend code: synchronized, no Mutex needed.
    private var cachedFor: List<String> = emptyList()
    private var items: List<MediaItem> = emptyList()

    @Synchronized
    fun of(playlist: List<String>): List<MediaItem> {
        if (cachedFor !== playlist) {
            cachedFor = playlist
            items = playlist.map { MediaItem.Builder().setUri(uriOf(it).toUri()).build() }
        }
        return items
    }
}

data class PlaybackState(
    val playing: Boolean,
    val index: Int,
    val count: Int,
    val title: String,
    val artist: String,
    val album: String,
    val positionMs: Long,
    val durationMs: Long,
    val repeat: RepeatMode,
    val shuffle: Boolean
)

data class TrackTags(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val artwork: ByteArray? = null
)

data class LyricLine(val timeMs: Long, val text: String)

enum class MusicErrorKind {
    INVALID_URI,
    UNSUPPORTED,
    ACCESS_DENIED,
    FILE_MISSING,
    INIT_FAILED,
    DECODE_FAILED,
    QUEUE_REJECTED,
    BACKGROUND_EXECUTION,
    /** A UI command arrived while the playback service is not running. */
    SERVICE_STOPPED,
    UNEXPECTED
}

class MusicPlaybackError(val id: Long, val kind: MusicErrorKind, val detail: String?)

