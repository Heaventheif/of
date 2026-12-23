package org.openfilemanager.app.ui.feature.library

import kotlin.test.Test
import kotlin.test.assertEquals

/** JVM test for the WU-E media fallback policy: URI-only rows are skipped, never deleted. */
class MediaDeletePlanTest {

    @Test
    fun `rows with no local data path are skipped and counted`() {
        val plan = MediaDeletePlan.ofPairs(
            items = listOf(
                "media:1" to "/storage/a.jpg",
                "media:2" to null,
                "media:3" to "   ",
                "media:4" to "/storage/b.mp3"
            ),
            selection = setOf("media:1", "media:2", "media:3", "media:4")
        )
        assertEquals(listOf("/storage/a.jpg", "/storage/b.mp3"), plan.paths)
        assertEquals(setOf("media:1", "media:4"), plan.removableIds)
        assertEquals(2, plan.skippedCount)
    }

    @Test
    fun `unselected rows do not enter the plan`() {
        val plan = MediaDeletePlan.ofPairs(
            items = listOf("media:1" to "/storage/a.jpg", "media:2" to null),
            selection = setOf("media:2")
        )
        assertEquals(emptyList(), plan.paths)
        assertEquals(emptySet(), plan.removableIds)
        assertEquals(1, plan.skippedCount)
    }
}
