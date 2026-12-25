@file:Suppress("MagicNumber", "ComplexCondition", "MaxLineLength")

package org.openfilemanager.imageedit.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.openfilemanager.ui.theme.Spacing
import org.openfilemanager.core.imageedit.CropHandle
import org.openfilemanager.core.imageedit.CropMath
import org.openfilemanager.core.imageedit.CutShape
import org.openfilemanager.core.imageedit.CutShapes
import org.openfilemanager.core.imageedit.FloatRect
import org.openfilemanager.imageedit.EditorCanvasController
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.LiveCut
import org.openfilemanager.imageedit.PipGestureMath
import org.openfilemanager.imageedit.engine.ImageRenderer
import org.openfilemanager.imageedit.model.CutMode
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.EditorTool
import org.openfilemanager.imageedit.model.isInteractiveWith
import org.openfilemanager.ui.theme.OfmContentColors
import kotlin.math.atan2
import kotlin.math.min

@Composable
fun EditorCanvas(
    state: EditorUiState,
    preview: Bitmap?,
    controller: EditorCanvasController,
    fonts: org.openfilemanager.imageedit.engine.EditorFonts,
    cropRect: FloatRect?,
    onCropRectChange: (FloatRect?) -> Unit,
    liveCut: LiveCut? = null
) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var loupePos by remember { mutableStateOf<Offset?>(null) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    val liveState by rememberUpdatedState(state)
    val livePreview by rememberUpdatedState(preview)
    val liveCrop by rememberUpdatedState(cropRect)
    val liveOnCropChange by rememberUpdatedState(onCropRectChange)
    val liveDensity by rememberUpdatedState(LocalDensity.current.density)
    val screenDensity = liveDensity

    fun geom(): EditorCanvasGeom {
        val outW = livePreview?.width ?: 1
        val outH = livePreview?.height ?: 1
        val s = liveState
        val fit = min(viewSize.width.toFloat() / outW, viewSize.height.toFloat() / outH)
            .coerceAtLeast(0.01f)
        return EditorCanvasGeom(outW, outH, s, zoom, pan, viewSize, fit, screenDensity, fonts)
    }

    val drawPreview = preview

    fun setZoom(target: Float) {
        val z = target.coerceIn(1f, 6f)
        if (z == zoom) return
        zoom = z
        pan = geom().clampPan(pan)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(OfmContentColors.MediaBackground)
            .onSizeChanged { viewSize = it }
            .pointerInput(Unit) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val s = liveState
                    val g0 = geom()

                    var mode = ModePanOrTap
                    var handleHit = -1
                    var handleCropHit: CropHandle? = null

                    when (s.tool) {
                        EditorTool.DRAW -> mode = if (s.drawEraser) ModeErase else ModeDraw
                        EditorTool.CUT -> mode = when (s.cutMode) {
                            CutMode.WAND -> ModePanOrTap
                            CutMode.KEEP, CutMode.ERASE -> when {
                                                                 s.cutPreview != null -> ModeCutEdit
                                s.cutShape == CutShape.FREE && s.cutPolygon -> ModePanOrTap
                                s.cutShape == CutShape.FREE -> ModeLasso
                                else -> ModeCutShape
                            }
                            else -> ModeCutBrush
                        }
                        EditorTool.CROP -> {
                            val rect = liveCrop ?: g0.fullPreCropRect()
                            handleCropHit = g0.cropHandleAt(rect, down.position)
                            mode = when (handleCropHit) {
                                null -> if (g0.pointInCrop(rect, down.position)) ModeCropMove else ModeCropNew
                                CropHandle.MOVE -> ModeCropMove
                                else -> ModeCropCorner
                            }
                        }
                        else -> {
                            val sel = s.selected?.takeIf { it.isInteractiveWith(s.tool) }
                            if (sel != null && sel !is EditLayer.Stroke) {
                                val handles = g0.layerHandles(sel)
                                // Practical density-scaled touch target (24dp radius).
                                val touch = 24f * screenDensity
                                if ((handles.second - down.position).getDistance() < touch) {
                                    mode = ModeRotate
                                } else {
                                    handleHit = handles.first.indexOfFirst { (it - down.position).getDistance() < touch }
                                    if (handleHit >= 0) mode = ModeHandle
                                }
                            }
                            if (mode == ModePanOrTap) {
                                val doc = g0.screenToDoc(down.position)
                                if (s.tool == EditorTool.SHAPES) {
                                    val hitSel = sel != null && ImageRenderer.hitTest(
                                        sel, doc.x, doc.y, s.docW, s.docH, 12f / s.previewScale, fonts
                                    )
                                    mode = if (hitSel) ModeMoveLayer else ModeShapeDraw
                                } else if (layerHitDoc(s, doc, fonts)) {
                                    mode = ModeMoveLayer
                                    controller.onCanvasTap(doc.x, doc.y)
                                }
                            }
                        }
                    }

                    var moved = false
                    var gestureStarted = false
                    var lastPos = down.position
                    var prevCentroid: Offset? = null
                    var prevSpread = 0f
                    var centerScreen = Offset.Zero
                    var startRadius = 1f
                    var startAngle = 0f
                    var startRotation = 0f
                    var startDocWidth = 1f
                    var pipCentroidDoc = Offset.Zero
                    var pipStartLayerCenter = Offset.Zero
                    val cropAnchor = g0.screenToPreCropDoc(down.position)
                    var cropStartRect = liveCrop ?: g0.fullPreCropRect()
                    var cropStartPointer = cropAnchor
                    var strokeStarted = false
                    var eraseStarted = false
                    var shapeStarted = false
                    var lassoStarted = false
                    var brushStarted = false
                    var editIndex = -1
                    var cropStarted = false

                    fun beginOnce() {
                        if (!gestureStarted) { gestureStarted = true; controller.beginGesture() }
                    }

                    fun finishActiveMode() {
                        loupePos = null
                        when (mode) {
                            ModeDraw -> if (strokeStarted) controller.onStrokeFinish()
                            ModeLasso -> if (lassoStarted) controller.onCutPathFinish()
                            ModeCutShape -> if (shapeStarted) controller.onCutPathFinish()
                            ModeCutEdit -> Unit
                            ModeCutBrush -> if (brushStarted) controller.onCutBrushFinish()
                            ModeShapeDraw -> if (shapeStarted) {
                                if (moved) controller.onShapeDragFinish() else controller.cancelLive()
                            }
                            ModeMoveLayer, ModeHandle, ModeRotate, ModePipPinch ->
                                if (gestureStarted) controller.endGesture()
                            ModeCropCorner, ModeCropMove, ModeCropNew -> {}
                            else -> {}
                        }
                        strokeStarted = false
                        lassoStarted = false
                        brushStarted = false
                        shapeStarted = false
                        gestureStarted = false
                        cropStarted = false
                    }

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.size >= 2) {
                            if (mode != ModePinch && mode != ModePipPinch) {
                                finishActiveMode()
                                val gNow = geom()
                                val selLayer = s.selected
                                val pinchCentroid = (pressed[0].position + pressed[1].position) / 2f
                                val inside = s.tool == EditorTool.IMAGE && selLayer != null &&
                                    selLayer is EditLayer.Image &&
                                    pressed.all {
                                        val d = gNow.screenToDoc(it.position)
                                        ImageRenderer.hitTest(
                                            selLayer, d.x, d.y,
                                            s.docW, s.docH, 24f / s.previewScale, fonts
                                        )
                                    }
                                mode = if (inside) ModePipPinch else ModePinch
                                if (mode == ModePipPinch) {
                                    controller.beginGesture()
                                    gestureStarted = true
                                    startRadius = (pressed[0].position - pressed[1].position).getDistance()
                                    val v0 = pressed[1].position - pressed[0].position
                                    startAngle = PipGestureMath.fingerVectorAngle(v0.x, v0.y)
                                    startRotation = selLayer?.rotation ?: 0f
                                    startDocWidth = (selLayer as? EditLayer.Image)?.docWidth ?: 1f
                                    val cd = gNow.screenToDoc(pinchCentroid)
                                    pipCentroidDoc = Offset(cd.x, cd.y)
                                    pipStartLayerCenter = Offset(
                                        selLayer?.centerX ?: 0f, selLayer?.centerY ?: 0f
                                    )
                                }
                            }
                            val c = (pressed[0].position + pressed[1].position) / 2f
                            val spread = (pressed[0].position - pressed[1].position).getDistance()
                            if (mode == ModePipPinch) {
                                if (prevSpread > 0f && spread > 0f && startRadius > 0f) {
                                    val scale = (spread / startRadius).coerceIn(0.25f, 4f)
                                    val v = pressed[1].position - pressed[0].position
                                    val angle = PipGestureMath.fingerVectorAngle(v.x, v.y)
                                    val rot = PipGestureMath.rotationFromGesture(startRotation, startAngle, angle)
                                    val minDoc = 16f * screenDensity / s.previewScale.coerceAtLeast(0.01f)
                                    val sel = liveState.selected as? EditLayer.Image
                                    if (sel != null) {
                                        val newW = (startDocWidth * scale).coerceAtLeast(minDoc)
                                        val cc = geom().screenToDoc(c)
                                        // Translate the layer by the centroid delta instead of
                                        // snapping its center to the current centroid, which made
                                        // the layer jump when the pinch didn't start on its center.
                                        val newCenterX = PipGestureMath.pipPinchDelta(
                                            pipCentroidDoc.x, cc.x, pipStartLayerCenter.x
                                        )
                                        val newCenterY = PipGestureMath.pipPinchDelta(
                                            pipCentroidDoc.y, cc.y, pipStartLayerCenter.y
                                        )
                                        controller.onLayerGeo(
                                            newCenterX, newCenterY,
                                            newW / startDocWidth.coerceAtLeast(0.01f), rot
                                        )
                                    }
                                }
                            } else if (prevSpread > 0f && spread > 0f) {
                                val factor = (spread / prevSpread).coerceIn(0.6f, 1.7f)
                                val gBefore = geom()
                                val oldZoom = zoom
                                val anchorOut = gBefore.screenToOut(prevCentroid ?: c)
                                zoom = (zoom * factor).coerceIn(1f, 6f)
                                pan = pinchPanForAnchor(
                                    oldZoom = oldZoom,
                                    factor = factor,
                                    prevCentroid = prevCentroid ?: c,
                                    newCentroid = c,
                                    viewW = gBefore.viewSize.width,
                                    viewH = gBefore.viewSize.height,
                                    fit = gBefore.fit,
                                    outW = gBefore.outW,
                                    outH = gBefore.outH,
                                    anchorOut = anchorOut
                                )
                            }
                            prevCentroid = c
                            prevSpread = spread
                            event.changes.forEach { it.consume() }
                            continue
                        }
                        val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                            ?: break
                        val released = !change.pressed
                        if (released && pressed.isEmpty() && (mode == ModePinch || mode == ModePipPinch)) break

                        val pos = change.position
                        val delta = pos - lastPos
                        if ((pos - down.position).getDistance() > touchSlop) moved = true
                        lastPos = pos

                        // Only the cut tool shows the magnifier; pinch and corner
                        // editing (ModeCutEdit) must not leave a stale loupe.
                        loupePos = if (s.tool == EditorTool.CUT &&
                            mode != ModeCutEdit && mode != ModePinch && mode != ModePipPinch
                        ) pos else null
                        val continuous = mode == ModeDraw || mode == ModeErase || mode == ModeLasso ||
                            mode == ModeShapeDraw || mode == ModeCropNew || mode == ModePinch || mode == ModePipPinch ||
                            mode == ModeCutShape || mode == ModeCutBrush
                        if (!moved && !continuous) {
                            change.consume()
                            if (released) break else continue
                        }

                        val g = geom()
                        when (mode) {
                            ModeDraw -> {
                                val start = !strokeStarted
                                strokeStarted = true
                                if (start) gestureStarted = true
                                val doc = g.screenToDoc(pos)
                                controller.onStrokePoint(doc.x, doc.y, start)
                            }
                            ModeLasso -> {
                                val start = !lassoStarted
                                lassoStarted = true
                                val doc = g.screenToDoc(pos)
                                controller.onCutPathPoint(doc.x, doc.y, start)
                            }
                            ModeCutEdit -> {
                                if (editIndex < 0) {
                                    val doc = g.screenToDoc(pos)
                                    editIndex = org.openfilemanager.core.imageedit.CutShapes.nearestPoint(
                                        s.cutPreview?.points ?: emptyList(), doc.x, doc.y,
                                        32f * g.density / (s.previewScale.coerceAtLeast(0.01f) * g.effScale.coerceAtLeast(0.01f))
                                    )
                                }
                                if (editIndex >= 0) {
                                    val doc = g.screenToDoc(pos)
                                    controller.onCutEditMovePoint(editIndex, doc.x, doc.y)
                                }
                            }
                            ModeCutShape -> {
                                val start = !shapeStarted
                                shapeStarted = true
                                if (start) gestureStarted = true
                                val a = g.screenToDoc(down.position)
                                val b = g.screenToDoc(pos)
                                controller.onCutShapePoints(CutShapes.polygon(s.cutShape, a.x, a.y, b.x, b.y))
                            }
                            ModeCutBrush -> {
                                val start = !brushStarted
                                brushStarted = true
                                val doc = g.screenToDoc(pos)
                                controller.onCutBrushPoint(doc.x, doc.y, start)
                            }
                            ModeErase -> {
                                val start = !eraseStarted
                                eraseStarted = true
                                val doc = g.screenToDoc(pos)
                                controller.onEraseStrokeAt(doc.x, doc.y, start)
                            }
                            ModeMoveLayer -> {
                                beginOnce()
                                val d = g.screenDeltaToDoc(delta)
                                controller.onLayerMove(d.x, d.y)
                            }
                            ModeHandle, ModeRotate -> {
                                val sel = s.selected
                                if (sel != null) {
                                    if (!gestureStarted) {
                                        beginOnce()
                                        centerScreen = g.docToScreen(sel.centerX, sel.centerY)
                                        startRadius = (down.position - centerScreen).getDistance().coerceAtLeast(8f)
                                        startAngle = atan2(
                                            down.position.y - centerScreen.y,
                                            down.position.x - centerScreen.x
                                        )
                                        startRotation = sel.rotation
                                    }
                                    val r = (pos - centerScreen).getDistance().coerceAtLeast(1f)
                                    val ang = atan2(pos.y - centerScreen.y, pos.x - centerScreen.x)
                                    val scale = if (mode == ModeRotate) 1f else r / startRadius
                                    val rotation = PipGestureMath.rotationFromGesture(startRotation, startAngle, ang)
                                    controller.onLayerGeo(sel.centerX, sel.centerY, scale, rotation)
                                }
                            }
                            ModeShapeDraw -> {
                                val start = !shapeStarted
                                shapeStarted = true
                                if (start) gestureStarted = true
                                val doc = g.screenToDoc(pos)
                                controller.onShapeDrag(doc.x, doc.y, start)
                            }
                            ModeCropCorner -> {
                                if (!cropStarted) { cropStarted = true; cropStartRect = liveCrop ?: g.fullPreCropRect() }
                                val h = handleCropHit ?: CropHandle.BOTTOM_RIGHT
                                val doc = g.screenToPreCropDoc(pos)
                                val locked = liveState.cropSession?.lockedRatio
                                liveOnCropChange(
                                    CropMath.resizeCrop(
                                        cropStartRect, h, doc.x, doc.y,
                                        g.fullPreCropRect(),
                                        locked
                                    )
                                )
                            }
                            ModeCropMove -> {
                                if (!cropStarted) {
                                    cropStarted = true
                                    cropStartRect = liveCrop ?: g.fullPreCropRect()
                                    cropStartPointer = g.screenToPreCropDoc(down.position)
                                }
                                val p = g.screenToPreCropDoc(pos)
                                val dx = p.x - cropStartPointer.x
                                val dy = p.y - cropStartPointer.y
                                val moved_ = cropStartRect.translate(dx, dy)
                                liveOnCropChange(moved_.clampedKeepingSizeWithScale(
                                    g.fullPreCropRect().width, g.fullPreCropRect().height
                                ).first)
                            }
                            ModeCropNew -> {
                                if (!cropStarted) { cropStarted = true }
                                val doc = g.screenToPreCropDoc(pos)
                                liveOnCropChange(
                                    FloatRect(
                                        minOf(cropAnchor.x, doc.x), minOf(cropAnchor.y, doc.y),
                                        maxOf(cropAnchor.x, doc.x), maxOf(cropAnchor.y, doc.y)
                                    ).coerceIn(g.fullPreCropRect().width, g.fullPreCropRect().height)
                                )
                            }
                            ModePanOrTap -> pan = g.clampPan(pan - g.screenDeltaToOut(delta))
                        }
                        change.consume()
                        if (released) break
                    }

                    finishActiveMode()
                    val isTap = !moved && mode != ModePinch && mode != ModeDraw && mode != ModeErase && mode != ModeLasso &&
                        mode != ModeCutEdit &&
                        mode != ModeShapeDraw && !cropStarted
                    if (mode == ModeShapeDraw && !moved) {
                        val doc = geom().screenToDoc(down.position)
                        controller.onCanvasTap(doc.x, doc.y)
                    }
                    if (isTap && mode == ModePanOrTap) {
                        val g = geom()
                        val doc = g.screenToDoc(down.position)
                        if (s.tool == EditorTool.CUT) {
                            val st = liveState
                            if (st.cutPreview == null) {
                                if (st.cutPolygon && st.cutShape == CutShape.FREE &&
                                    (st.cutMode == CutMode.KEEP || st.cutMode == CutMode.ERASE)) {
                                    controller.onCutPolygonTap(doc.x, doc.y)
                                } else {
                                    controller.onCutTap(doc.x, doc.y)
                                }
                            }
                        } else controller.onCanvasTap(doc.x, doc.y)
                    }
                }
            }
    ) {
        val textMeasurer = rememberTextMeasurer()
        Canvas(Modifier.fillMaxSize()) {
            drawEditorFrame(drawPreview, liveState, cropRect, liveCut, ::geom, textMeasurer, loupePos)
        }
        ZoomControls(
            zoom = zoom,
            panned = pan != Offset.Zero,
            onZoom = { setZoom(it) },
            onReset = { zoom = 1f; pan = Offset.Zero },
            modifier = Modifier.align(Alignment.TopCenter).padding(top = Spacing.sm)
        )
    }

}

