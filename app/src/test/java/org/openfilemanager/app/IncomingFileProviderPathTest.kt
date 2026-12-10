package org.openfilemanager.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.openfilemanager.app.platform.IncomingFiles

/**
 * Pure-JVM reproduction of FileProvider's root matching. FileProvider
 * (SimplePathStrategy) picks the most-specific root whose file-system path is
 * a string PREFIX of the target, then strips one more character (assumed to be
 * the separator) when building the URI, and reattaches it when resolving.
 *
 * That behavior is why the staging root must be a complete directory
 * ("incoming/"): with the old `incoming_` prefix, the first character of the
 * staged directory name was silently swallowed, producing URIs that resolve
 * to nonexistent files (FileNotFoundException).
 */
class IncomingFileProviderPathTest {

    /** Simplified SimplePathStrategy: root = (name, absolute path). */
    private class Roots(pairs: List<Pair<String, String>>) {
        private val all = pairs

        fun uriFor(path: String): String {
            val mostSpecific = all.filter { path.startsWith(it.second) }
                .maxByOrNull { it.second.length }
            requireNotNull(mostSpecific) { "Failed to find configured root that contains $path" }
            var rootPath = mostSpecific.second
            if (rootPath.endsWith("/")) rootPath = rootPath.dropLast(1)
            // +1 skips the separator after the root — this is the trap.
            return "${mostSpecific.first}/${path.substring(rootPath.length + 1)}"
        }

        fun fileFor(authorityPath: String): String {
            val sep = authorityPath.indexOf('/')
            val name = authorityPath.substring(0, sep)
            val rest = authorityPath.substring(sep + 1)
            val rootPath = all.firstOrNull { it.first == name }?.second
            requireNotNull(rootPath) { "Unable to find configured root for $authorityPath" }
            return rootPath + "/" + rest
        }
    }

    @Test
    fun `staged files round-trip exactly under the incoming directory`() {
        val cacheDir = "/data/user/0/org.openfilemanager.app/cache"
        val strategy = Roots(
            listOf(
                "incoming" to "$cacheDir/${IncomingFiles.STAGING_DIR}",
                "zip_view" to "$cacheDir/zip_view",
                "app_files" to "/data/user/0/org.openfilemanager.app/files/share",
                "shared_storage" to "/storage/emulated/0",
                "removable_storage" to "/storage",
            )
        )
        val staged = "$cacheDir/${IncomingFiles.STAGING_DIR}/a1b2c3d4/report final.pdf"
        val uriPath = strategy.uriFor(staged)
        assertEquals("incoming/a1b2c3d4/report final.pdf", uriPath)
        assertEquals(staged, strategy.fileFor(uriPath))
    }

    @Test
    fun `old prefix layout demonstrably corrupted the uri - documents the bug`() {
        val cacheDir = "/data/user/0/org.openfilemanager.app/cache"
        val strategy = Roots(listOf("incoming" to "$cacheDir/incoming_"))
        val staged = "$cacheDir/incoming_a1b2c3d4/report.pdf"
        // FileProvider matched the prefix and ate the first UUID character.
        assertEquals("incoming/1b2c3d4/report.pdf", strategy.uriFor(staged))
    }

    @Test
    fun `staging dir constant matches the manifest declaration`() {
        // The XML test in ManifestAgreementTest asserts path == "incoming/";
        // this ties the two sides together at the code level.
        assertEquals("incoming", IncomingFiles.STAGING_DIR)
        assertTrue(!IncomingFiles.STAGING_DIR.endsWith("/") && !IncomingFiles.STAGING_DIR.endsWith("_"))
    }

    @Test
    fun `unrelated cache paths do not match the incoming root`() {
        val cacheDir = "/data/user/0/org.openfilemanager.app/cache"
        val strategy = Roots(
            listOf(
                "incoming" to "$cacheDir/${IncomingFiles.STAGING_DIR}",
                "zip_view" to "$cacheDir/zip_view",
            )
        )
        assertEquals("zip_view/entry.txt", strategy.uriFor("$cacheDir/zip_view/entry.txt"))
        assertFailsWith<IllegalArgumentException> {
            strategy.uriFor("$cacheDir/something_else/entry.txt")
        }
    }
}
