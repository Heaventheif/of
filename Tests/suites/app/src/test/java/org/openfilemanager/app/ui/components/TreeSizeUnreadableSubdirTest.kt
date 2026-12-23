package org.openfilemanager.app.ui.components

import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Item 11a: an unreadable subdirectory must mark the result incomplete but
 * NOT abort the walk — the remaining queued directories are still measured.
 * (Requires POSIX; skipped when the runner can read chmod-000 dirs, e.g. root.)
 */
class TreeSizeUnreadableSubdirTest {

    private val tmp = Files.createTempDirectory("treesize-unreadable")

    @Test
    fun `unreadable subdirectory marks incomplete and walk continues remaining dirs`() {
        val root = Files.createTempDirectory(tmp, "root")
        Files.write(root.resolve("before"), ByteArray(3))
        val locked = Files.createDirectory(root.resolve("locked"))
        Files.write(locked.resolve("secret"), ByteArray(100))
        val after = Files.createDirectory(root.resolve("after"))
        Files.write(after.resolve("keep"), ByteArray(5))

        try {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"))
        } catch (_: UnsupportedOperationException) {
            return // non-POSIX FS: fixture cannot be built
        }
        val stillReadable = runCatching {
            Files.newDirectoryStream(locked).use { it.iterator().hasNext() }
        }.isSuccess
        if (stillReadable) return // running as root: permission fixture ineffective

        val r = treeSizeResultOf(root.toFile(), 10_000)
        // 3 (before) + 5 (after/keep): the locked subtree is not measured, but
        // "after" IS — the old code returned early and could miss it entirely.
        assertEquals(8L, r.bytes, "queued directories after the unreadable one must still be measured")
        assertFalse(r.complete, "an unreadable subdirectory means the total is a partial lower bound")
    }

    @Test
    fun `iterator-level DirectoryIteratorException marks incomplete without aborting`() {
        val root = Files.createTempDirectory(tmp, "iter")
        Files.write(root.resolve("before"), ByteArray(3))
        val broken = Files.createDirectory(root.resolve("broken"))
        Files.write(broken.resolve("hidden"), ByteArray(100))
        val after = Files.createDirectory(root.resolve("after"))
        Files.write(after.resolve("keep"), ByteArray(4))

        val r = treeSizeResultOf(root.toFile(), 10_000) { dir ->
            if (dir.fileName.toString() == "broken") {
                // DirectoryStream.iterator() itself throws: the old for-in header
                // let DirectoryIteratorException escape the whole walk.
                object : java.nio.file.DirectoryStream<java.nio.file.Path> {
                    override fun iterator(): MutableIterator<java.nio.file.Path> =
                        object : MutableIterator<java.nio.file.Path> {
                            override fun hasNext(): Boolean =
                                throw java.nio.file.DirectoryIteratorException(java.io.IOException("boom"))
                            override fun next(): java.nio.file.Path = error("unreachable")
                            override fun remove() = Unit
                        }
                    override fun close() = Unit
                }
            } else Files.newDirectoryStream(dir)
        }
        assertEquals(7L, r.bytes, "the sibling after the broken iterator must still be measured")
        assertFalse(r.complete, "an iterator failure means the total is a partial lower bound")
    }

    @Test
    fun `readable tree still reports complete`() {
        val root = Files.createTempDirectory(tmp, "ok")
        Files.write(root.resolve("a"), ByteArray(2))
        val sub = Files.createDirectory(root.resolve("sub"))
        Files.write(sub.resolve("b"), ByteArray(4))
        val r = treeSizeResultOf(root.toFile(), 100)
        assertEquals(6L, r.bytes)
        assertTrue(r.complete)
    }
}
