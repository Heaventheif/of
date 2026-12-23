package org.openfilemanager.core

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class ZipConflictTest {

    private val root: Path = Files.createTempDirectory("zipconflict")

    private fun model(): ZipModel {
        val zip = root.resolve("a.zip")
        ZipOutputStream(Files.newOutputStream(zip)).use { z ->
            for (n in listOf("d/", "d/old.txt", "d/same.txt", "a.txt", "from/", "from/d/", "from/d/new.txt")) {
                z.putNextEntry(ZipEntry(n))
                z.closeEntry()
            }
        }
        return ZipModel.load(zip).model!!
    }

    private fun disk(): Path {
        val d = Files.createDirectories(root.resolve("disk/d"))
        Files.write(d.resolve("new.txt"), "n".toByteArray())
        Files.write(d.resolve("same.txt"), "s".toByteArray())
        return d
    }

    private fun plan(m: ZipModel, d: Path, vararg answers: ConflictPolicy): Pair<Map<String, ConflictPolicy>, List<ZipClash>> {
        val asked = ArrayList<ZipClash>()
        var i = 0
        val plan = runBlocking {
            ZipConflicts.planAdd(m, "", listOf(d)) { asked += it; ConflictDecision(answers[minOf(i++, answers.size - 1)], false) }
        }
        return plan to asked
    }

    @Test
    fun `adding a clashing folder asks with merge available`() {
        val m = model()
        val (decisions, asked) = plan(m, disk(), ConflictPolicy.SKIP)
        assertEquals(1, asked.size)
        assertTrue(asked[0].canMerge)
        assertFalse(m.addResolving("", disk(), decisions), "skipped source must not count as added")
        assertNull(m.get("d/new.txt"))
        assertNull(m.get("d (1)/"))
    }

    @Test
    fun `merge asks about inner clashes and a skip leaves the source incomplete`() {
        val m = model()
        val d = disk()
        val (decisions, asked) = plan(m, d, ConflictPolicy.MERGE, ConflictPolicy.SKIP)
        assertEquals(2, asked.size)
        assertFalse(m.addResolving("", d, decisions))
        assertNotNull(m.get("d/new.txt"))
        assertNotNull(m.get("d/old.txt"))
        assertEquals(0L, m.get("d/same.txt")!!.size)
    }

    @Test
    fun `replace drops the old folder content`() {
        val m = model()
        val d = disk()
        val (decisions, _) = plan(m, d, ConflictPolicy.REPLACE)
        assertTrue(m.addResolving("", d, decisions))
        assertNull(m.get("d/old.txt"))
        assertEquals(1L, m.get("d/same.txt")!!.size)
    }

    @Test
    fun `keep both renames the incoming folder`() {
        val m = model()
        val d = disk()
        val (decisions, _) = plan(m, d, ConflictPolicy.KEEP_BOTH)
        assertTrue(m.addResolving("", d, decisions))
        assertNotNull(m.get("d (1)/new.txt"))
        assertNotNull(m.get("d/old.txt"))
    }

    @Test
    fun `moving a folder inside the archive can merge`() {
        val m = model()
        val asked = ArrayList<ZipClash>()
        val decisions = runBlocking {
            ZipConflicts.planTransfer(m, listOf("from/d/"), "", copy = false) { asked += it; ConflictDecision(ConflictPolicy.MERGE, false) }
        }
        assertEquals(1, asked.size)
        m.transfer(listOf("from/d/"), "", copy = false) { decisions[it] ?: ConflictPolicy.KEEP_BOTH }
        assertNotNull(m.get("d/new.txt"))
        assertNotNull(m.get("d/old.txt"))
        assertNull(m.get("from/d/"))
    }

    @Test
    fun `replace never deletes the folder that holds the source`() {
        val m = model()
        m.mkdir("from/d/", "from")
        m.transfer(listOf("from/d/from/"), "", copy = false) { ConflictPolicy.REPLACE }
        assertNotNull(m.get("from/d/new.txt"))
    }

    @Test
    fun `replace never destroys an item added earlier in the same batch`() {
        val m = model()
        val one = Files.write(Files.createDirectories(root.resolve("p1")).resolve("a.txt"), "1".toByteArray())
        val two = Files.write(Files.createDirectories(root.resolve("p2")).resolve("a.txt"), "22".toByteArray())
        val added = m.addAll("", listOf(one, two), mapOf("a.txt" to ConflictPolicy.REPLACE))
        assertEquals(listOf(one, two), added)
        assertEquals(1L, m.get("a.txt")!!.size)
        assertEquals(2L, m.get("a (1).txt")!!.size)
    }

    @Test
    fun `replace never destroys an item moved earlier in the same transfer`() {
        val m = model()
        m.mkdir("", "x")
        m.mkdir("", "y")
        val one = Files.write(Files.createDirectories(root.resolve("q1")).resolve("n.txt"), "1".toByteArray())
        val two = Files.write(Files.createDirectories(root.resolve("q2")).resolve("n.txt"), "22".toByteArray())
        m.add("x/", one)
        m.add("y/", two)
        m.transfer(listOf("x/n.txt", "y/n.txt"), "d/", copy = false) { ConflictPolicy.REPLACE }
        assertEquals(1L, m.get("d/n.txt")!!.size)
        assertEquals(2L, m.get("d/n (1).txt")!!.size)
    }
}
