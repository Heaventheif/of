package org.openfilemanager.app.platform

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ActiveOpGuardTest {

    @Test
    fun `unreachable ops center blocks (fail-closed)`() {
        assertTrue(ActiveOpGuard.blocks(null, { _, _ -> false }, listOf("/a")))
    }

    @Test
    fun `journal or activeOps failure blocks`() {
        assertTrue(ActiveOpGuard.blocks({ error("boom") }, { _, _ -> false }, listOf("/a")))
        assertTrue(ActiveOpGuard.blocks({ setOf("op1") }, { _, _ -> error("io") }, listOf("/a")))
    }

    @Test
    fun `blocks only when some active op conflicts with some path`() {
        val conflicts = { id: String, p: String -> id == "op1" && p == "/x" }
        assertTrue(ActiveOpGuard.blocks({ setOf("op1") }, conflicts, listOf("/y", "/x")))
        assertFalse(ActiveOpGuard.blocks({ setOf("op1") }, conflicts, listOf("/y")))
        assertFalse(ActiveOpGuard.blocks({ setOf("op2") }, conflicts, listOf("/x")))
        assertFalse(ActiveOpGuard.blocks({ emptySet() }, conflicts, listOf("/x")))
    }
}
