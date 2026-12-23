package org.openfilemanager.app.platform

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * A1: createUniqueIn must be BOUNDED (the old implementation looped
 * unbounded while every candidate existed) and must delegate suffixing and
 * the 255-byte budget to NameRules.uniqueName. The injectable
 * exists/create lambdas keep the old test surface.
 */
class CreateUniqueInBoundedTest {

    private val parent = File(".")

    @Test
    fun `first free name is used, extension preserved`() {
        val used = HashSet<String>()
        val target = createUniqueIn(
            parent, "report.txt", isDir = false,
            exists = { used.contains(it.name) },
            create = { t, _ -> used.add(t.name); true }
        )
        assertEquals("report.txt", target.name)
    }

    @Test
    fun `clash gets parenthesized suffix before the extension`() {
        val used = setOf("report.txt", "report (1).txt")
        val target = createUniqueIn(
            parent, "report.txt", isDir = false,
            exists = { it.name in used },
            create = { _, _ -> true }
        )
        assertEquals("report (2).txt", target.name)
    }

    @Test
    fun `unbounded clashes terminate with an honest failure`() {
        // Every name clashes AND the create always fails: the old loop ran
        // forever; now the attempt budget turns it into a bounded failure.
        assertFailsWith<java.io.FileNotFoundException> {
            createUniqueIn(
                parent, "x.txt", isDir = false,
                exists = { true },
                create = { _, _ -> false },
                maxAttempts = 64
            )
        }
    }

    @Test
    fun `create race retries with the next free name`() {
        // First create fails but the name was taken concurrently: retry
        // must pick the next free candidate.
        var created = 0
        val used = HashSet<String>()
        val target = createUniqueIn(
            parent, "a.bin", isDir = false,
            exists = { it.name in used },
            create = { t, _ ->
                // First attempt loses the race: 'a.bin' is taken by another
                // process between the uniqueness check and the create call.
                if (created++ == 0) { used.add("a.bin"); false } else true
            }
        )
        assertEquals("a (1).bin", target.name)
        assertTrue(created == 2)
    }
}
