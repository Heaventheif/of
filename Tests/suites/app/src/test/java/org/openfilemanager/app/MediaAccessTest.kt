package org.openfilemanager.app

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.openfilemanager.app.media.LibraryTab
import org.openfilemanager.app.media.MediaAccess
import org.openfilemanager.app.media.MediaAccessState
import org.openfilemanager.app.media.MediaKind
import org.openfilemanager.app.media.MediaLoadErrorKind
import org.openfilemanager.app.media.MediaPermission
import org.openfilemanager.app.media.MediaPermissionException

class MediaAccessTest {

    private fun state(
        kind: MediaKind,
        sdk: Int,
        full: Boolean,
        selected: Boolean = false,
        allFiles: Boolean = false
    ) = MediaAccess.stateFor(kind, sdk, full, selected, allFiles)

    @Test
    fun `images grant does not imply video or audio access`() {
        assertEquals(MediaAccessState.FULL, state(MediaKind.IMAGES, 34, full = true))
        assertEquals(MediaAccessState.DENIED, state(MediaKind.VIDEOS, 34, full = false))
        assertEquals(MediaAccessState.DENIED, state(MediaKind.AUDIO, 34, full = false))
    }

    @Test
    fun `audio grant is independent of images and video`() {
        assertEquals(MediaAccessState.FULL, state(MediaKind.AUDIO, 34, full = true))
        assertEquals(MediaAccessState.DENIED, state(MediaKind.IMAGES, 34, full = false))
        assertEquals(MediaAccessState.DENIED, state(MediaKind.VIDEOS, 34, full = false))
    }

    @Test
    fun `no grants means every kind is denied`() {
        for (kind in MediaKind.entries) {
            assertEquals(MediaAccessState.DENIED, state(kind, 34, full = false), "${kind.name} denied")
            assertEquals(MediaAccessState.DENIED, state(kind, 30, full = false), "${kind.name} denied pre-33")
        }
    }

    @Test
    fun `limited access is distinct from full access on Android 14`() {
        assertEquals(MediaAccessState.FULL, state(MediaKind.IMAGES, 34, full = true, selected = true))
        assertEquals(MediaAccessState.FULL, state(MediaKind.VIDEOS, 34, full = true, selected = true))
        assertEquals(MediaAccessState.LIMITED, state(MediaKind.IMAGES, 34, full = false, selected = true))
        assertEquals(MediaAccessState.LIMITED, state(MediaKind.IMAGES, 35, full = false, selected = true))
        assertEquals(MediaAccessState.DENIED, state(MediaKind.AUDIO, 34, full = false, selected = true))
        assertEquals(MediaAccessState.FULL, state(MediaKind.AUDIO, 34, full = true, selected = true))
        assertEquals(MediaAccessState.FULL, state(MediaKind.IMAGES, 33, full = true, selected = true))
        assertEquals(MediaAccessState.DENIED, state(MediaKind.IMAGES, 32, full = false, selected = true))
    }

    @Test
    fun `all-files access covers every kind`() {
        for (kind in MediaKind.entries) {
            assertEquals(MediaAccessState.FULL, state(kind, 34, full = false, allFiles = true))
        }
    }

    @Test
    fun `fresh reads reflect revocation and settings changes`() {
        assertEquals(MediaAccessState.FULL, state(MediaKind.IMAGES, 34, full = true))
        assertEquals(MediaAccessState.DENIED, state(MediaKind.IMAGES, 34, full = false))
        assertEquals(MediaAccessState.FULL, state(MediaKind.IMAGES, 34, full = true, selected = true))
        assertEquals(MediaAccessState.LIMITED, state(MediaKind.IMAGES, 34, full = false, selected = true))
        assertEquals(MediaAccessState.FULL, state(MediaKind.IMAGES, 34, full = true, selected = false))
    }

    @Test
    fun `permission requests cover only the denied kind`() {
        assertEquals(
            listOf(MediaPermission.READ_MEDIA_IMAGES, MediaPermission.READ_MEDIA_VISUAL_USER_SELECTED),
            MediaAccess.permissionsToRequest(MediaKind.IMAGES, MediaAccessState.DENIED, 34)
        )
        assertEquals(
            listOf(MediaPermission.READ_MEDIA_VIDEO, MediaPermission.READ_MEDIA_VISUAL_USER_SELECTED),
            MediaAccess.permissionsToRequest(MediaKind.VIDEOS, MediaAccessState.DENIED, 35)
        )
        assertEquals(
            listOf(MediaPermission.READ_MEDIA_AUDIO),
            MediaAccess.permissionsToRequest(MediaKind.AUDIO, MediaAccessState.DENIED, 34),
            "audio never requests the visual-selected permission"
        )
        assertEquals(
            listOf(MediaPermission.READ_MEDIA_IMAGES),
            MediaAccess.permissionsToRequest(MediaKind.IMAGES, MediaAccessState.DENIED, 33)
        )
        assertEquals(
            listOf(MediaPermission.READ_EXTERNAL_STORAGE),
            MediaAccess.permissionsToRequest(MediaKind.VIDEOS, MediaAccessState.DENIED, 32)
        )
        assertTrue(MediaAccess.permissionsToRequest(MediaKind.IMAGES, MediaAccessState.FULL, 34).isEmpty())
        assertTrue(MediaAccess.permissionsToRequest(MediaKind.IMAGES, MediaAccessState.LIMITED, 34).isEmpty())
        assertTrue(MediaAccess.permissionsToRequest(MediaKind.AUDIO, MediaAccessState.LIMITED, 34).isEmpty())
    }

    @Test
    fun `tab mapping covers media tabs only`() {
        assertEquals(MediaKind.IMAGES, MediaAccess.kindForTab(LibraryTab.IMAGES))
        assertEquals(MediaKind.VIDEOS, MediaAccess.kindForTab(LibraryTab.VIDEOS))
        assertEquals(MediaKind.AUDIO, MediaAccess.kindForTab(LibraryTab.AUDIO))
        assertEquals(null, MediaAccess.kindForTab(LibraryTab.DOCUMENTS))
        assertEquals(null, MediaAccess.kindForTab(LibraryTab.APK))
        assertEquals(null, MediaAccess.kindForTab(LibraryTab.NEW))
    }

    @Test
    fun `failure classification separates permission, security and query errors`() {
        assertEquals(
            MediaLoadErrorKind.PERMISSION_DENIED,
            MediaAccess.classifyFailure(MediaPermissionException(MediaKind.IMAGES, "not granted"))
        )
        assertEquals(
            MediaLoadErrorKind.PERMISSION_DENIED,
            MediaAccess.classifyFailure(SecurityException("permission denied"))
        )
        assertEquals(
            MediaLoadErrorKind.QUERY_FAILED,
            MediaAccess.classifyFailure(IOException("media query returned no cursor"))
        )
        assertEquals(
            MediaLoadErrorKind.QUERY_FAILED,
            MediaAccess.classifyFailure(IllegalStateException("provider dead"))
        )
    }
}
