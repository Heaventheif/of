package org.openfilemanager.imageedit

import kotlinx.coroutines.flow.MutableStateFlow
import org.openfilemanager.core.imageedit.CropMath
import org.openfilemanager.core.imageedit.CutShape
import org.openfilemanager.core.imageedit.FloatRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression tests for cut-shape smoothing and straighten-crop session sync.
 */
class CutSmoothingSessionTest {

    @Test
    fun `only freehand cut paths are smoothed`() {
        assertTrue(shouldSmoothCutShape(CutShape.FREE))
        assertFalse(shouldSmoothCutShape(CutShape.RECT))
        assertFalse(shouldSmoothCutShape(CutShape.SQUARE))
        assertFalse(shouldSmoothCutShape(CutShape.ELLIPSE))
        assertFalse(shouldSmoothCutShape(CutShape.CIRCLE))
    }

    private fun opsFor(state: MutableStateFlow<EditorUiState>): CropTransformOps =
        CropTransformOps(
            state = state,
            mutate = { _, block -> state.value = block(state.value) },
            requestRender = {}
        )

    private fun assertClose(expected: FloatRect, actual: FloatRect?) {
        assertTrue(actual != null, "crop must not be null")
        assertEquals(expected.left, actual!!.left, 0.05f)
        assertEquals(expected.top, actual.top, 0.05f)
        assertEquals(expected.right, actual.right, 0.05f)
        assertEquals(expected.bottom, actual.bottom, 0.05f)
    }

    @Test
    fun `apply free rotation keeps the straighten crop when apply crop session runs`() {
        val state = MutableStateFlow(EditorUiState(loading = false, docW = 4000f, docH = 3000f))
        val ops = opsFor(state)
        ops.enterCrop()
        ops.setFreeRotation(10f)
        val expected = CropMath.straightenCrop(4000f, 3000f, 0, 10f)
        assertClose(expected, state.value.transform.crop)
        assertClose(expected, state.value.cropSession?.frame)
        val straightenFrame = state.value.cropSession?.frame
        ops.applyCropSession()
        assertClose(expected, state.value.transform.crop)
        assertClose(straightenFrame!!, state.value.transform.crop)
        assertNull(state.value.cropSession)
    }

    @Test
    fun `returning free rotation to zero resets an uncropped session to full frame`() {
        val state = MutableStateFlow(EditorUiState(loading = false, docW = 4000f, docH = 3000f))
        val ops = opsFor(state)
        ops.enterCrop()
        ops.setFreeRotation(15f)
        ops.setFreeRotation(0f)
        ops.applyCropSession()
        assertNull(state.value.transform.crop, "a zero rotation with no prior crop restores the full frame")
    }
}
