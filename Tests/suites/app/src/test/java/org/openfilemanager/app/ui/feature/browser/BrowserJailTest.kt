package org.openfilemanager.app.ui.feature.browser

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * JVM tests for the pure jail-root / breadcrumb-termination decisions that
 * keep the browser from ascending out of the incoming staging sandbox.
 */
class BrowserJailTest {

    private val cache = File("/data/user/0/org.openfilemanager.app/cache")
    private val staging = File(cache, "incoming")
    private val batch = File(staging, "a1b2c3d4")
    private val deep = File(batch, "unzipped")
    private val storage = File("/storage/emulated/0")
    private val download = File(storage, "Download")

    @Test
    fun `dirs inside the staging sandbox are jailed to the staging root`() {
        assertSame(staging, BrowserJail.jailRootOf(deep, staging))
        assertSame(staging, BrowserJail.jailRootOf(batch, staging))
        assertSame(staging, BrowserJail.jailRootOf(staging, staging))
    }

    @Test
    fun `dirs outside the staging sandbox and prefix traps are never jailed`() {
        assertNull(BrowserJail.jailRootOf(storage, staging))
        assertNull(BrowserJail.jailRootOf(download, staging))
        assertNull(BrowserJail.jailRootOf(cache, staging), "cacheDir itself is the parent of the jail, not inside it")
        assertNull(BrowserJail.jailRootOf(File("/data/user/0/org.openfilemanager.app/cache/incoming_evil"), staging),
            "a sibling dir that merely starts with the staging name must not be jailed")
        assertNull(BrowserJail.jailRootOf(download, null), "jailing is disabled without a staging root")
    }

    @Test
    fun `ascent is blocked at the jail root, storage roots and the default root`() {
        assertTrue(BrowserJail.blocksAscent(batch, storageRoots = emptyList(), defaultRoot = storage, jail = staging))
        assertTrue(BrowserJail.blocksAscent(storage, storageRoots = emptyList(), defaultRoot = storage, jail = null))
        val sd = File("/storage/0000-0000")
        assertTrue(BrowserJail.blocksAscent(sd, storageRoots = listOf(storage, sd), defaultRoot = storage, jail = null))
        assertFalse(BrowserJail.blocksAscent(deep, storageRoots = emptyList(), defaultRoot = storage, jail = staging),
            "a dir inside the jail can still ascend within the jail")
        assertFalse(BrowserJail.blocksAscent(download, storageRoots = emptyList(), defaultRoot = storage, jail = null))
    }

    @Test
    fun `dirCrumbs terminates at the jail root for staging dirs`() {
        val crumbs = dirCrumbs(deep, staging, "incoming", open = {})
        assertEquals(listOf("incoming", batch.name, deep.name), crumbs.map { it.label })
    }

    @Test
    fun `dirCrumbs keeps the storage-root chain for regular dirs`() {
        val crumbs = dirCrumbs(download, storage, "Internal", open = {})
        assertEquals(listOf("Internal", "Download"), crumbs.map { it.label })
    }

    @Test
    fun `dirCrumbs terminates cleanly when the dir is not under the root`() {
        val crumbs = dirCrumbs(batch, storage, "Internal", open = {})
        assertEquals(listOf(batch.name), crumbs.map { it.label },
            "no fallback chain walking up to the filesystem root")
    }

    @Test
    fun `dirCrumbs shows a single root crumb at the root itself`() {
        val crumbs = dirCrumbs(storage, storage, "Internal", open = {})
        assertEquals(listOf("Internal"), crumbs.map { it.label })
    }
}
