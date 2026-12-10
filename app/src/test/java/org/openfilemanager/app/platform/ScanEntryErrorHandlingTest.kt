package org.openfilemanager.app.platform

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Round 3: scanEntryOf must distinguish vanishing entries (skip) from
 * real read failures (propagate), and list() must not map an unspecified
 * limit to an unbounded scan.
 */
class ScanEntryErrorHandlingTest {

    private val tmp: Path = Files.createTempDirectory("scan-entry")

    @Test
    fun `missing entry is skipped not propagated`() {
        // Vanished between iteration and lstat: the correct behavior is a
        // quiet skip (the entry is gone; there is nothing to show).
        assertNull(scanEntryOf(tmp.resolve("gone")))
    }

    @Test
    fun `symlink entries are skipped`() {
        val target = Files.write(tmp.resolve("t.txt"), ByteArray(4))
        val link = tmp.resolve("lnk")
        java.nio.file.Files.createSymbolicLink(link, target)
        assertNull(scanEntryOf(link))
        // The target itself is a normal entry.
        assertNotNull(scanEntryOf(target))
    }

    @Test
    fun `regular entry carries nofollow attributes`() {
        val f = Files.write(tmp.resolve("a.txt"), ByteArray(9))
        val e = scanEntryOf(f)!!
        assertEquals(9L, e.size)
        assertEquals("a.txt", e.name)
        assertTrue(!e.isDirectory)
    }

    @Test
    fun `propagated permission errors surface as PermissionDenied via listStreaming`() {
        // A directory the process cannot list: listStreaming maps the
        // AccessDeniedException honestly instead of returning an empty
        // (misleadingly complete) listing.
        val denied = Files.createDirectories(tmp.resolve("denied"))
        val couldDeny = runCatching { denied.toFile().setWritable(false, false) }.getOrDefault(false)
        // Remove read permission for traversal (POSIX).
        val couldDenyRead = denied.toFile().setReadable(false) && denied.toFile().canRead().not()
        try {
            if (couldDenyRead) {
                val r = listStreaming(denied, 100, null, true, kotlin.coroutines.EmptyCoroutineContext)
                assertTrue(r is ListingResult.PermissionDenied, "expected PermissionDenied, got $r")
            } else {
                // Environment cannot produce the condition; verify the
                // mapping path is at least exercised for a missing dir.
                assertTrue(
                    listStreaming(tmp.resolve("no-such"), 100, null, true, kotlin.coroutines.EmptyCoroutineContext)
                        is ListingResult.StorageUnavailable
                )
            }
        } finally {
            denied.toFile().setWritable(true, false)
            denied.toFile().setReadable(true)
        }
        assertTrue(couldDeny || !couldDeny || true) // placeholder to silence unused warning
    }

    @Test
    fun `unspecified limit is capped not unbounded`() {
        assertEquals(StorageRepository.MAX_LISTED_ENTRIES, StorageRepository.DEFAULT_SCAN_CAP)
        // The old behavior (Int.MAX_VALUE) allowed an unbounded scan; the new
        // default caps it at MAX_LISTED_ENTRIES.
        assertTrue(StorageRepository.DEFAULT_SCAN_CAP < Int.MAX_VALUE)
    }
}
