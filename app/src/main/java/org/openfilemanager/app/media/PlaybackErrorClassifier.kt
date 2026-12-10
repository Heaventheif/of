package org.openfilemanager.app.media

import androidx.media3.common.PlaybackException

/**
 * Pure mapping from ExoPlayer error codes to [MusicErrorKind]
 * (extracted from MusicPlaybackService; unit-testable).
 */
object PlaybackErrorClassifier {
    fun kindOfError(errorCode: Int): MusicErrorKind = when (errorCode) {
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> MusicErrorKind.FILE_MISSING
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> MusicErrorKind.ACCESS_DENIED
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> MusicErrorKind.UNSUPPORTED
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> MusicErrorKind.DECODE_FAILED
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED -> MusicErrorKind.INIT_FAILED
        else -> MusicErrorKind.UNEXPECTED
    }
}
