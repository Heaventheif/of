package org.openfilemanager.app.ui.feature.browser

import java.io.File

/**
 * Pure jail-root decisions for the file browser. The jail root is the highest
 * directory the browser may display when it is pointed at a location outside
 * the regular storage roots (today: the incoming-share staging dir under
 * cacheDir/incoming). [navigateUp] and the breadcrumb chain must never ascend
 * above it into app-private directories.
 */
internal object BrowserJail {

    /** True when [dir] is [root] itself or a descendant of it. */
    fun isWithin(dir: File, root: File): Boolean =
        dir == root || dir.absolutePath.startsWith(root.absolutePath + File.separator)

    /**
     * The jail root that applies while browsing [dir], or null when the
     * location is unrestricted. [stagingRoot] is the incoming staging dir
     * (cacheDir/incoming); null disables jailing entirely.
     */
    fun jailRootOf(dir: File, stagingRoot: File?): File? {
        val root = stagingRoot ?: return null
        return if (isWithin(dir, root)) root else null
    }

    /**
     * True when the browser must stop ascending at [dir]: it is the jail root
     * itself, a known storage root, or the default storage root. A dir
     * DIRECTLY under the jail root (an incoming-import batch dir) also blocks
     * ascent: its parent would be the staging root itself, whose listing
     * exposes every other import batch.
     */
    fun blocksAscent(dir: File, storageRoots: List<File>, defaultRoot: File, jail: File?): Boolean =
        jail == dir || dir == defaultRoot || storageRoots.any { it == dir } ||
            (jail != null && dir.parentFile == jail)
}
