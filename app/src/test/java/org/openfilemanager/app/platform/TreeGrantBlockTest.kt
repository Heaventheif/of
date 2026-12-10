package org.openfilemanager.app.platform

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pure-function tests for the OPEN_DOCUMENT_TREE block flag: whole-storage
 * tree grants must be impossible on storage roots, Download and Android
 * directly under a root, while ordinary folders stay grantable.
 */
class TreeGrantBlockTest {

    private val roots = setOf(
        "/storage/emulated/0",
        "/storage/1A2B-3C4D",
    )

    @Test
    fun `storage roots themselves block tree grants`() {
        assertTrue(blocksTreeGrant("/storage/emulated/0", roots))
        assertTrue(blocksTreeGrant("/storage/1A2B-3C4D", roots))
    }

    @Test
    fun `download and android directly under a root block tree grants`() {
        assertTrue(blocksTreeGrant("/storage/emulated/0/Download", roots))
        assertTrue(blocksTreeGrant("/storage/emulated/0/Android", roots))
        assertTrue(blocksTreeGrant("/storage/1A2B-3C4D/Download", roots))
    }

    @Test
    fun `matching is case-insensitive like the underlying filesystems`() {
        assertTrue(blocksTreeGrant("/storage/emulated/0/download", roots))
        assertTrue(blocksTreeGrant("/storage/emulated/0/ANDROID", roots))
    }

    @Test
    fun `ordinary folders under a root stay grantable`() {
        assertFalse(blocksTreeGrant("/storage/emulated/0/Documents", roots))
        assertFalse(blocksTreeGrant("/storage/emulated/0/DCIM", roots))
        assertFalse(blocksTreeGrant("/storage/emulated/0/Music", roots))
    }

    @Test
    fun `same names deeper in the tree stay grantable`() {
        assertFalse(blocksTreeGrant("/storage/emulated/0/My Stuff/Download", roots))
        assertFalse(blocksTreeGrant("/storage/emulated/0/Backup/Android", roots))
        assertFalse(blocksTreeGrant("/storage/emulated/0/a/b/Android/data", roots))
    }

    @Test
    fun `paths outside any root never match`() {
        assertFalse(blocksTreeGrant("/data/data/other/app/Download", emptySet()))
        assertFalse(blocksTreeGrant("/sdcard/Android", emptySet()))
        assertFalse(blocksTreeGrant("/random/root/Android", roots))
    }
}
