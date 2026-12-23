package org.openfilemanager.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A1: NameRules.uniqueName bounds — maxTries must cap the search and the
 * result must always respect the 255-byte UTF-8 budget.
 */
class UniqueNameBoundsTest {

    @Test
    fun `first non-clashing suffix wins`() {
        assertEquals("a.txt", NameRules.uniqueName("a.txt") { false })
        assertEquals(
            "a (2).txt",
            NameRules.uniqueName("a.txt") { it == "a.txt" || it == "a (1).txt" },
            "clashing base and (1) must land on (2)"
        )
    }

    @Test
    fun `exhausted maxTries returns the last candidate, still within budget`() {
        val name = NameRules.uniqueName("a.txt", maxTries = 5) { true }
        assertTrue(
            name.toByteArray(Charsets.UTF_8).size <= NameRules.MAX_NAME_BYTES,
            "fallback candidate must fit the byte budget"
        )
    }

    @Test
    fun `long clashing base keeps the numeric suffix and yields distinct candidates`() {
        val base = "s".repeat(400) + ".tar.gz"
        val tried = ArrayList<String>()
        val name = NameRules.uniqueName(base, maxTries = 5) {
            tried.add(it)
            tried.size <= 2
        }
        assertEquals(tried.size, tried.distinct().size, "successive candidates must differ: $tried")
        assertTrue(name.contains(" (2)"), "numeric suffix must survive truncation: $name")
        assertTrue(name.endsWith(".tar.gz"), "compound extension preserved: $name")
        assertTrue(name.toByteArray(Charsets.UTF_8).size <= NameRules.MAX_NAME_BYTES)
        assertEquals(tried.size, tried.distinct().size, "successive candidates must differ: $tried")
    }

    @Test
    fun `emoji stem is truncated on code-point boundaries`() {
        val base = "\uD83D\uDE00".repeat(100) + ".txt"
        val name = NameRules.uniqueName(base, maxTries = 3) { true }
        assertTrue(name.toByteArray(Charsets.UTF_8).size <= NameRules.MAX_NAME_BYTES)
        assertTrue(name.contains(" (3)"))
        assertEquals(name, String(name.toByteArray(Charsets.UTF_8), Charsets.UTF_8),
            "no broken surrogate may survive: $name")
    }
}
