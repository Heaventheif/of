@file:Suppress("MagicNumber", "MaxLineLength")

package org.openfilemanager.imageedit

import org.openfilemanager.core.imageedit.ImageTransform
import kotlinx.coroutines.flow.MutableStateFlow
import org.openfilemanager.core.imageedit.CutAlgorithms
import org.openfilemanager.imageedit.model.CutOp
import org.openfilemanager.core.imageedit.CutShapes
import org.openfilemanager.core.imageedit.FloatRect
import org.openfilemanager.imageedit.engine.EditorFonts
import org.openfilemanager.imageedit.model.CutBackdrop
import org.openfilemanager.imageedit.model.CutCombine
import org.openfilemanager.imageedit.model.CutMode
import org.openfilemanager.core.imageedit.CutShape
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.ShapeKind
import org.openfilemanager.imageedit.model.acceptsFeather
import org.openfilemanager.imageedit.model.acceptsTolerance
import org.openfilemanager.imageedit.model.storedCombine
import org.openfilemanager.imageedit.model.replaceCutOps
import org.openfilemanager.imageedit.model.AUTO_MASK_COMBINE
import org.openfilemanager.imageedit.model.withChoke
import org.openfilemanager.imageedit.model.withFeather
import org.openfilemanager.imageedit.model.withTolerance
import java.util.concurrent.atomic.AtomicLong

/** Only freehand paths are smoothed; geometric shapes keep sharp corners. */
internal fun shouldSmoothCutShape(shape: CutShape): Boolean = shape == CutShape.FREE

/**
 * Live gesture handling (cut/brush/stroke/shape/canvas) for the image
 * editor (extracted from ImageEditorViewModel; behavior unchanged).
 */
@Suppress("LongParameterList")
internal class LiveGestures(
    private val state: MutableStateFlow<EditorUiState>,
    private val mutate: (Boolean, (EditorUiState) -> EditorUiState) -> Unit,
    private val history: ImageEditHistory<Snapshot>,
    private val snapshotOf: (EditorUiState) -> Snapshot,
    private val refreshFlags: (EditorUiState) -> EditorUiState,
    private val fonts: EditorFonts,
    private val idGen: AtomicLong,
    private val pipeline: RenderPipeline,
    private val liveCut: MutableStateFlow<LiveCut?>,
    private val clockMs: () -> Long = { android.os.SystemClock.uptimeMillis() },
    private val density: () -> Float = { 1f }
) {
    private var gestureLayer: EditLayer? = null
    private val cutPathBuffer = ArrayList<Pair<Float, Float>>()
    private var cutPathLastPublishAt = 0L
    private val brushBuffer = ArrayList<Pair<Float, Float>>()
    private var brushLastPublishAt = 0L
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

    /**
     * Drops the crop a removed Keep cut applied; a crop the user changed since
     * stays. The cut stores the crop it set ([CutOp.Keep.autoCrop]), so this is
     * an identity check and not a guess from the drawn bounds.
     */
    @Suppress("ReturnCount")
    private fun withoutAutoCrop(s: EditorUiState, removed: List<CutOp>): ImageTransform {
        val crop = s.transform.crop ?: return s.transform
        val automatic = removed.filterIsInstance<CutOp.Keep>().any { op ->
            op.autoCrop?.let { sameCrop(crop, it) } == true
        }
        if (!automatic) return s.transform
        val earlier = s.cutOps.dropLast(removed.size).filterIsInstance<CutOp.Keep>()
            .lastOrNull { it.autoCrop != null }?.autoCrop
        return s.transform.copy(crop = earlier)
    }

    private fun sameCrop(a: FloatRect, b: FloatRect): Boolean =
        kotlin.math.abs(a.left - b.left) < 0.5f && kotlin.math.abs(a.top - b.top) < 0.5f &&
            kotlin.math.abs(a.right - b.right) < 0.5f && kotlin.math.abs(a.bottom - b.bottom) < 0.5f

    fun resetCut() {
        if (state.value.cutOps.isEmpty()) return
        mutate(true) { it.copy(cutOps = emptyList(), transform = withoutAutoCrop(it, it.cutOps)) }
    }

    fun removeLastCut() {
        if (state.value.cutOps.isEmpty()) return
        mutate(true) { it.copy(cutOps = it.cutOps.dropLast(1), transform = withoutAutoCrop(it, it.cutOps.takeLast(1))) }
    }

    /** Swaps the transparent and kept regions of everything cut so far. */
    fun invertCut() {
        if (state.value.cutOps.isEmpty()) return
        val hadOps = true
        mutate(hadOps) { it.copy(cutOps = it.cutOps + CutOp.Invert) }
    }

    fun setWandGlobal(global: Boolean) {
        state.value = state.value.copy(cutWandGlobal = global)
    }

    /** Preview-only backdrop; never part of the exported image. */
    fun setCutBackdrop(backdrop: CutBackdrop) {
        state.value = state.value.copy(cutBackdrop = backdrop)
    }

    fun autoRemoveBackground() {
        // Auto background always erases; the Keep chip's ADD would restore the backdrop.
        mutate(true) { it.copy(cutOps = it.cutOps + CutOp.AutoBg(it.cutTolerance, it.cutEdge, it.cutFeather, it.cutChoke, combine = AUTO_MASK_COMBINE)) }
    }

    fun setCutTuning(tolerance: Int? = null, edgeStop: Int? = null, feather: Int? = null, choke: Int? = null) {
        val cur = state.value
        val newTol = (tolerance ?: cur.cutTolerance).coerceIn(0, 100)
        val newEdge = (edgeStop ?: cur.cutEdge).coerceIn(0, 100)
        val newFeather = (feather ?: cur.cutFeather).coerceIn(0, 100)
        val newChoke = (choke ?: cur.cutChoke).coerceIn(-8, 8)
        mutate(false) { st ->
            val last = st.cutOps.lastOrNull()
            val retuned = last?.let { op ->
                when {
                    op.acceptsTolerance -> op.withTolerance(newTol, newEdge).withFeather(newFeather).withChoke(newChoke)
                    op.acceptsFeather -> op.withFeather(newFeather)
                    else -> op
                }
            }
            st.copy(
                cutTolerance = newTol, cutEdge = newEdge, cutFeather = newFeather, cutChoke = newChoke,
                cutOps = if (retuned != null && retuned != last) st.cutOps.dropLast(1) + retuned else st.cutOps
            )
        }
    }

    fun onCutTap(docX: Float, docY: Float) {
        val s = state.value
        if (docX < 0f || docY < 0f || docX > s.docW || docY > s.docH) return
        mutate(true) {
            it.copy(
                cutOps = it.cutOps + CutOp.Wand(
                    docX, docY, it.cutTolerance, it.cutEdge, it.cutFeather, it.cutChoke, it.cutWandGlobal,
                    combine = AUTO_MASK_COMBINE
                )
            )
        }
    }

    fun onCutPathPoint(docX: Float, docY: Float, start: Boolean) {
        val s = state.value
        if (start) {
            cutPathBuffer.clear()
            cutPathBuffer.add(Pair(docX, docY))
            cutPathLastPublishAt = clockMs()
            liveCut.value = LiveCut(s.cutMode, cutPathBuffer.toList())
        } else {
            cutPathBuffer.add(Pair(docX, docY))
            val now = clockMs()
            if (now - cutPathLastPublishAt >= STROKE_PUBLISH_MS) {
                cutPathLastPublishAt = now
                liveCut.value = LiveCut(s.cutMode, cutPathBuffer.toList())
            }
        }
        pipeline.requestRender()
    }

    fun onCutShapePoints(points: List<Pair<Float, Float>>) {
        liveCut.value = LiveCut(state.value.cutMode, points)
        pipeline.requestRender()
    }

    fun onCutPathFinish() {
        if (cutPathBuffer.isNotEmpty()) {
            liveCut.value = LiveCut(state.value.cutMode, cutPathBuffer.toList())
        }
        val live = liveCut.value
        liveCut.value = null
        val pts = if (live != null) live.points else cutPathBuffer.toList()
        cutPathBuffer.clear()
        if (pts.isEmpty()) { pipeline.requestRender(); return }
        // Simplify first so corners stay where they were drawn; round only freehand paths.
        val smooth = shouldSmoothCutShape(state.value.cutShape)
        commitCut(pts, if (live != null) live.mode else state.value.cutMode, smooth = smooth)
    }

    /**
     * Applies one closed shape as a cut. [smooth] rounds the drawn path; the
     * polygon lasso keeps its corners as the user tapped them.
     */
    @Suppress("CyclomaticComplexMethod", "ComplexCondition")
    private fun commitCut(points: List<Pair<Float, Float>>, mode: CutMode, smooth: Boolean) {
        val s = state.value
        val simplified = CutAlgorithms.simplify(points, 1.5f / s.previewScale)
        val pts = if (smooth) CutAlgorithms.smoothClosed(simplified, iterations = 1) else simplified
        if (!CutShapes.isValid(pts, 2f) || CutAlgorithms.polygonArea(pts) < 4f) { pipeline.requestRender(); return }
        // "Subtract" draws the area away instead of keeping it.
        val removes = mode == CutMode.ERASE || (mode == CutMode.KEEP && s.cutCombine == CutCombine.SUBTRACT)
        val combine = storedCombine(s.cutCombine, removes, s.cutOps)
        val op: CutOp = if (removes) CutOp.Erase(pts, s.cutFeather, combine) else CutOp.Keep(pts, s.cutFeather, null, combine)
        mutate(true) { st ->
            var t = st.transform
            var result = op
            // Adding to a selection must not trim the canvas to the new shape
            // only: it grows the automatic crop, and leaves a manual one alone.
            val adds = op is CutOp.Keep && op.combine == CutCombine.ADD
            val autoCrop = st.cutOps.filterIsInstance<CutOp.Keep>().lastOrNull { it.autoCrop != null }?.autoCrop
            val current = st.transform.crop
            val growable = current != null && autoCrop != null && sameCrop(current, autoCrop)
            if (op is CutOp.Keep && st.cutAutoTrim && (!adds || growable)) {
                // Leave room for the feathered edge so the trim does not cut it flat.
                val pad = 1.5f * CutAlgorithms.featherRadius(s.cutFeather, maxOf(st.docW, st.docH).toInt())
                val l = pts.minOf { it.first }
                val r = pts.maxOf { it.first }
                val tp = pts.minOf { it.second }
                val b = pts.maxOf { it.second }
                // Transform the doc-space bounds into pre-crop space so trimming
                // also works for rotated / flipped / already-cropped frames.
                val preM = t.preCropMatrix(st.docW, st.docH)
                val preCorners = listOf(
                    preM.apply(l, tp), preM.apply(r, tp),
                    preM.apply(r, b), preM.apply(l, b)
                )
                val preL = (preCorners.minOf { it.first } - pad).coerceAtLeast(0f)
                val preR = (preCorners.maxOf { it.first } + pad)
                val preT = (preCorners.minOf { it.second } - pad).coerceAtLeast(0f)
                val preB = (preCorners.maxOf { it.second } + pad)
                val (preW, preH) = t.preCropSize(st.docW, st.docH)
                val cl = preL.coerceIn(0f, preW)
                val cr = preR.coerceIn(0f, preW)
                val ct = preT.coerceIn(0f, preH)
                val cb = preB.coerceIn(0f, preH)
                if (cr - cl >= 2f && cb - ct >= 2f) {
                    val own = FloatRect(cl, ct, cr, cb)
                    val crop = if (adds && current != null) {
                        FloatRect(
                            minOf(own.left, current.left), minOf(own.top, current.top),
                            maxOf(own.right, current.right), maxOf(own.bottom, current.bottom)
                        )
                    } else own
                    t = t.withCrop(crop)
                    result = op.copy(autoCrop = crop, combine = op.combine)
                }
            }
            val ops = replaceCutOps(st.cutOps, result, st.cutCombine == CutCombine.REPLACE)
            st.copy(cutOps = ops, transform = t)
        }
    }


    fun setCutCombine(mode: CutCombine) {
        state.value = state.value.copy(cutCombine = mode)
    }

    fun setCutAutoTrim(enabled: Boolean) {
        state.value = state.value.copy(cutAutoTrim = enabled)
    }

    /** Turns the tap-to-add-corners lasso on or off and drops a half-drawn shape. */
    fun setCutPolygon(enabled: Boolean) {
        state.value = state.value.copy(
            cutPolygon = enabled,
            cutPolygonPoints = emptyList(),
            cutPreview = null
        )
        pipeline.requestRender()
    }

    fun onCutPolygonTap(docX: Float, docY: Float) {
        val s = state.value
        if (docX < 0f || docY < 0f || docX > s.docW || docY > s.docH) return
        val pts = s.cutPolygonPoints
        val radius = 18f * density() / s.previewScale.coerceAtLeast(0.01f)
        if (CutShapes.closesPolygon(pts, docX, docY, radius)) {
            startCutEdit(pts)
            return
        }
        state.value = s.copy(cutPolygonPoints = pts + Pair(docX, docY))
        pipeline.requestRender()
    }

    fun undoCutPolygonPoint() {
        val s = state.value
        if (s.cutPolygonPoints.isEmpty()) return
        state.value = s.copy(cutPolygonPoints = s.cutPolygonPoints.dropLast(1))
        pipeline.requestRender()
    }

    fun closeCutPolygon() {
        val pts = state.value.cutPolygonPoints
        if (!CutShapes.isValid(pts, 2f)) { pipeline.requestRender(); return }
        startCutEdit(pts)
    }

    fun cancelCutPolygon() {
        state.value = state.value.copy(
            cutPolygonPoints = emptyList(), cutPreview = null
        )
        pipeline.requestRender()
    }

    /** Shows a closed shape with draggable corners before it is applied. */
    private fun startCutEdit(points: List<Pair<Float, Float>>) {
        val s = state.value
        state.value = s.copy(
            cutPolygonPoints = emptyList(),
            cutPreview = CutPreview(points, s.cutMode, s.cutCombine)
        )
        pipeline.requestRender()
    }

    fun onCutEditMovePoint(index: Int, docX: Float, docY: Float) {
        val s = state.value
        val preview = s.cutPreview ?: return
        if (index !in preview.points.indices) return
        val x = docX.coerceIn(0f, s.docW)
        val y = docY.coerceIn(0f, s.docH)
        val pts = preview.points.toMutableList()
        pts[index] = Pair(x, y)
        state.value = s.copy(cutPreview = preview.copy(points = pts))
        pipeline.requestRender()
    }

    fun applyCutEdit() {
        val s = state.value
        val preview = s.cutPreview ?: return
        // Use the combine captured with the preview instead of a later toggle.
        state.value = s.copy(cutPreview = null, cutCombine = preview.combine)
        commitCut(preview.points, preview.mode, smooth = false)
    }

    fun cancelCutEdit() {
        state.value = state.value.copy(cutPreview = null)
        pipeline.requestRender()
    }

    fun onCutBrushPoint(docX: Float, docY: Float, start: Boolean) {
        val s = state.value
        if (start) {
            brushBuffer.clear()
            brushBuffer.add(Pair(docX, docY))
            brushLastPublishAt = clockMs()
            brushPoints = brushBuffer.toList()
            publishLiveBrush()
        } else {
            brushBuffer.add(Pair(docX, docY))
            val now = clockMs()
            if (now - brushLastPublishAt >= STROKE_PUBLISH_MS) {
                brushLastPublishAt = now
                brushPoints = brushBuffer.toList()
                publishLiveBrush()
            }
        }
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
        brushPoints = brushBuffer.toList()
        publishLiveBrush()
        val op = pipeline.liveCutOp
        pipeline.liveCutOp = null
        brushPoints = null
        brushBuffer.clear()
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

    /**
     * One in-place point buffer for the stroke being drawn. Only the main
     * thread touches it; the render thread reads published copies.
     */
    private val strokeBuffer = ArrayList<Pair<Float, Float>>()
    private var lastStrokePublishAt = 0L

    fun onStrokePoint(docX: Float, docY: Float, start: Boolean) {
        val s = state.value
        if (start) {
            val w = s.drawWidthScreenPx / s.previewScale
            strokeBuffer.clear()
            strokeBuffer.add(Pair(docX, docY))
            lastStrokePublishAt = clockMs()
            liveStroke = EditLayer.Stroke(
                id = -1, centerX = 0f, centerY = 0f,
                points = strokeBuffer.toList(),
                color = s.drawColor, widthPx = w, style = s.drawStyle
            )
        } else {
            // REV-L1: appending in place and publishing a copy at most every
            // STROKE_PUBLISH_MS replaces the per-event list copy, so a long
            // stroke costs O(n) copies per second instead of O(n^2) per stroke.
            strokeBuffer.add(Pair(docX, docY))
            val now = clockMs()
            if (now - lastStrokePublishAt >= STROKE_PUBLISH_MS) {
                lastStrokePublishAt = now
                publishStroke()
            }
        }
        pipeline.requestRender()
    }

    private fun publishStroke() {
        val cur = liveStroke ?: return
        liveStroke = cur.copy(points = strokeBuffer.toList())
    }

    fun onStrokeFinish() {
        if (liveStroke != null) publishStroke()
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
                outlineColor = s.shapeOutlineColor,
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

    private companion object {
        /** Publish interval for a live stroke; matches the render frame pacing. */
        const val STROKE_PUBLISH_MS = 16L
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
        val s = state.value
        if (s.cutPolygonPoints.isNotEmpty() || s.cutPreview != null) {
            state.value = s.copy(
                cutPolygonPoints = emptyList(), cutPreview = null
            )
        }
        pipeline.requestRender()
    }


}
