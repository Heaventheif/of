package org.openfilemanager.app.media
import java.io.IOException

enum class MediaKind { IMAGES, VIDEOS, AUDIO }

enum class MediaAccessState { FULL, LIMITED, DENIED }

enum class MediaPermission {
    READ_MEDIA_IMAGES,
    READ_MEDIA_VIDEO,
    READ_MEDIA_AUDIO,
    READ_MEDIA_VISUAL_USER_SELECTED,
    READ_EXTERNAL_STORAGE
}

enum class MediaLoadErrorKind { PERMISSION_DENIED, QUERY_FAILED }

class MediaPermissionException(val kind: MediaKind, message: String) : IOException(message)

object MediaAccess {

    fun kindForTab(tab: LibraryTab): MediaKind? = when (tab) {
        LibraryTab.IMAGES -> MediaKind.IMAGES
        LibraryTab.VIDEOS -> MediaKind.VIDEOS
        LibraryTab.AUDIO -> MediaKind.AUDIO
        else -> null
    }

    fun stateFor(
        kind: MediaKind,
        sdkInt: Int,
        fullPermissionGranted: Boolean,
        visualUserSelectedGranted: Boolean = false,
        allFilesAccess: Boolean = false
    ): MediaAccessState {
        if (allFilesAccess) return MediaAccessState.FULL
        if (sdkInt < 33) {
            return if (fullPermissionGranted) MediaAccessState.FULL else MediaAccessState.DENIED
        }
        if (sdkInt == 33) {
            return if (fullPermissionGranted) MediaAccessState.FULL else MediaAccessState.DENIED
        }
        val selectedApplies = kind != MediaKind.AUDIO && visualUserSelectedGranted
        return when {
            fullPermissionGranted -> MediaAccessState.FULL
            selectedApplies -> MediaAccessState.LIMITED
            else -> MediaAccessState.DENIED
        }
    }

    fun permissionsToRequest(kind: MediaKind, state: MediaAccessState, sdkInt: Int): List<MediaPermission> {
        if (state != MediaAccessState.DENIED) return emptyList()
        if (sdkInt < 33) return listOf(MediaPermission.READ_EXTERNAL_STORAGE)
        val own = when (kind) {
            MediaKind.IMAGES -> MediaPermission.READ_MEDIA_IMAGES
            MediaKind.VIDEOS -> MediaPermission.READ_MEDIA_VIDEO
            MediaKind.AUDIO -> MediaPermission.READ_MEDIA_AUDIO
        }
        return if (sdkInt >= 34 && kind != MediaKind.AUDIO) {
            listOf(own, MediaPermission.READ_MEDIA_VISUAL_USER_SELECTED)
        } else {
            listOf(own)
        }
    }

    fun classifyFailure(error: Throwable): MediaLoadErrorKind = when (error) {
        is MediaPermissionException -> MediaLoadErrorKind.PERMISSION_DENIED
        is SecurityException -> MediaLoadErrorKind.PERMISSION_DENIED
        else -> MediaLoadErrorKind.QUERY_FAILED
    }
}
