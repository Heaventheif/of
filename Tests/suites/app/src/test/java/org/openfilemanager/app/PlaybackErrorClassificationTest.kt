package org.openfilemanager.app

import androidx.media3.common.PlaybackException
import org.openfilemanager.app.media.MusicErrorKind
import org.openfilemanager.app.media.PlaybackErrorClassifier
import kotlin.test.Test
import kotlin.test.assertEquals

class PlaybackErrorClassificationTest {

    @Test
    fun `io errors map to missing and access`() {
        assertEquals(MusicErrorKind.FILE_MISSING, PlaybackErrorClassifier.kindOfError(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
        assertEquals(MusicErrorKind.ACCESS_DENIED, PlaybackErrorClassifier.kindOfError(PlaybackException.ERROR_CODE_IO_NO_PERMISSION))
    }

    @Test
    fun `parsing errors are unsupported`() {
        assertEquals(MusicErrorKind.UNSUPPORTED, PlaybackErrorClassifier.kindOfError(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED))
        assertEquals(MusicErrorKind.UNSUPPORTED, PlaybackErrorClassifier.kindOfError(PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED))
    }

    @Test
    fun `decoding errors are decode failed`() {
        assertEquals(MusicErrorKind.DECODE_FAILED, PlaybackErrorClassifier.kindOfError(PlaybackException.ERROR_CODE_DECODING_FAILED))
        assertEquals(MusicErrorKind.DECODE_FAILED, PlaybackErrorClassifier.kindOfError(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
        assertEquals(MusicErrorKind.DECODE_FAILED, PlaybackErrorClassifier.kindOfError(PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES))
        assertEquals(MusicErrorKind.DECODE_FAILED, PlaybackErrorClassifier.kindOfError(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))
    }

    @Test
    fun `audio track errors are init failed`() {
        assertEquals(MusicErrorKind.INIT_FAILED, PlaybackErrorClassifier.kindOfError(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED))
        assertEquals(MusicErrorKind.INIT_FAILED, PlaybackErrorClassifier.kindOfError(PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED))
    }

    @Test
    fun `unknown codes are unexpected`() {
        assertEquals(MusicErrorKind.UNEXPECTED, PlaybackErrorClassifier.kindOfError(-99999))
        assertEquals(MusicErrorKind.UNEXPECTED, PlaybackErrorClassifier.kindOfError(0))
    }
}
