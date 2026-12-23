package org.openfilemanager.imageedit

import org.openfilemanager.imageedit.engine.ImageRenderer
import org.openfilemanager.imageedit.model.BrushStyle
import org.openfilemanager.core.imageedit.FloatRect
import org.openfilemanager.imageedit.model.CutBackdrop
import org.openfilemanager.imageedit.model.CutMode
import org.openfilemanager.imageedit.model.CutOp
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.EditorTool
import org.openfilemanager.imageedit.model.isInteractiveWith
import org.openfilemanager.imageedit.model.ShapeKind
import org.openfilemanager.core.imageedit.Adjust
import org.openfilemanager.core.imageedit.CutShape
import org.openfilemanager.core.imageedit.ImageTransform
import org.openfilemanager.imageedit.model.CUT_EDGE_DEFAULT
import org.openfilemanager.imageedit.model.CUT_TOLERANCE_DEFAULT

data class EditorUiState(
    val loading: Boolean = true,
    val failed: Boolean = false,
    val name: String = "",
    val docW: Float = 1f,
    val docH: Float = 1f,
    val previewScale: Float = 1f,
    val transform: ImageTransform = ImageTransform(),
    val adjust: Adjust = Adjust(),
    val layers: List<EditLayer> = emptyList(),
    val selectedLayerId: Long? = null,
    val tool: EditorTool = EditorTool.NONE,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val dirty: Boolean = false,
    val saving: Boolean = false,
    val drawColor: Long = 0xFF00E476,
    val drawWidthScreenPx: Float = 8f,
    val drawStyle: BrushStyle = BrushStyle.PEN,
    val drawEraser: Boolean = false,
    val shapeKind: ShapeKind = ShapeKind.RECT,
    val shapeStrokeColor: Long = 0xFF00E476,
    val shapeFillColor: Long? = null,
    val shapeOutlineColor: Long? = null,
    val shapeWidthScreenPx: Float = 8f,
    val cutOps: List<CutOp> = emptyList(),
    val cutMode: CutMode = CutMode.KEEP,
    val cutShape: CutShape = CutShape.FREE,
    val cutTolerance: Int = CUT_TOLERANCE_DEFAULT,
    val cutEdge: Int = CUT_EDGE_DEFAULT,
    val cutFeather: Int = 0,
    val cutChoke: Int = 0,
    val cutWandGlobal: Boolean = false,
    val cutBackdrop: CutBackdrop = CutBackdrop.CHECKER,
    /** Polygon lasso: tap to add corners instead of dragging one path. */
    val cutPolygon: Boolean = false,
    /** Corners of the polygon being drawn, in document coordinates. */
    val cutPolygonPoints: List<Pair<Float, Float>> = emptyList(),
    /** A closed shape waiting for the user to move corners and apply it. */
    val cutPreview: CutPreview? = null,
    val cutCombine: org.openfilemanager.imageedit.model.CutCombine =
        org.openfilemanager.imageedit.model.CutCombine.ADD,
    /** Trim the canvas to the kept shape after a cut. */
    val cutAutoTrim: Boolean = true,
    val cutBrushScreenPx: Float = 36f,
    val cutBrushHardness: Int = 100,
    val cropSession: CropSession? = null
) {
    val selected: EditLayer? get() = layers.firstOrNull { it.id == selectedLayerId }
}

data class LiveCut(
    val mode: CutMode,
    val points: List<Pair<Float, Float>>,
    val brushScreenPx: Float = 0f
)

sealed interface CropAspect {
    data object Free : CropAspect
    data object Original : CropAspect
    data class Ratio(val width: Float, val height: Float) : CropAspect
    data class Custom(val width: Int, val height: Int) : CropAspect
}

data class CutPreview(
    val points: List<Pair<Float, Float>>,
    val mode: CutMode,
    val combine: org.openfilemanager.imageedit.model.CutCombine
)

data class CropSession(
    val frame: FloatRect,
    val aspect: CropAspect = CropAspect.Free,
    val lockedRatio: Float? = aspect.lockedRatioOf(),
    val initialFrame: FloatRect = frame,
    val showGrid: Boolean = true
)

fun CropAspect.lockedRatioOf(): Float? = when (this) {
    is CropAspect.Free -> null
    is CropAspect.Original -> null
    is CropAspect.Ratio -> width / height
    is CropAspect.Custom -> width.toFloat() / height.toFloat()
}

sealed interface EditorEvent {
    data class Message(val res: Int, val arg: String? = null) : EditorEvent
    data class Saved(val path: String, val replace: Boolean = false) : EditorEvent
    data class Failed(val res: Int) : EditorEvent
}

interface EditorCanvasController {
    fun onCanvasTap(docX: Float, docY: Float)

    fun onLayerMove(deltaDocX: Float, deltaDocY: Float)

    fun onLayerGeo(centerX: Float, centerY: Float, scale: Float, rotation: Float)

    fun onStrokePoint(docX: Float, docY: Float, start: Boolean)

    fun onStrokeFinish()

    fun onEraseStrokeAt(docX: Float, docY: Float, start: Boolean)

    fun onShapeDrag(docX: Float, docY: Float, start: Boolean)

    fun onShapeDragFinish()

    fun beginGesture()

    fun endGesture()

    fun onCutPathPoint(docX: Float, docY: Float, start: Boolean)

    fun onCutShapePoints(points: List<Pair<Float, Float>>)

    fun onCutPathFinish()

    fun onCutBrushPoint(docX: Float, docY: Float, start: Boolean)

    fun onCutBrushFinish()

    fun onCutTap(docX: Float, docY: Float)

    fun onCutPolygonTap(docX: Float, docY: Float)

    fun onCutEditMovePoint(index: Int, docX: Float, docY: Float)

    fun cancelLive()
}

internal fun layerHit(docX: Float, docY: Float, s: EditorUiState, fonts: org.openfilemanager.imageedit.engine.EditorFonts): Long? {
    val slop = 12f / s.previewScale
    for (layer in s.layers.asReversed()) {
        if (!layer.visible) continue
        val eligible = layer.isInteractiveWith(s.tool) ||
            (s.tool == EditorTool.DRAW && layer is EditLayer.Stroke)
        if (!eligible) continue
        if (ImageRenderer.hitTest(layer, docX, docY, s.docW, s.docH, slop, fonts)) return layer.id
    }
    return null
}

internal fun EditLayer.movedBy(dx: Float, dy: Float, selectedLayerId: Long?): EditLayer = when (this) {
    is EditLayer.Text -> if (id == selectedLayerId) copy(centerX = centerX + dx, centerY = centerY + dy) else this
    is EditLayer.Image -> if (id == selectedLayerId) copy(centerX = centerX + dx, centerY = centerY + dy) else this
    is EditLayer.Stroke -> if (id == selectedLayerId)
        copy(centerX = centerX + dx, centerY = centerY + dy, points = points.map { Pair(it.first + dx, it.second + dy) }) else this
    is EditLayer.Shape -> if (id == selectedLayerId)
        copy(centerX = centerX + dx, centerY = centerY + dy, x1 = x1 + dx, y1 = y1 + dy, x2 = x2 + dx, y2 = y2 + dy) else this
}
