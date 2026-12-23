@file:Suppress("MagicNumber", "TopLevelPropertyNaming")

package org.openfilemanager.imageedit.ui

import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.core.imageedit.CropHandle
import org.openfilemanager.imageedit.engine.ImageRenderer
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.isInteractiveWith
import org.openfilemanager.core.imageedit.Affine2
import org.openfilemanager.core.imageedit.FloatRect
import kotlin.math.hypot


internal const val PAN_KEEP_VISIBLE_PX = 96f

internal const val ModePanOrTap = 0
internal const val ModeDraw = 1
internal const val ModeErase = 2
internal const val ModeMoveLayer = 3
internal const val ModeHandle = 4
internal const val ModeRotate = 5
internal const val ModeShapeDraw = 6
internal const val ModeCropCorner = 7
internal const val ModeCropMove = 8
internal const val ModeCropNew = 9
internal const val ModePinch = 11
internal const val ModeLasso = 12
internal const val ModeCutShape = 13
internal const val ModeCutBrush = 14
internal const val ModePipPinch = 15
internal const val ModeCutEdit = 17

internal class EditorCanvasGeom(
    val outW: Int,
    val outH: Int,
    val s: EditorUiState,
    val zoom: Float,
    val pan: Offset,
    val viewSize: IntSize,
    val fit: Float,
    val density: Float = 1f,
    val fonts: org.openfilemanager.imageedit.engine.EditorFonts
) {
    val effScale = fit * zoom
    val originX = viewSize.width / 2f - effScale * (outW / 2f + pan.x)
    val originY = viewSize.height / 2f - effScale * (outH / 2f + pan.y)

    private val docToOutM: Affine2? =
        if (s.docW > 0 && s.docH > 0 && s.previewScale > 0)
            ImageRenderer.outputMatrix(s.transform, s.docW, s.docH, s.previewScale) else null

    private val preCropToOutM: Affine2 =
        s.transform.preCropMatrix(s.docW, s.docH)
            .then(Affine2.scaling(s.previewScale, s.previewScale))

    private val outToDocM: Affine2? = docToOutM?.inverted()
    private val outToPreCropM: Affine2 = preCropToOutM.inverted() ?: Affine2.IDENTITY

    fun screenToOut(p: Offset): Offset =
        Offset((p.x - originX) / effScale, (p.y - originY) / effScale)

    fun screenDeltaToOut(d: Offset): Offset = Offset(d.x / effScale, d.y / effScale)

    fun screenToDoc(p: Offset): Offset {
        val o = screenToOut(p)
        val r = outToDocM?.apply(o.x, o.y) ?: return Offset.Zero
        return Offset(r.first, r.second)
    }

    fun screenDeltaToDoc(d: Offset): Offset {
        val o = screenDeltaToOut(d)
        val r = outToDocM?.applyVector(o.x, o.y) ?: return Offset.Zero
        return Offset(r.first, r.second)
    }

    fun screenToPreCropDoc(p: Offset): Offset {
        val o = screenToOut(p)
        val r = outToPreCropM.apply(o.x, o.y)
        return Offset(r.first, r.second)
    }

    fun docToScreen(x: Float, y: Float): Offset {
        val r = docToOutM?.apply(x, y) ?: return Offset.Zero
        return Offset(originX + r.first * effScale, originY + r.second * effScale)
    }

    fun preCropDocToScreen(x: Float, y: Float): Offset {
        val r = preCropToOutM.apply(x, y)
        return Offset(originX + r.first * effScale, originY + r.second * effScale)
    }

    fun fullPreCropRect(): FloatRect {
        val (w, h) = s.transform.preCropSize(s.docW, s.docH)
        return FloatRect.xywh(0f, 0f, w, h)
    }

    fun cropCornersScreen(rect: FloatRect): List<Offset> = listOf(
        preCropDocToScreen(rect.left, rect.top),
        preCropDocToScreen(rect.right, rect.top),
        preCropDocToScreen(rect.right, rect.bottom),
        preCropDocToScreen(rect.left, rect.bottom)
    )

    fun cropHandlePoints(rect: FloatRect): Map<CropHandle, Offset> {
        val c = cropCornersScreen(rect)
        val tl = c[0]; val tr = c[1]; val br = c[2]; val bl = c[3]
        return mapOf(
            CropHandle.TOP_LEFT to tl,
            CropHandle.TOP_RIGHT to tr,
            CropHandle.BOTTOM_RIGHT to br,
            CropHandle.BOTTOM_LEFT to bl,
            CropHandle.TOP to Offset((tl.x + tr.x) / 2f, (tl.y + tr.y) / 2f),
            CropHandle.RIGHT to Offset((tr.x + br.x) / 2f, (tr.y + br.y) / 2f),
            CropHandle.BOTTOM to Offset((bl.x + br.x) / 2f, (bl.y + br.y) / 2f),
            CropHandle.LEFT to Offset((tl.x + bl.x) / 2f, (tl.y + bl.y) / 2f)
        )
    }

    fun cropHandleAt(rect: FloatRect, p: Offset): CropHandle? {
        val touch = 48f * density
        return cropHandlePoints(rect).entries
            .filter { (it.value - p).getDistance() < touch }
            .minByOrNull { (it.value - p).getDistance() }?.key
    }

    fun pointInCrop(rect: FloatRect, p: Offset): Boolean {
        val cs = cropCornersScreen(rect)
        var inside = false
        var j = 3
        for (i in 0 until 4) {
            val yi = cs[i].y; val yj = cs[j].y
            if ((yi > p.y) != (yj > p.y) &&
                p.x < (cs[j].x - cs[i].x) * (p.y - yi) / (yj - yi) + cs[i].x
            ) inside = !inside
            j = i
        }
        return inside
    }

    fun layerHandles(sel: EditLayer): Pair<List<Offset>, Offset> {
        val corners = ImageRenderer.layerDocCorners(sel, s.docW, s.docH, fonts)
            .map { docToScreen(it.first, it.second) }
        if (corners.size != 4) return Pair(emptyList(), Offset.Zero)
        val topMid = Offset((corners[0].x + corners[1].x) / 2f, (corners[0].y + corners[1].y) / 2f)
        val center = Offset((corners[0].x + corners[2].x) / 2f, (corners[0].y + corners[2].y) / 2f)
        val dir = topMid - center
        val len = hypot(dir.x, dir.y).coerceAtLeast(1f)
        val rotateHandle = topMid + Offset(dir.x / len, dir.y / len) * (28f * density)
        return Pair(corners, rotateHandle)
    }

    fun clampPan(p: Offset): Offset {
        val extraX = ((viewSize.width / 2f - PAN_KEEP_VISIBLE_PX) / effScale).coerceAtLeast(0f)
        val extraY = ((viewSize.height / 2f - PAN_KEEP_VISIBLE_PX) / effScale).coerceAtLeast(0f)
        val maxX = outW / 2f + extraX
        val maxY = outH / 2f + extraY
        return Offset(p.x.coerceIn(-maxX, maxX), p.y.coerceIn(-maxY, maxY))
    }
}

@Suppress("LongParameterList", "UnusedParameter")
internal fun pinchPanForAnchor(
    oldZoom: Float,
    factor: Float,
    prevCentroid: Offset,
    newCentroid: Offset,
    viewW: Int,
    viewH: Int,
    fit: Float,
    outW: Int,
    outH: Int,
    anchorOut: Offset
): Offset {
    val newZoom = (oldZoom * factor).coerceIn(1f, 6f)
    val newEffScale = fit * newZoom
    val panX = anchorOut.x - outW / 2f + (viewW / 2f - newCentroid.x) / newEffScale
    val panY = anchorOut.y - outH / 2f + (viewH / 2f - newCentroid.y) / newEffScale
    val extraX = ((viewW / 2f - PAN_KEEP_VISIBLE_PX) / newEffScale).coerceAtLeast(0f)
    val extraY = ((viewH / 2f - PAN_KEEP_VISIBLE_PX) / newEffScale).coerceAtLeast(0f)
    val maxX = outW / 2f + extraX
    val maxY = outH / 2f + extraY
    return Offset(panX.coerceIn(-maxX, maxX), panY.coerceIn(-maxY, maxY))
}

internal fun FloatRect.translate(dx: Float, dy: Float): FloatRect =
    FloatRect(left + dx, top + dy, right + dx, bottom + dy)

internal fun layerHitDoc(s: EditorUiState, doc: Offset, fonts: org.openfilemanager.imageedit.engine.EditorFonts): Boolean {
    val slop = 12f / s.previewScale
    for (layer in s.layers.asReversed()) {
        if (!layer.visible || !layer.isInteractiveWith(s.tool)) continue
        if (ImageRenderer.hitTest(layer, doc.x, doc.y, s.docW, s.docH, slop, fonts)) return true
    }
    return false
}

