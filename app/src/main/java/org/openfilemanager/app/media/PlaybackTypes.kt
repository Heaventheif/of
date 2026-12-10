package org.openfilemanager.app.media

import androidx.core.net.toUri
import androidx.media3.common.MediaItem

enum class RepeatMode { OFF, ALL, ONE }

internal class PlayerItemsCache(private val uriOf: (String) -> String) {
    private var cachedFor: List<String> = emptyList()
    private var items: List<MediaItem> = emptyList()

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
    UNEXPECTED
}

class MusicPlaybackError(val id: Long, val kind: MusicErrorKind, val detail: String?)

