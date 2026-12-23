package org.openfilemanager.app.platform

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A1: a document id whose leaf is empty, "." or ".." used to pass the
 * startsWith root check ("<root>/.." resolves canonically outside the roots
 * yet "<root>/.." still string-starts-with "<root>/"). The pure leaf check
 * fileFor() now applies must reject those before any resolution.
 */
class DocIdLeafValidationTest {

    @Test
    fun `dot dot dot and empty leaves are rejected`() {
        assertFalse(isValidDocIdLeaf(""), "empty leaf must never be a document id")
        assertFalse(isValidDocIdLeaf("."), "'.' must never be a document id leaf")
        assertFalse(isValidDocIdLeaf(".."), "'..' must never be a document id leaf (root escape)")
    }

    @Test
    fun `normal names are accepted`() {
        assertTrue(isValidDocIdLeaf("file.txt"))
        assertTrue(isValidDocIdLeaf("a dir name (1)"))
        assertTrue(isValidDocIdLeaf(".hidden"))
        assertTrue(isValidDocIdLeaf("ünïcode-näme.bin"))
    }

    @Test
    fun `names the filesystem cannot carry are rejected`() {
        assertFalse(isValidDocIdLeaf("a/b"), "path separator in the leaf")
        assertFalse(isValidDocIdLeaf("bad\u0000name"), "NUL/control character")
        assertFalse(isValidDocIdLeaf("a".repeat(256)), "over the 255-byte UTF-8 budget")
        // Non-FAT rules are fine (non-strict mode, like rename/create):
        assertTrue(isValidDocIdLeaf("trailing dot."))
        assertTrue(isValidDocIdLeaf("colon:name"))
    }
}
