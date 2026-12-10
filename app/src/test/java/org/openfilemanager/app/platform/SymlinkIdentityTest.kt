package org.openfilemanager.app.platform

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * P0 (round 3): symbolic-link identity and deletion safety. These tests pin
 * the PURE helper contracts the provider now relies on — the old scheme
 * (canonicalize the leaf) is what made a symlink share its target's
 * identity and let SAF deletion act on the target.
 */
class SymlinkIdentityTest {

    private val tmp = Files.createTempDirectory("symlink-identity")

    @Test
    fun `deleting a symlink tree never touches the target tree`() {
        val targetDir = Files.createDirectories(tmp.resolve("target-dir"))
        Files.write(targetDir.resolve("keep.txt"), ByteArray(16))
        val targetFile = Files.write(tmp.resolve("target.bin"), ByteArray(64))
        val linkDir = tmp.resolve("links")
        Files.createDirectories(linkDir)
        val dirLink = linkDir.resolve("dir-link")
        val fileLink = linkDir.resolve("file-link")
        Files.createSymbolicLink(dirLink, targetDir)
        Files.createSymbolicLink(fileLink, targetFile)

        // Delete THROUGH the links' parent tree (the provider delete path).
        assertTrue(deleteTreeIterative(dirLink, listOf(tmp.toString()), 50_000))
        assertTrue(deleteTreeIterative(fileLink, listOf(tmp.toString()), 50_000))
        assertFalse(Files.exists(dirLink), "the dir link itself is gone")
        assertFalse(Files.exists(fileLink), "the file link itself is gone")
        // The targets survive intact.
        assertTrue(Files.exists(targetDir.resolve("keep.txt")), "target directory content must survive")
        assertTrue(Files.exists(targetFile), "target file must survive")
    }

    @Test
    fun `symlink identity is distinct from its target identity`() {
        // The provider's scheme: ID = canonical(parent) + raw leaf name.
        // A link at root/lnk and its target at root/deep/target must produce
        // DIFFERENT ids, and the link's id must NOT resolve to the target.
        val root = Files.createDirectories(tmp.resolve("r"))
        val target = Files.createDirectories(root.resolve("deep").resolve("target"))
        val link = root.resolve("lnk")
        Files.createSymbolicLink(link, target)

        fun idOf(file: java.io.File): java.io.File =
            java.io.File(file.parentFile!!.canonicalFile, file.name)

        val linkId = idOf(link.toFile())
        val targetId = idOf(target.toFile())
        assertNotEquals(linkId.path, targetId.path, "link and target must be distinct identities")
        // And resolving the link's id must yield the LINK path, not the target's.
        assertEquals(link.parent!!.fileName.toString(), "r")
        assertTrue(linkId.path.endsWith("lnk"), "the link's identity is its own path")
        assertFalse(linkId.path.endsWith("target"), "identity must not resolve into the target")
    }

    @Test
    fun `a link pointing outside the roots is not inside-root content`() {
        val root = Files.createDirectories(tmp.resolve("root"))
        val outside = Files.createDirectories(tmp.resolve("outside"))
        val secret = Files.write(outside.resolve("secret.txt"), ByteArray(8))
        val link = root.resolve("escape")
        Files.createSymbolicLink(link, outside)

        // insideRoots semantics (no-follow on the leaf): the LINK path is
        // inside the root, but what it POINTS AT is not; the provider keeps
        // such links visible-but-inert (no mutation flags, no following).
        // The destructive helper must delete only the link:
        assertTrue(deleteTreeIterative(link, listOf(root.toString()), 50_000))
        assertFalse(Files.exists(link))
        assertTrue(Files.exists(secret), "external target must never be touched through the link")
    }

    @Test
    fun `directory replaced by a symlink mid-tree deletes the link not the new target`() {
        // TOCTOU shape: the walk sees a directory, schedules its children;
        // before the revisit the directory is replaced by a symlink. The
        // delete must remove the LINK (deleteIfExists is no-follow) and must
        // never descend into the new target.
        val tree = Files.createDirectories(tmp.resolve("tree"))
        val sub = Files.createDirectories(tree.resolve("sub"))
        Files.write(sub.resolve("data.txt"), ByteArray(4))
        val externalDir = Files.createDirectories(tmp.resolve("external"))
        val externalFile = Files.write(externalDir.resolve("precious.bin"), ByteArray(32))

        // Swap sub for a symlink to externalDir (simulating the race winner).
        // Empty it first: the swap is a delete+recreate of the dir entry.
        Files.delete(sub.resolve("data.txt"))
        Files.delete(sub)
        Files.createSymbolicLink(tree.resolve("sub"), externalDir)

        assertTrue(deleteTreeIterative(tree, listOf(tmp.toString()), 50_000))
        assertFalse(Files.exists(tree))
        assertTrue(Files.exists(externalFile), "the symlink's new target must survive")
        assertTrue(Files.exists(externalDir))
    }
}
