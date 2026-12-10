package org.openfilemanager.imageedit

import kotlinx.coroutines.flow.MutableStateFlow
import org.openfilemanager.core.imageedit.CutAlgorithms
import org.openfilemanager.imageedit.model.CutOp
import org.openfilemanager.core.imageedit.CutShapes
import org.openfilemanager.core.imageedit.FloatRect
import org.openfilemanager.imageedit.engine.EditorFonts
import org.openfilemanager.imageedit.model.CutMode
import org.openfilemanager.core.imageedit.CutShape
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.ShapeKind
import org.openfilemanager.imageedit.model.acceptsFeather
import org.openfilemanager.imageedit.model.acceptsTolerance
import org.openfilemanager.imageedit.model.withFeather
import org.openfilemanager.imageedit.model.withTolerance
import java.util.concurrent.atomic.AtomicLong

/**
 * Live gesture handling (cut/brush/stroke/shape/canvas) for the image
 * editor (extracted from ImageEditorViewModel; behavior unchanged).
 */
internal class LiveGestures(
    private val state: MutableStateFlow<EditorUiState>,
    private val mutate: (Boolean, (EditorUiState) -> EditorUiState) -> Unit,
    private val history: ImageEditHistory<Snapshot>,
    private val snapshotOf: (EditorUiState) -> Snapshot,
    private val refreshFlags: (EditorUiState) -> EditorUiState,
    private val fonts: EditorFonts,
    private val idGen: AtomicLong,
    private val pipeline: RenderPipeline,
    private val liveCut: MutableStateFlow<LiveCut?>
) {
    private var gestureLayer: EditLayer? = null
    private var brushPoints: List<Pair<Float, Float>>? = null

    fun beginGesture() {
        val s = state.value
        history.beginGesture(snapshotOf(s))
        gestureLayer = s.selected
    }

    fun endGesture() {
        history.endGesture()
        gestureLayer = null
        state.value = refreshFlags(state.value)
    }


    fun setCutSettings(mode: CutMode? = null, shape: CutShape? = null) {
        val cur = state.value
        state.value = cur.copy(cutMode = mode ?: cur.cutMode, cutShape = shape ?: cur.cutShape)
        if (mode != null || shape != null) clearLive()
    }

    fun setCutBrush(sizeScreenPx: Float? = null, hardness: Int? = null) {
        val cur = state.value
        state.value = cur.copy(
            cutBrushScreenPx = (sizeScreenPx ?: cur.cutBrushScreenPx).coerceIn(4f, 300f),
            cutBrushHardness = (hardness ?: cur.cutBrushHardness).coerceIn(0, 100)
        )
    }

    fun resetCut() {
        if (state.value.cutOps.isEmpty()) return
        mutate(true) { it.copy(cutOps = emptyList()) }
    }

    fun removeLastCut() {
        if (state.value.cutOps.isEmpty()) return
        mutate(true) { it.copy(cutOps = it.cutOps.dropLast(1)) }
    }

    fun autoRemoveBackground() {
        mutate(true) { it.copy(cutOps = it.cutOps + CutOp.AutoBg(it.cutTolerance, it.cutEdge, it.cutFeather)) }
    }

    fun setCutTuning(tolerance: Int? = null, edgeStop: Int? = null, feather: Int? = null) {
        val cur = state.value
        val newTol = (tolerance ?: cur.cutTolerance).coerceIn(0, 100)
        val newEdge = (edgeStop ?: cur.cutEdge).coerceIn(0, 100)
        val newFeather = (feather ?: cur.cutFeather).coerceIn(0, 100)
        mutate(false) { st ->
            val last = st.cutOps.lastOrNull()
            val retuned = last?.let { op ->
                when {
                    op.acceptsTolerance -> op.withTolerance(newTol, newEdge).withFeather(newFeather)
                    op.acceptsFeather -> op.withFeather(newFeather)
                    else -> op
                }
            }
            st.copy(
                cutTolerance = newTol, cutEdge = newEdge, cutFeather = newFeather,
                cutOps = if (retuned != null && retuned != last) st.cutOps.dropLast(1) + retuned else st.cutOps
            )
        }
    }

    fun onCutTap(docX: Float, docY: Float) {
        val s = state.value
        if (docX < 0f || docY < 0f || docX > s.docW || docY > s.docH) return
        mutate(true) { it.copy(cutOps = it.cutOps + CutOp.Wand(docX, docY, it.cutTolerance, it.cutEdge, it.cutFeather)) }
    }

    fun onCutPathPoint(docX: Float, docY: Float, start: Boolean) {
        val s = state.value
        val cur = liveCut.value
        liveCut.value = if (start || cur == null) {
            LiveCut(s.cutMode, listOf(Pair(docX, docY)))
        } else {
            cur.copy(points = cur.points + Pair(docX, docY))
        }
        pipeline.requestRender()
    }

    fun onCutShapePoints(points: List<Pair<Float, Float>>) {
        liveCut.value = LiveCut(state.value.cutMode, points)
        pipeline.requestRender()
    }

    fun onCutPathFinish() {
        val live = liveCut.value
        liveCut.value = null
        val s = state.value
        if (live == null) { pipeline.requestRender(); return }
        val pts = CutAlgorithms.smoothClosed(
            CutAlgorithms.thinOut(live.points, 1.5f / s.previewScale, { it.first }, { it.second })
        )
        if (!CutShapes.isValid(pts, 2f)) { pipeline.requestRender(); return }
        val op: CutOp = if (live.mode == CutMode.ERASE) CutOp.Erase(pts, s.cutFeather) else CutOp.Keep(pts, s.cutFeather)
        mutate(true) { st ->
            var t = st.transform
            val plain = t.quarterTurns % 4 == 0 && t.freeRotation == 0f && !t.flipH && !t.flipV && t.crop == null
            if (op is CutOp.Keep && plain) {
                val l = pts.minOf { it.first }.coerceIn(0f, st.docW)
                val r = pts.maxOf { it.first }.coerceIn(0f, st.docW)
                val tp = pts.minOf { it.second }.coerceIn(0f, st.docH)
                val b = pts.maxOf { it.second }.coerceIn(0f, st.docH)
                if (r - l >= 2f && b - tp >= 2f) t = t.withCrop(FloatRect(l, tp, r, b))
            }
            st.copy(cutOps = st.cutOps + op, transform = t)
        }
    }

    fun onCutBrushPoint(docX: Float, docY: Float, start: Boolean) {
        val s = state.value
        if (start || brushPoints == null) brushPoints = listOf(Pair(docX, docY))
        else brushPoints = brushPoints!! + Pair(docX, docY)
        publishLiveBrush()
        pipeline.requestRender()
    }

    private fun publishLiveBrush() {
        val s = state.value
        val pts = brushPoints ?: return
        val w = s.cutBrushScreenPx / s.previewScale
        pipeline.liveCutOp = when (s.cutMode) {
            CutMode.ERASER -> CutOp.EraseStroke(pts, w, s.cutBrushHardness)
            CutMode.RESTORE -> CutOp.Restore(pts, w, s.cutBrushHardness)
            CutMode.MOSAIC -> CutOp.Pixelate(pts, w)
            else -> null
        }
        liveCut.value = LiveCut(s.cutMode, pts, s.cutBrushScreenPx)
    }

    fun onCutBrushFinish() {
        val op = pipeline.liveCutOp
        pipeline.liveCutOp = null
        brushPoints = null
        liveCut.value = null
        if (op != null) mutate(true) { it.copy(cutOps = it.cutOps + op) } else pipeline.requestRender()
    }


    fun onCanvasTap(docX: Float, docY: Float) {
        val s = state.value
        val hit = layerHit(docX, docY, s, fonts)
        if (hit != s.selectedLayerId) {
            state.value = state.value.copy(selectedLayerId = hit)
        }
    }

    fun onLayerMove(deltaDocX: Float, deltaDocY: Float) {
        if (state.value.selectedLayerId == null) return
        mutate(false) { s ->
            s.copy(layers = s.layers.map { it.movedBy(deltaDocX, deltaDocY, s.selectedLayerId) })
        }
    }

    fun onLayerGeo(centerX: Float, centerY: Float, scale: Float, rotation: Float) {
        val base = gestureLayer ?: state.value.selected ?: return
        val safeScale = scale.coerceAtLeast(0.05f)
        mutate(false) { s ->
            val moved = when (base) {
                is EditLayer.Text -> base.copy(
                    centerX = centerX, centerY = centerY, rotation = rotation,
                    fontSizePx = (base.fontSizePx * safeScale).coerceAtLeast(8f)
                )
                is EditLayer.Image -> base.copy(
                    centerX = centerX, centerY = centerY, rotation = rotation,
                    docWidth = (base.docWidth * safeScale).coerceAtLeast(16f),
                    docHeight = base.docHeight?.let { (it * safeScale).coerceAtLeast(16f) }
                )
                is EditLayer.Shape -> {
                    val cx = (base.x1 + base.x2) / 2f
                    val cy = (base.y1 + base.y2) / 2f
                    base.copy(
                        centerX = centerX, centerY = centerY, rotation = rotation,
                        x1 = centerX + (base.x1 - cx) * safeScale,
                        y1 = centerY + (base.y1 - cy) * safeScale,
                        x2 = centerX + (base.x2 - cx) * safeScale,
                        y2 = centerY + (base.y2 - cy) * safeScale
                    )
                }
                is EditLayer.Stroke -> base
            }
            s.copy(layers = s.layers.map { if (it.id == base.id) moved else it })
        }
    }

    fun onEraseStrokeAt(docX: Float, docY: Float, start: Boolean) {
        if (start) history.beginOneShot()
        val s = state.value
        val hit = layerHit(docX, docY, s, fonts) ?: return
        val layer = s.layers.firstOrNull { it.id == hit } as? EditLayer.Stroke ?: return
        history.recordOneShot(snapshotOf(s))
        mutate(false) { st ->
            st.copy(layers = st.layers.filterNot { it.id == layer.id })
        }
    }

    @Volatile var liveStroke: EditLayer.Stroke? = null
    @Volatile var liveShape: EditLayer.Shape? = null

    fun onStrokePoint(docX: Float, docY: Float, start: Boolean) {
        val s = state.value
        if (start) {
            val w = s.drawWidthScreenPx / s.previewScale
            liveStroke = EditLayer.Stroke(
                id = -1, centerX = 0f, centerY = 0f,
                points = listOf(Pair(docX, docY)),
                color = s.drawColor, widthPx = w, style = s.drawStyle
            )
        } else {
            liveStroke = liveStroke?.let { it.copy(points = it.points + Pair(docX, docY)) }
        }
        pipeline.requestRender()
    }

    fun onStrokeFinish() {
        val stroke = liveStroke
        liveStroke = null
        if (stroke != null && stroke.points.isNotEmpty()) {
            val cx = stroke.points.sumOf { it.first.toDouble() } / stroke.points.size
            val cy = stroke.points.sumOf { it.second.toDouble() } / stroke.points.size
            mutate(true) { s ->
                s.copy(layers = s.layers + stroke.copy(id = idGen.getAndIncrement(), centerX = cx.toFloat(), centerY = cy.toFloat()))
            }
        } else pipeline.requestRender()
    }

    fun onShapeDrag(docX: Float, docY: Float, start: Boolean) {
        val s = state.value
        if (start) {
            liveShape = EditLayer.Shape(
                id = -1, centerX = 0f, centerY = 0f,
                kind = s.shapeKind,
                x1 = docX, y1 = docY, x2 = docX, y2 = docY,
                strokeColor = s.shapeStrokeColor,
                fillColor = s.shapeFillColor,
                strokeWidthPx = s.shapeWidthScreenPx / s.previewScale,
                bubbleText = if (s.shapeKind == ShapeKind.BUBBLE) "" else null
            )
        } else {
            val ls = liveShape
            if (ls != null) {
                var x2 = docX
                var y2 = docY
                if (ls.kind == ShapeKind.SQUARE || ls.kind == ShapeKind.CIRCLE) {
                    val dx = docX - ls.x1
                    val dy = docY - ls.y1
                    val side = kotlin.math.max(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    x2 = ls.x1 + if (dx < 0f) -side else side
                    y2 = ls.y1 + if (dy < 0f) -side else side
                }
                liveShape = ls.copy(x2 = x2, y2 = y2)
            }
        }
        pipeline.requestRender()
    }

    fun onShapeDragFinish() {
        val shape = liveShape
        liveShape = null
        val tooSmall = shape != null &&
            kotlin.math.hypot((shape.x2 - shape.x1).toDouble(), (shape.y2 - shape.y1).toDouble()) < 8f
        if (shape != null && !tooSmall) {
            val cx = (shape.x1 + shape.x2) / 2f
            val cy = (shape.y1 + shape.y2) / 2f
            mutate(true) { s ->
                s.copy(
                    layers = s.layers + shape.copy(id = idGen.getAndIncrement(), centerX = cx, centerY = cy),
                    selectedLayerId = null
                )
            }
        } else pipeline.requestRender()
    }

    fun cancelLive() = clearLive()

    fun clearLive() {
        liveStroke = null
        liveShape = null
        pipeline.liveCutOp = null
        brushPoints = null
        liveCut.value = null
        pipeline.requestRender()
    }


}
