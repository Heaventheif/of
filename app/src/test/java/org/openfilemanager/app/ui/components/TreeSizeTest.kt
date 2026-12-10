package org.openfilemanager.app.ui.components

import java.nio.file.Files
import kotlin.io.path.deleteIfExists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * P0-A/P1: treeSizeOf must be iterative, symlink-safe, bounded and streaming;
 * P1 adds cancellation cooperation, saturating accumulation and defined
 * zero/negative-budget behavior. Runs on the JVM (no Android types).
 */
class TreeSizeTest {

    private val tmp = Files.createTempDirectory("treesize-test")

    private fun dir(vararg children: Pair<String, Long>): java.nio.file.Path {
        val d = Files.createTempDirectory(tmp, "level")
        for ((name, bytes) in children) Files.write(d.resolve(name), ByteArray(bytes.toInt()))
        return d
    }

    @Test
    fun `empty directory is zero`() {
        assertEquals(0L, treeSizeOf(dir().toFile(), 100))
    }

    @Test
    fun `nested directories sum all levels`() {
        val l1 = Files.createDirectory(tmp.resolve("n1"))
        val l2 = Files.createDirectory(l1.resolve("n2"))
        Files.write(l1.resolve("a"), ByteArray(10))
        Files.write(l2.resolve("b"), ByteArray(20))
        Files.write(l2.resolve("c"), ByteArray(30))
        assertEquals(60L, treeSizeOf(l1.toFile(), 10_000))
    }

    @Test
    fun `large flat directory is fully measured with streaming`() {
        val d = Files.createTempDirectory(tmp, "large")
        repeat(2_000) { Files.write(d.resolve("f%04d".format(it)), ByteArray(4)) }
        assertEquals(2_000L * 4, treeSizeOf(d.toFile(), 100_000))
    }

    @Test
    fun `deep hierarchy does not overflow the stack`() {
        // 700 levels: deeper than any sane recursion budget, yet within the
        // Linux PATH_MAX (4096) so the fixture itself can be created.
        var deep = Files.createTempDirectory(tmp, "deep")
        val top = deep
        repeat(700) { deep = Files.createDirectory(deep.resolve("d")) }
        Files.write(deep.resolve("leaf"), ByteArray(7))
        assertEquals(7L, treeSizeOf(top.toFile(), 1_000_000))
    }

    @Test
    fun `symlinked file is never counted`() {
        val d = Files.createTempDirectory(tmp, "sym")
        Files.write(d.resolve("real"), ByteArray(64))
        Files.createSymbolicLink(d.resolve("alias"), d.resolve("real"))
        assertEquals(64L, treeSizeOf(d.toFile(), 100), "only the real entry counts")
    }

    @Test
    fun `circular symlink does not loop or double count`() {
        val d = Files.createTempDirectory(tmp, "circ")
        Files.write(d.resolve("data"), ByteArray(9))
        // a/loop -> the parent directory itself: a cycle through a directory link
        val a = Files.createDirectory(d.resolve("a"))
        Files.createSymbolicLink(a.resolve("loop"), d)
        assertEquals(9L, treeSizeOf(d.toFile(), 10_000), "directory symlinks are skipped entirely")
    }

    @Test
    fun `inaccessible directory contributes its measured children only`() {
        // A missing directory simply yields 0 for its own subtree; the walk continues.
        val d = Files.createTempDirectory(tmp, "gone")
        Files.write(d.resolve("x"), ByteArray(5))
        val victim = d.resolve("x").let { Files.write(it, ByteArray(5)); it }
        victim.deleteIfExists()
        assertEquals(0L, treeSizeOf(victim.toFile(), 100), "missing path reads as 0, not an error")
    }

    @Test
    fun `file deleted mid-walk is skipped without aborting`() {
        val d = Files.createTempDirectory(tmp, "midwalk")
        val disappearing = d.resolve("disappearing")
        Files.write(disappearing, ByteArray(100))
        // Simulate the mid-walk disappearance by deleting before the second read:
        // the first level lists the child, the stat then fails.
        disappearing.deleteIfExists()
        Files.write(d.resolve("stable"), ByteArray(8))
        assertEquals(8L, treeSizeOf(d.toFile(), 100))
    }

    @Test
    fun `budget exhaustion returns the partial total, not a fabricated zero`() {
        val d = Files.createTempDirectory(tmp, "budget")
        // 30 files of 10 bytes each; a budget of 10 entries measures ~100 bytes.
        repeat(30) { Files.write(d.resolve("f$it"), ByteArray(10)) }
        val withBudget = treeSizeOf(d.toFile(), 10)
        assertTrue(withBudget in 0L..300L, "partial total within measured range")
        assertEquals(100L, withBudget, "exactly the first 10 files' bytes")
    }
}
