package org.openfilemanager.imageedit

import kotlinx.coroutines.flow.MutableStateFlow
import org.openfilemanager.core.imageedit.CropMath
import org.openfilemanager.core.imageedit.FloatRect
import org.openfilemanager.core.imageedit.ImageTransform
import org.openfilemanager.imageedit.model.EditorTool

/**
 * Transform + crop-session operations for the image editor
 * (extracted from ImageEditorViewModel; behavior unchanged).
 */
internal class CropTransformOps(
    private val state: MutableStateFlow<EditorUiState>,
    private val mutate: (Boolean, (EditorUiState) -> EditorUiState) -> Unit,
    private val requestRender: () -> Unit
) {

    fun rotateQuarter(delta: Int) {
        mutate(true) { s ->
            val t0 = s.transform
            val (pw0, ph0) = t0.preCropSize(s.docW, s.docH)
            val t = t0.appendedQuarterTurn(s.docW, s.docH, delta).normalized()
            val session = s.cropSession?.let { ses ->
                val rotated = rotateQuarterAny(ses.frame, delta, pw0, ph0)
                ses.copy(frame = rotated)
            }
            s.copy(transform = t, cropSession = session)
        }
        syncCropSessionToTransform()
    }

    fun flipTransform(horizontal: Boolean) {
        mutate(true) { s ->
            val t0 = s.transform
            val (pw, ph) = t0.preCropSize(s.docW, s.docH)
            val t = t0.appendedFlip(s.docW, s.docH, horizontal)
            val session = s.cropSession?.let { ses ->
                val flipped = if (horizontal) CropMath.mirrorHorizontally(ses.frame, pw)
                else CropMath.mirrorVertically(ses.frame, ph)
                ses.copy(frame = flipped)
            }
            s.copy(transform = t, cropSession = session)
        }
        syncCropSessionToTransform()
    }

    fun setFreeRotation(degrees: Float) {
        mutate(true) { s -> s.copy(transform = s.transform.withFreeRotation(degrees)) }
        syncCropSessionToTransform()
    }

    fun setFreeRotationLive(degrees: Float) {
        mutate(false) { s -> s.copy(transform = s.transform.withFreeRotation(degrees)) }
        syncCropSessionToTransform()
    }

    fun resetTransform() {
        mutate(true) { s -> s.copy(transform = ImageTransform()) }
    }

    private fun preCropDims() = state.value.transform.preCropSize(state.value.docW, state.value.docH)

    private fun rotateQuarterAny(rect: FloatRect, delta: Int, pw: Float, ph: Float): FloatRect {
        var r = rect
        var w = pw
        var h = ph
        repeat(((delta % 4) + 4) % 4) {
            r = CropMath.rotateQuarterCw(r, w, h)
            val t = w; w = h; h = t
        }
        return r
    }

    fun enterCrop() {
        val s = state.value
        if (s.cropSession != null) return
        val (pw, ph) = preCropDims()
        val frame = s.transform.crop ?: FloatRect.xywh(0f, 0f, pw, ph)
        state.value = s.copy(
            cropSession = CropSession(frame = frame, initialFrame = frame, aspect = CropAspect.Free)
        )
        requestRender()
    }

    fun updateCropFrame(frame: FloatRect) {
        val s = state.value
        val ses = s.cropSession ?: return
        state.value = s.copy(cropSession = ses.copy(frame = frame))
        requestRender()
    }

    fun setCropAspect(aspect: CropAspect) {
        val s = state.value
        val ses = s.cropSession ?: return
        val (pw, ph) = preCropDims()
        val ratio: Float? = when (aspect) {
            is CropAspect.Free -> null
            is CropAspect.Original -> pw / ph
            is CropAspect.Ratio -> aspect.width / aspect.height
            is CropAspect.Custom -> aspect.width.toFloat() / aspect.height.toFloat()
        }
        val newFrame = CropMath.withAspectInside(ses.frame, pw, ph, ratio)
        state.value = s.copy(cropSession = ses.copy(frame = newFrame, aspect = aspect, lockedRatio = ratio))
        requestRender()
    }

    fun setCropGridVisible(visible: Boolean) {
        val s = state.value
        val ses = s.cropSession ?: return
        state.value = s.copy(cropSession = ses.copy(showGrid = visible))
    }

    fun resetCropFrame() {
        val s = state.value
        val ses = s.cropSession ?: return
        val (pw, ph) = preCropDims()
        state.value = s.copy(cropSession = ses.copy(frame = FloatRect.xywh(0f, 0f, pw, ph)))
        requestRender()
    }

    fun currentCropAspectRatio(): Float? {
        val ses = state.value.cropSession ?: return null
        return when (val a = ses.aspect) {
            is CropAspect.Free -> null
            else -> ses.lockedRatio ?: a.lockedRatioOf()
        }
    }

    fun applyCropSession() {
        val s = state.value
        val ses = s.cropSession ?: return
        val (pw, ph) = preCropDims()
        val full = FloatRect.xywh(0f, 0f, pw, ph)
        val rect = ses.frame.takeIf { it != full }
        mutate(true) { st ->
            st.copy(
                transform = st.transform.withCrop(rect),
                cropSession = null,
                tool = EditorTool.NONE
            )
        }
    }

    fun cancelCropSession() {
        val s = state.value
        if (s.cropSession == null) return
        state.value = s.copy(cropSession = null)
        requestRender()
    }

    private fun syncCropSessionToTransform() {
        val s = state.value
        val ses = s.cropSession ?: return
        val (pw, ph) = preCropDims()
        val ratio = currentCropAspectRatio()
        val clamped = CropMath.withAspectInside(ses.frame, pw, ph, ratio)
        if (clamped != ses.frame) {
            state.value = s.copy(cropSession = ses.copy(frame = clamped))
        }
    }


}
