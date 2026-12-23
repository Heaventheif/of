package org.openfilemanager.app.platform

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A1: insideRoots (leafVisibleInsideRoots) must keep in-root symlinks
 * visible ONLY when their resolvable target also stays inside the exposed
 * roots. An in-root link pointing outside the roots used to be listed,
 * openable and renameable through the provider. Broken links stay visible.
 */
class LeafVisibilityTest {

    private val tmp = Files.createTempDirectory("leaf-visibility")

    private fun root(): java.io.File {
        val r = Files.createDirectories(tmp.resolve("root"))
        return r.toFile().canonicalFile
    }

    @Test
    fun `in-root symlink pointing outside the roots is not visible`() {
        val root = root()
        val outside = Files.createDirectories(tmp.resolve("outside"))
        val link = java.io.File(root, "escape")
        Files.createSymbolicLink(link.toPath(), outside)

        assertFalse(
            leafVisibleInsideRoots(link, listOf(root)),
            "a link pointing outside the exposed roots must be filtered out"
        )
    }

    @Test
    fun `in-root symlink pointing inside the roots stays visible`() {
        val root = root()
        val target = Files.createDirectories(root.toPath().resolve("deep").resolve("target"))
        val link = java.io.File(root, "lnk")
        Files.createSymbolicLink(link.toPath(), target)

        assertTrue(
            leafVisibleInsideRoots(link, listOf(root)),
            "an in-root link to in-root content keeps its own identity and stays listed"
        )
    }

    @Test
    fun `broken symlink stays visible`() {
        val root = root()
        val link = java.io.File(root, "dangling")
        Files.createSymbolicLink(link.toPath(), root.toPath().resolve("does-not-exist"))

        assertTrue(
            leafVisibleInsideRoots(link, listOf(root)),
            "an unresolvable link cannot leak anything and must remain visible"
        )
    }

    @Test
    fun `plain in-root and out-of-root entries behave as before`() {
        val root = root()
        val file = Files.write(root.toPath().resolve("f.txt"), ByteArray(1))
        assertTrue(leafVisibleInsideRoots(file.toFile(), listOf(root)))

        val other = java.io.File(tmp.resolve("other").toFile(), "ext").apply { mkdirs() }
        assertFalse(leafVisibleInsideRoots(other, listOf(root)), "outside the roots is not visible")
    }
}
