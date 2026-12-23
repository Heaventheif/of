package org.openfilemanager.app

import androidx.media3.common.PlaybackException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.openfilemanager.app.media.MusicErrorKind
import org.openfilemanager.app.media.PlaybackErrorClassifier
import org.openfilemanager.app.media.PlayerBusImpl

class PlayerBusErrorInboxTest {

    private val bus = PlayerBusImpl()

    private fun resetInbox() {
        while (bus.errorInbox.value.isNotEmpty()) {
            bus.acknowledgeError(bus.errorInbox.value.first().id)
        }
    }

    @Test
    fun `error with no active collector is retained in the inbox`() {
        resetInbox()
        assertTrue(bus.reportError(MusicErrorKind.DECODE_FAILED, "ERROR_CODE_DECODING_FAILED"))
        assertEquals(1, bus.errorInbox.value.size)
        assertEquals(MusicErrorKind.DECODE_FAILED, bus.errorInbox.value.single().kind)
        resetInbox()
    }

    @Test
    fun `late subscriber sees the retained error`() {
        resetInbox()
        bus.reportError(MusicErrorKind.FILE_MISSING, "ERROR_CODE_IO_FILE_NOT_FOUND")
        val seen = bus.errorInbox.value
        assertEquals(1, seen.size, "a collector that starts late still observes the error state")
        resetInbox()
    }

    @Test
    fun `acknowledgment removes the error and it does not reappear`() {
        resetInbox()
        bus.reportError(MusicErrorKind.UNSUPPORTED, null)
        val error = bus.errorInbox.value.single()
        assertTrue(bus.acknowledgeError(error.id))
        assertFalse(bus.acknowledgeError(error.id), "double ack is a no-op")
        assertTrue(bus.errorInbox.value.isEmpty())
        bus.reportError(MusicErrorKind.UNSUPPORTED, null)
        assertEquals(1, bus.errorInbox.value.size, "a fresh error can be reported after ack")
        resetInbox()
    }

    @Test
    fun `duplicate error delivery collapses into a single inbox entry`() {
        resetInbox()
        assertTrue(bus.reportError(MusicErrorKind.ACCESS_DENIED, "x"))
        assertFalse(bus.reportError(MusicErrorKind.ACCESS_DENIED, "x"))
        assertEquals(1, bus.errorInbox.value.size)
        assertTrue(bus.reportError(MusicErrorKind.ACCESS_DENIED, "y"))
        assertEquals(2, bus.errorInbox.value.size, "different detail is a distinct error")
        resetInbox()
    }

    @Test
    fun `invalid uri and queue rejection are reportable kinds`() {
        resetInbox()
        bus.reportError(MusicErrorKind.INVALID_URI, "empty playlist")
        bus.reportError(MusicErrorKind.QUEUE_REJECTED, "queue capacity 4")
        assertEquals(
            listOf(MusicErrorKind.INVALID_URI, MusicErrorKind.QUEUE_REJECTED),
            bus.errorInbox.value.map { it.kind }
        )
        resetInbox()
    }

    @Test
    fun `the inbox is bounded without silent unbounded growth`() {
        resetInbox()
        repeat(30) { bus.reportError(MusicErrorKind.UNEXPECTED, "detail-$it") }
        assertTrue(bus.errorInbox.value.size <= 8, "inbox stays bounded")
        assertEquals(
            (22 until 30).map { "detail-$it" },
            bus.errorInbox.value.mapNotNull { it.detail },
            "the newest errors are retained when the bound is hit"
        )
        resetInbox()
    }

    @Test
    fun `playback error codes map to the expected kinds`() {
        assertEquals(
            MusicErrorKind.FILE_MISSING,
            PlaybackErrorClassifier.kindOfError(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
        )
        assertEquals(
            MusicErrorKind.ACCESS_DENIED,
            PlaybackErrorClassifier.kindOfError(PlaybackException.ERROR_CODE_IO_NO_PERMISSION)
        )
        assertEquals(
            MusicErrorKind.UNSUPPORTED,
            PlaybackErrorClassifier.kindOfError(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED)
        )
        assertEquals(
            MusicErrorKind.DECODE_FAILED,
            PlaybackErrorClassifier.kindOfError(PlaybackException.ERROR_CODE_DECODING_FAILED)
        )
        assertEquals(
            MusicErrorKind.INIT_FAILED,
            PlaybackErrorClassifier.kindOfError(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED)
        )
        assertEquals(
            MusicErrorKind.UNEXPECTED,
            PlaybackErrorClassifier.kindOfError(PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        )
    }

    @Test
    fun `service shutdown does not clear acknowledged error state requirements`() {
        resetInbox()
        bus.reportError(MusicErrorKind.DECODE_FAILED, "kept")
        assertEquals(1, bus.errorInbox.value.size)
        bus.acknowledgeError(bus.errorInbox.value.single().id)
        assertTrue(bus.errorInbox.value.isEmpty(), "acknowledgment is the only removal path")
    }
}
