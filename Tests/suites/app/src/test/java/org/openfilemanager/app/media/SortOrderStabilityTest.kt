package org.openfilemanager.app.media

import android.provider.MediaStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Item 5: every sort branch must end with a stable secondary key (`_ID DESC`)
 * so LIMIT/OFFSET paging is deterministic across queries. The secondary key
 * fixes ties only; it cannot heal OFFSET drift when data changes mid-browse.
 */
class SortOrderStabilityTest {

    private val added: String = MediaStore.Files.FileColumns.DATE_ADDED
    private val modified: String = MediaStore.Files.FileColumns.DATE_MODIFIED
    private val id: String = MediaStore.Files.FileColumns._ID

    private fun orderFor(tab: LibraryTab, groupByFolder: Boolean = false): String =
        sortOrderFor(tab, groupByFolder)

    @Test
    fun `every branch ends with the id tie-breaker`() {
        val cases = mapOf(
            "NEW" to orderFor(LibraryTab.NEW),
            "IMAGES grouped" to orderFor(LibraryTab.IMAGES, true),
            "IMAGES ungrouped" to orderFor(LibraryTab.IMAGES, false),
            "VIDEOS" to orderFor(LibraryTab.VIDEOS),
            "AUDIO" to orderFor(LibraryTab.AUDIO),
            "DOCUMENTS" to orderFor(LibraryTab.DOCUMENTS),
            "APK" to orderFor(LibraryTab.APK)
        )
        for ((label, order) in cases) {
            assertTrue(order.endsWith("$id DESC"), "$label order lacks _ID DESC tie-breaker: $order")
        }
    }

    @Test
    fun `new tab sorts by date added then id`() {
        assertEquals("$added DESC, $id DESC", orderFor(LibraryTab.NEW))
    }

    @Test
    fun `images grouped by folder keeps bucket first then modified then id`() {
        assertEquals(
            "BUCKET_DISPLAY_NAME ASC, $modified DESC, $id DESC",
            orderFor(LibraryTab.IMAGES, true)
        )
    }

    @Test
    fun `default branch is date modified then id`() {
        assertEquals("$modified DESC, $id DESC", orderFor(LibraryTab.DOCUMENTS))
        assertEquals("$modified DESC, $id DESC", orderFor(LibraryTab.IMAGES, false))
    }
}
