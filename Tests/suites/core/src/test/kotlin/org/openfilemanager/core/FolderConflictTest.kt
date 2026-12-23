package org.openfilemanager.core

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class FolderConflictTest {

    private val root: Path = Files.createTempDirectory("conflict")
    private val asked = ArrayList<ConflictRequest>()

    private fun file(rel: String, text: String): Path {
        val p = root.resolve(rel)
        Files.createDirectories(p.parent)
        Files.write(p, text.toByteArray())
        return p
    }

    private fun read(rel: String) = String(Files.readAllBytes(root.resolve(rel)))
    private fun exists(rel: String) = Files.exists(root.resolve(rel))

    private fun engine(vararg answers: ConflictPolicy, all: Boolean = false): FileOpEngine {
        var i = 0
        return FileOpEngine(
            journal = FileOpJournal(Files.createDirectories(root.resolve("journal"))),
            resolveConflict = { asked += it; ConflictDecision(answers[minOf(i++, answers.size - 1)], all) }
        )
    }

    private fun setup() {
        file("src/d/new.txt", "new")
        file("src/d/same.txt", "from-src")
        file("dst/d/old.txt", "old")
        file("dst/d/same.txt", "from-dst")
    }

    private fun run(move: Boolean, e: FileOpEngine) = runBlocking {
        val s = listOf(root.resolve("src/d"))
        val d = root.resolve("dst")
        if (move) e.move(s, d, ConflictPolicy.ASK) else e.copy(s, d, ConflictPolicy.ASK)
    }

    @Test
    fun `folder on folder asks and offers merge`() {
        for (move in listOf(false, true)) {
            asked.clear()
            root.resolve("src").toFile().deleteRecursively()
            root.resolve("dst").toFile().deleteRecursively()
            setup()
            run(move, engine(ConflictPolicy.SKIP))
            assertEquals(1, asked.size, "move=$move")
            assertTrue(asked[0].canMerge, "move=$move")
            assertEquals("from-dst", read("dst/d/same.txt"))
            assertFalse(exists("dst/d/new.txt"))
            assertTrue(exists("src/d/new.txt"))
        }
    }

    @Test
    fun `merge keeps old files and asks about clashing files`() {
        for (move in listOf(false, true)) {
            asked.clear()
            root.resolve("src").toFile().deleteRecursively()
            root.resolve("dst").toFile().deleteRecursively()
            setup()
            run(move, engine(ConflictPolicy.MERGE, ConflictPolicy.REPLACE))
            assertEquals(2, asked.size, "move=$move")
            assertEquals("old", read("dst/d/old.txt"))
            assertEquals("new", read("dst/d/new.txt"))
            assertEquals("from-src", read("dst/d/same.txt"))
        }
    }

    @Test
    fun `replace removes what was in the folder`() {
        for (move in listOf(false, true)) {
            root.resolve("src").toFile().deleteRecursively()
            root.resolve("dst").toFile().deleteRecursively()
            setup()
            run(move, engine(ConflictPolicy.REPLACE))
            assertFalse(exists("dst/d/old.txt"), "move=$move")
            assertEquals("from-src", read("dst/d/same.txt"))
            assertEquals(listOf("d"), root.resolve("dst").toFile().list()!!.toList(), "no backup left")
        }
    }

    @Test
    fun `keep both copies into a renamed folder`() {
        for (move in listOf(false, true)) {
            root.resolve("src").toFile().deleteRecursively()
            root.resolve("dst").toFile().deleteRecursively()
            setup()
            run(move, engine(ConflictPolicy.KEEP_BOTH))
            assertEquals("from-dst", read("dst/d/same.txt"), "move=$move")
            assertEquals("from-src", read("dst/d (1)/same.txt"))
            assertEquals("new", read("dst/d (1)/new.txt"))
        }
    }

    @Test
    fun `apply to all from a file never silently replaces a folder`() {
        file("src/a.txt", "a2")
        file("dst/a.txt", "a1")
        setup()
        val e = engine(ConflictPolicy.REPLACE, ConflictPolicy.SKIP, all = true)
        runBlocking {
            e.copy(listOf(root.resolve("src/a.txt"), root.resolve("src/d")), root.resolve("dst"), ConflictPolicy.ASK)
        }
        assertEquals(2, asked.size)
        assertTrue(exists("dst/d/old.txt"))
    }

    @Test
    fun `direct folder policies do not silently merge`() {
        for (policy in listOf(ConflictPolicy.SKIP, ConflictPolicy.KEEP_BOTH, ConflictPolicy.REPLACE)) {
            for (move in listOf(false, true)) {
                asked.clear()
                root.resolve("src").toFile().deleteRecursively()
                root.resolve("dst").toFile().deleteRecursively()
                setup()
                val e = engine(policy)
                runBlocking {
                    val s = listOf(root.resolve("src/d"))
                    val d = root.resolve("dst")
                    if (move) e.move(s, d, policy) else e.copy(s, d, policy)
                }
                assertTrue(asked.isEmpty(), "policy=$policy move=$move must not ask")
                when (policy) {
                    ConflictPolicy.SKIP -> {
                        assertEquals("from-dst", read("dst/d/same.txt"), "policy=$policy move=$move")
                        assertFalse(exists("dst/d/new.txt"), "skipped folder must not merge, move=$move")
                        assertTrue(exists("src/d/new.txt"))
                    }
                    ConflictPolicy.KEEP_BOTH -> {
                        assertEquals("from-dst", read("dst/d/same.txt"), "move=$move")
                        assertEquals("from-src", read("dst/d (1)/same.txt"), "move=$move")
                        assertEquals("new", read("dst/d (1)/new.txt"), "move=$move")
                    }
                    ConflictPolicy.REPLACE -> {
                        assertFalse(exists("dst/d/old.txt"), "replace must not merge the old folder, move=$move")
                        assertEquals("from-src", read("dst/d/same.txt"), "move=$move")
                        assertEquals("new", read("dst/d/new.txt"), "move=$move")
                    }
                    else -> Unit
                }
            }
        }
    }

    @Test
    fun `replace refuses a target that contains the source`() {
        file("a/x/x/keep.txt", "k")
        for (move in listOf(false, true)) {
            val e = engine(ConflictPolicy.REPLACE)
            runBlocking {
                val s = listOf(root.resolve("a/x/x"))
                if (move) e.move(s, root.resolve("a"), ConflictPolicy.ASK)
                else e.copy(s, root.resolve("a"), ConflictPolicy.ASK)
            }
            assertEquals("k", read("a/x/x/keep.txt"), "move=$move")
        }
    }
}
