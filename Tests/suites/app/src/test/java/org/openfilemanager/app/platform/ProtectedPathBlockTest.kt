package org.openfilemanager.app.platform

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The Android/data|obb protection must be case-insensitive (FUSE paths on
 * Android storage are case-insensitive) and narrowed to the real directories
 * directly under a storage root — user folders with the same name deeper in
 * the tree are ordinary content.
 */
class ProtectedPathBlockTest {

    private val roots = listOf("/storage/emulated/0", "/storage/1A2B-3C4D")

    @Test
    fun `android data and obb directly under a root are protected`() {
        assertTrue(isProtectedAndroidDir("/storage/emulated/0/Android/data", roots))
        assertTrue(isProtectedAndroidDir("/storage/emulated/0/Android/data/org.example", roots))
        assertTrue(isProtectedAndroidDir("/storage/emulated/0/Android/obb/org.example/x", roots))
        assertTrue(isProtectedAndroidDir("/storage/1A2B-3C4D/Android/data", roots))
    }

    @Test
    fun `case variants are protected - lowercase android data is refused`() {
        assertTrue(isProtectedAndroidDir("/storage/emulated/0/android/data/org.example", roots), "android/data")
        assertTrue(isProtectedAndroidDir("/storage/emulated/0/Android/Data/org.example", roots), "Android/Data")
        assertTrue(isProtectedAndroidDir("/storage/emulated/0/ANDROID/OBB/org.example", roots), "ANDROID/OBB")
        assertTrue(isProtectedAndroidDir("/storage/emulated/0/Android/Obb/org.example", roots), "Android/Obb")
        assertTrue(isProtectedAndroidDir("/storage/emulated/0/Android/OBB/", roots), "trailing separator")
    }

    @Test
    fun `lowercase android folder delete and rename is refused`() {
        assertTrue(touchesProtectedPath("/storage/emulated/0/android", roots), "delete/rename of .../android")
        assertTrue(touchesProtectedPath("/storage/emulated/0/ANDROID", roots), "delete/rename of .../ANDROID")
        assertTrue(touchesProtectedPath("/storage/emulated/0/Android/data", roots), "delete/rename of data itself")
        assertTrue(touchesProtectedPath("/storage/emulated/0", roots), "delete/rename of the root itself")
    }

    @Test
    fun `user folders named android data deeper in the tree are NOT blocked`() {
        assertFalse(isProtectedAndroidDir("/storage/emulated/0/Backup/Android/data/x", roots), "Backup/Android/data")
        assertFalse(isProtectedAndroidDir("/storage/emulated/0/docs/Androidsdata", roots), "no separator")
        assertFalse(isProtectedAndroidDir("/storage/emulated/0/MyAndroid/data/x", roots), "prefix must not match")
    }

    @Test
    fun `unrelated android paths are not protected`() {
        assertFalse(isProtectedAndroidDir("/storage/emulated/0/Android/media/org.example", roots))
        assertFalse(isProtectedAndroidDir("/storage/emulated/0/Android", roots), "the Android folder itself is listed")
        assertFalse(isProtectedAndroidDir("/storage/emulated/0/Documents", roots))
    }

    @Test
    fun `protected rule only applies under known roots`() {
        assertFalse(isProtectedAndroidDir("/other/root/Android/data/x", roots), "unknown root")
        assertFalse(isProtectedAndroidDir("/storage/emulated/0/Android/data/x", emptyList()), "no roots known")
        assertFalse(touchesProtectedPath("/data/data/other/Android", roots))
    }

    @Test
    fun `delete of a tree containing a protected directory is refused at every level`() {
        // The deleteDocument rule re-checks on every recursion step; the
        // predicate used there must catch protected dirs and their ancestors.
        val rootPaths = roots
        val protectedChild = "/storage/emulated/0/UserDir/Android/data"
        // A deep user dir is not protected under the narrowed rule...
        assertFalse(isProtectedAndroidDir(protectedChild, rootPaths))
        // ...so the deep dir is deletable, but nothing that IS protected or
        // an ancestor of protected content may pass:
        assertTrue(isProtectedAndroidDir("/storage/emulated/0/Android/data/org.example/files", rootPaths))
        assertTrue(touchesProtectedPath("/storage/emulated/0/Android", rootPaths))
    }
}
