package org.openfilemanager.app.media

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The exported media service must hand its session only to the app itself,
 * the system (SystemUI/media-button routing), and known controller packages.
 * Any other installed app — which can freely bind to an exported
 * MediaSessionService — must get nothing.
 */
class MediaControllerGateTest {

    private val own = "org.openfilemanager.app"

    @Test
    fun `own package is always allowed`() {
        assertTrue(isTrustedMediaController(own, 10150, own))
    }

    @Test
    fun `system uid is allowed with any package name`() {
        assertTrue(isTrustedMediaController("com.android.systemui", android.os.Process.SYSTEM_UID, own))
        assertTrue(isTrustedMediaController(null, android.os.Process.SYSTEM_UID, own))
        assertTrue(isTrustedMediaController("anything", android.os.Process.SYSTEM_UID, own))
    }

    @Test
    fun `known external controllers are allowed`() {
        assertTrue(isTrustedMediaController("com.google.android.projection.gearhead", 10155, own), "Android Auto")
        assertTrue(isTrustedMediaController("com.google.android.googlequicksearchbox", 10156, own), "Assistant")
        assertTrue(isTrustedMediaController("com.android.car.media", 10157, own), "Automotive media")
    }

    @Test
    fun `unknown packages are refused`() {
        assertFalse(isTrustedMediaController("com.example.evilplayer", 10158, own))
        assertFalse(isTrustedMediaController("org.openfilemanager.app.fake", 10159, own), "prefix must not pass")
    }

    @Test
    fun `missing or blank identifiers are refused`() {
        assertFalse(isTrustedMediaController(null, 10160, own))
        assertFalse(isTrustedMediaController("", 10160, own))
        assertFalse(isTrustedMediaController("com.example.evil", 10161, null))
    }

    @Test
    fun `own package is matched exactly`() {
        assertFalse(isTrustedMediaController("$own.evil", 10162, own))
        assertFalse(isTrustedMediaController(own.uppercase(), 10163, own))
    }
}
