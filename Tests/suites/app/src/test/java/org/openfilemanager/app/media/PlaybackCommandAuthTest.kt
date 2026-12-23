package org.openfilemanager.app.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Security boundary of the exported playback service: custom command
 * intents (START/TOGGLE/SEEK/...) are internal-only. Started services get
 * no caller identity, so the per-process token checked by
 * [isCommandAuthorized] is the only thing standing between any installed
 * app and privileged playback control or playlist injection.
 */
class PlaybackCommandAuthTest {

    private val expected = "0123456789abcdef0123456789abcdef"

    @Test
    fun `an unauthenticated command is refused`() {
        assertFalse(isCommandAuthorized(null, expected), "missing token")
        assertFalse(isCommandAuthorized("", expected), "blank token")
    }

    @Test
    fun `a wrong token is refused`() {
        assertFalse(isCommandAuthorized("wrong-token", expected))
        assertFalse(isCommandAuthorized(expected + "00", expected), "trailing bytes must not pass")
        assertFalse(isCommandAuthorityLengthForgery())
    }

    /** Different-length forgeries must fail (the compare is length-safe). */
    private fun isCommandAuthorityLengthForgery(): Boolean =
        isCommandAuthorized(expected.substring(1), expected)

    @Test
    fun `the correct token is accepted`() {
        assertTrue(isCommandAuthorized(expected, expected))
    }

    @Test
    fun `token forgeries never equal the expected token`() {
        // The same comparison the gate uses, exercised against the realistic
        // token shape (64 hex chars), including prefix forgery attempts.
        val token = "a".repeat(64)
        assertTrue(isCommandAuthorized(token, token))
        assertFalse(isCommandAuthorized("a".repeat(63), token))
        assertFalse(isCommandAuthorized("a".repeat(65), token))
        assertFalse(isCommandAuthorized(token.drop(1), token))
    }

    @Test
    fun `every command the service executes is a gated custom action`() {
        val actions = setOf(
            MusicPlaybackService.ACTION_START,
            MusicPlaybackService.ACTION_TOGGLE,
            MusicPlaybackService.ACTION_NEXT,
            MusicPlaybackService.ACTION_PREV,
            MusicPlaybackService.ACTION_STOP,
            MusicPlaybackService.ACTION_TOGGLE_SHUFFLE,
            MusicPlaybackService.ACTION_CYCLE_REPEAT,
            MusicPlaybackService.ACTION_SEEK,
            MusicPlaybackService.ACTION_SYNC,
        )
        assertEquals(actions, MusicPlaybackService.CUSTOM_ACTIONS, "the gate must cover every command action")
    }

    @Test
    fun `platform actions are never treated as internal commands`() {
        // These must reach media3 untouched; gating them would break
        // media-button resumption and controller binding.
        assertFalse(android.content.Intent.ACTION_MEDIA_BUTTON in MusicPlaybackService.CUSTOM_ACTIONS)
        assertFalse(android.content.Intent.ACTION_VIEW in MusicPlaybackService.CUSTOM_ACTIONS)
        assertFalse(MusicPlaybackService.ACTION_START.substring(0, 10) + "X" in MusicPlaybackService.CUSTOM_ACTIONS)
    }

    @Test
    fun `playlist entries are restricted to local and provider URIs`() {
        assertTrue(isPlayableUri("/storage/emulated/0/Music/a.mp3"), "absolute local path")
        assertTrue(isPlayableUri("content://media/external/audio/media/42"), "MediaStore item")
        assertTrue(isPlayableUri("file:///storage/emulated/0/a.mp3"), "explicit file URI")
    }

    @Test
    fun `remote and exotic schemes are rejected`() {
        // The app has no INTERNET permission and never produced these
        // shapes; rejecting them keeps an attacker-supplied playlist from
        // pointing the player anywhere but local content.
        assertFalse(isPlayableUri("http://example.com/a.mp3"))
        assertFalse(isPlayableUri("https://example.com/a.mp3"))
        assertFalse(isPlayableUri("rtsp://example.com/stream"))
        assertFalse(isPlayableUri("javascript:alert(1)"))
        assertFalse(isPlayableUri("market://details?id=x"))
        assertFalse(isPlayableUri(""))
    }

    @Test
    fun `prefix forgeries of playable schemes are rejected`() {
        assertTrue(isPlayableUri("content://x"), "provider URIs stay provider URIs")
        assertFalse(isPlayableUri("content:/single-slash"), "must be a proper content URI")
        assertFalse(isPlayableUri("httpcontent://x"), "scheme prefix must be exact")
        assertFalse(isPlayableUri("Content://x"), "scheme matching is case-sensitive")
        assertFalse(isPlayableUri(" content://x"), "leading whitespace must not pass")
    }

    @Test
    fun `the token accessor is stable within the process`() {
        // MusicPlaybackLauncher must be able to attach the same token the
        // service will check on every call, not a fresh one per access.
        assertEquals(MusicPlaybackService.commandAuthToken(), MusicPlaybackService.commandAuthToken())
        assertNotEquals("", MusicPlaybackService.commandAuthToken())
        assertTrue(MusicPlaybackService.commandAuthToken().length >= 32, "token must be unguessable")
    }
}
