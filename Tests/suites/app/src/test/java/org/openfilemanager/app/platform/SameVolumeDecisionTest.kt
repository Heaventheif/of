package org.openfilemanager.app.platform

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Item 11c: sameVolume() now uses lstat (symlinks judged on the LINK's
 * device, not the target's). The lstat call itself (android.system.Os) is
 * not JVM-testable, so the device comparison decision is extracted into the
 * pure [StorageRepository.sameVolumeByDevice] helper, tested here.
 */
class SameVolumeDecisionTest {

    @Test
    fun `identical devices are same volume`() {
        assertTrue(StorageRepository.sameVolumeByDevice(2_049L, 2_049L))
    }

    @Test
    fun `different devices are not same volume`() {
        assertFalse(StorageRepository.sameVolumeByDevice(2_049L, 8L))
    }

    @Test
    fun `an unreadable path (null device) is never same volume`() {
        // Mirrors the old behavior: any stat failure -> false (fail safe,
        // i.e. fall back to copy-style move rather than rename()).
        assertFalse(StorageRepository.sameVolumeByDevice(null, 2_049L))
        assertFalse(StorageRepository.sameVolumeByDevice(2_049L, null))
        assertFalse(StorageRepository.sameVolumeByDevice(null, null))
    }
}
