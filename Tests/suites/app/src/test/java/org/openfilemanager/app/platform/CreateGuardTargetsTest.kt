package org.openfilemanager.app.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Item 3 (spec gap beyond the patch): the create guard must cover the
 * parent folder AND the exact target path of the file being created, not
 * the parent alone.
 */
class CreateGuardTargetsTest {

    @Test
    fun `guard covers parent and exact target`() {
        val parent = java.io.File("/storage/emulated/0/Docs")
        val targets = createGuardTargets(parent, "note.txt")
        assertEquals(2, targets.size)
        assertEquals("/storage/emulated/0/Docs", targets[0].path)
        assertEquals("/storage/emulated/0/Docs/note.txt", targets[1].path)
        assertTrue(targets.all { it.path.startsWith(parent.path) })
    }

    @Test
    fun `target with spaces stays a single path`() {
        val parent = java.io.File("/root/sub")
        val targets = createGuardTargets(parent, "a b.txt")
        assertEquals(listOf("/root/sub", "/root/sub/a b.txt"), targets.map { it.path })
    }
}
