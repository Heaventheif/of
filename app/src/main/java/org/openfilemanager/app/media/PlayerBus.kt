package org.openfilemanager.app.media

import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface PlayerBus {
    val state: MutableStateFlow<PlaybackState?>
    val cover: MutableStateFlow<Bitmap?>
    val lyrics: MutableStateFlow<List<LyricLine>?>
    val errors: MutableSharedFlow<String>
    val errorInbox: StateFlow<List<MusicPlaybackError>>
    fun reportError(kind: MusicErrorKind, detail: String?): Boolean
    fun acknowledgeError(id: Long): Boolean
}

class PlayerBusImpl : PlayerBus {
    override val state = MutableStateFlow<PlaybackState?>(null)

    override val cover = MutableStateFlow<Bitmap?>(null)

    override val lyrics = MutableStateFlow<List<LyricLine>?>(null)

    override val errors = MutableSharedFlow<String>(extraBufferCapacity = 8)

    private val errorSeq = java.util.concurrent.atomic.AtomicLong(1)

    private val _errorInbox = MutableStateFlow<List<MusicPlaybackError>>(emptyList())

    override val errorInbox: StateFlow<List<MusicPlaybackError>> = _errorInbox.asStateFlow()

    override fun reportError(kind: MusicErrorKind, detail: String?): Boolean = synchronized(this) {
        if (_errorInbox.value.any { it.kind == kind && it.detail == detail }) return false
        val error = MusicPlaybackError(errorSeq.getAndIncrement(), kind, detail)
        val next = if (_errorInbox.value.size >= MAX_ERROR_INBOX) {
            _errorInbox.value.drop(1) + error
        } else {
            _errorInbox.value + error
        }
        _errorInbox.value = next
        true
    }

    override fun acknowledgeError(id: Long): Boolean = synchronized(this) {
        if (_errorInbox.value.none { it.id == id }) return false
        _errorInbox.value = _errorInbox.value.filterNot { it.id == id }
        true
    }

    private companion object {
        const val MAX_ERROR_INBOX = 8
    }
}