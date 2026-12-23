package org.openfilemanager.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pure snackbar placement arithmetic: clearance above content, then lifted
 * by navigation bar or IME, never negative.
 */
class SnackbarPlacementTest {

    @Test
    fun `clearance is overlay bottom minus the topmost bar`() {
        assertEquals(30f, SnackbarPlacement.barClearance(listOf(50f, 80f), 80f))
        assertEquals(30f, SnackbarPlacement.barClearance(listOf(80f, 50f), 80f), "order irrelevant")
    }

    @Test
    fun `no finite bars means zero clearance`() {
        assertEquals(0f, SnackbarPlacement.barClearance(emptyList(), 90f))
        assertEquals(0f, SnackbarPlacement.barClearance(listOf(Float.NaN, Float.POSITIVE_INFINITY), 90f))
    }

    @Test
    fun `clearance never goes negative`() {
        assertEquals(0f, SnackbarPlacement.barClearance(listOf(100f), 50f))
    }

    @Test
    fun `bottom px takes the max of clearance, navbar and ime`() {
        assertEquals(12f, SnackbarPlacement.bottomPx(barClearance = 10f, navigationBar = 12, ime = 0))
        assertEquals(24f, SnackbarPlacement.bottomPx(barClearance = 10f, navigationBar = 12, ime = 24))
        assertEquals(40f, SnackbarPlacement.bottomPx(barClearance = 40f, navigationBar = 12, ime = 24))
        assertEquals(0f, SnackbarPlacement.bottomPx(barClearance = 0f, navigationBar = 0, ime = 0))
    }
}
