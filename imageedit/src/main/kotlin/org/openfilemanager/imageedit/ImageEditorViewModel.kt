package org.openfilemanager.imageedit

import org.openfilemanager.imageedit.draft.EditorDraftStore
import org.openfilemanager.imageedit.draft.DraftLayer
import kotlinx.coroutines.flow.map
import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.engine.CutEngine
import org.openfilemanager.imageedit.engine.ImageDecoder
import org.openfilemanager.imageedit.engine.ImageExporter
import org.openfilemanager.imageedit.model.BrushStyle
import org.openfilemanager.imageedit.model.CutMode
import org.openfilemanager.imageedit.model.CutOp
import org.openfilemanager.core.imageedit.CutShape
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.EditorTool
import org.openfilemanager.imageedit.model.ExportFormat
import org.openfilemanager.imageedit.model.ShapeKind
import org.openfilemanager.imageedit.model.isInteractiveWith
import org.openfilemanager.core.imageedit.Adjust
import org.openfilemanager.core.imageedit.FilterPreset
import org.openfilemanager.core.imageedit.FloatRect
import org.openfilemanager.core.imageedit.ImageTransform
import java.nio.file.Paths
import java.util.concurrent.atomic.AtomicLong
import org.openfilemanager.ui.components.show

internal const val DRAFT_DEBOUNCE_MS = 600L

internal const val DRAFT_MAX_AGE_MS = 7L * 24 * 3600 * 1000

internal data class Snapshot(
    val transform: ImageTransform,
    val adjust: Adjust,
    val layers: List<EditLayer>,
    val cutOps: List<CutOp> = emptyList()
)

class ImageEditorViewModel(
    app: Application,
    val imagePath: String,
    private val resumeDraft: Boolean = false,
    val fonts: org.openfilemanager.imageedit.engine.EditorFonts,
    private val scanFiles: (List<String>) -> Unit
) : AndroidViewModel(app),
    EditorCanvasController {

    private val _state = MutableStateFlow(EditorUiState(name = imagePath.substringAfterLast('/')))
    val state: StateFlow<EditorUiState> = _state.asStateFlow()

    private val _events = kotlinx.coroutines.channels.Channel<EditorEvent>(kotlinx.coroutines.channels.Channel.BUFFERED)
    val events: kotlinx.coroutines.flow.Flow<EditorEvent> = _events.receiveAsFlow()

    private val _preview = MutableStateFlow<Bitmap?>(null)
    val preview: StateFlow<Bitmap?> = _preview.asStateFlow()

    private val _liveCut = MutableStateFlow<LiveCut?>(null)
    val liveCut: StateFlow<LiveCut?> = _liveCut.asStateFlow()

    private val _showOriginal = MutableStateFlow(false)

    private val _thumbBase = MutableStateFlow<Bitmap?>(null)
    val thumbBase: StateFlow<Bitmap?> = _thumbBase.asStateFlow()

    private var exifOrientation = 1

    private val history: ImageEditHistory<Snapshot> = ImageEditHistory(
        baseline = Snapshot(ImageTransform(), Adjust(), emptyList()),
        onDropped = { snap ->
            val live = _state.value.layers.mapNotNull { it as? EditLayer.Image }.map { it.bitmap }
            for (layer in snap.layers) {
                val img = layer as? EditLayer.Image ?: continue
                if (img.bitmap in live || img.bitmap.isRecycled) continue
                if (history.anyRetained { s ->
                        s.layers.any { (it as? EditLayer.Image)?.bitmap === img.bitmap }
                    }
                ) continue
                img.bitmap.recycle()
            }
        }
    )
    private val idGen = AtomicLong(1)

    private val draftManager: EditorDraftManager = EditorDraftManager(
        store = EditorDraftStore(java.io.File(app.filesDir, "imageedit_drafts")),
        imagePath = imagePath,
        scope = viewModelScope,
        state = _state,
        events = _events,
        snapshotOf = ::snapshotOf,
        selectedLayerId = { _state.value.selectedLayerId },
        nextId = { idGen.get() }
    )
    private val pipeline: RenderPipeline = RenderPipeline(
        scope = viewModelScope,
        state = { _state.value },
        showOriginal = _showOriginal,
        preview = _preview,
        fonts = fonts,
        liveStroke = { liveGestures.liveStroke },
        liveShape = { liveGestures.liveShape }
    )
    private val liveGestures: LiveGestures = LiveGestures(
        state = _state,
        mutate = { record, block -> mutate(record, block) },
        history = history,
        snapshotOf = ::snapshotOf,
        refreshFlags = ::refreshFlags,
        fonts = fonts,
        idGen = idGen,
        pipeline = pipeline,
        liveCut = _liveCut
    )
    private val layerOps: LayerOperations = LayerOperations(
        app = app,
        state = _state,
        mutate = { record, block -> mutate(record, block) },
        history = history,
        idGen = idGen,
        scope = viewModelScope,
        events = _events
    )
    private val cropOps: CropTransformOps = CropTransformOps(
        state = _state,
        mutate = { record, block -> mutate(record, block) },
        requestRender = { requestRender() }
    )

    private fun requestRender() = pipeline.requestRender()

    init {
        viewModelScope.launch(AppDispatchers.io) { load() }
        pipeline.start()
        viewModelScope.launch { _showOriginal.drop(1).collect { requestRender() } }
    }

    private suspend fun load() {
        try {
            val path = Paths.get(imagePath)
            val bounds = ImageDecoder.readBounds(path)
            if (bounds == null) {
                _state.value = _state.value.copy(loading = false, failed = true)
                return
            }
            exifOrientation = bounds.exifOrientation
            val decoded = ImageDecoder.decodePreview(path, bounds.exifOrientation, 2048)
            if (decoded == null) {
                _state.value = _state.value.copy(loading = false, failed = true)
                return
            }
            pipeline.basePreview = decoded
            _thumbBase.value = runCatching {
                val k = 72f / maxOf(decoded.width, decoded.height)
                Bitmap.createScaledBitmap(
                    decoded, maxOf(1, (decoded.width * k).toInt()), maxOf(1, (decoded.height * k).toInt()), true
                )
            }.getOrNull()
            val scale = decoded.width.toFloat() / bounds.width
            history.resetSessionBaseline(Snapshot(ImageTransform(), Adjust(), emptyList()))
            _state.value = _state.value.copy(
                loading = false,
                name = path.fileName?.toString() ?: imagePath.substringAfterLast('/'),
                docW = bounds.width.toFloat(),
                docH = bounds.height.toFloat(),
                previewScale = scale,
                transform = ImageTransform(),
                adjust = Adjust(),
                layers = emptyList()
            )
            if (resumeDraft) runCatching { restoreDraftIfAny() }
            draftManager.startAutosave()
            requestRender()
        } catch (e: Exception) {
            _state.value = _state.value.copy(loading = false, failed = true)
        }
    }

    private suspend fun restoreDraftIfAny() {
        val draft = draftManager.readDraft() ?: return
        val app = getApplication<Application>()
        var missing = 0
        val layers = ArrayList<EditLayer>()
        for (dl in draft.layers) when (dl) {
            is DraftLayer.Plain -> layers += dl.layer
            is DraftLayer.ImageSpec -> {
                val src = java.io.File(dl.spec.sourcePath)
                val bmp = if (src.isFile) ImageDecoder.decodeOverlay(app, android.net.Uri.fromFile(src).toString()) else null
                if (bmp == null) missing++ else layers += dl.spec.toLayer(bmp)
            }
        }
        idGen.set(maxOf(draft.nextId, (layers.maxOfOrNull { it.id } ?: 0L) + 1))
        withContext(AppDispatchers.mainImmediate) {
            mutate { s ->
                s.copy(
                    transform = draft.transform, adjust = draft.adjust, layers = layers, cutOps = draft.cutOps,
                    selectedLayerId = draft.selectedLayerId?.takeIf { id -> layers.any { it.id == id } }
                )
            }
        }
        _events.trySend(EditorEvent.Message(if (missing == 0) R.string.ie_draft_restored else R.string.ie_draft_partial))
    }

    override fun onCleared() {
        pipeline.onCleared()
        _thumbBase.value?.recycle()
        _thumbBase.value = null
        for (layer in _state.value.layers) {
            if (layer is EditLayer.Image && !layer.bitmap.isRecycled) layer.bitmap.recycle()
        }
        CutEngine.releaseCaches()
        super.onCleared()
    }

    private fun snapshotOf(s: EditorUiState) = Snapshot(s.transform, s.adjust, s.layers, s.cutOps)

    private fun refreshFlags(s: EditorUiState): EditorUiState {
        val snap = snapshotOf(s)
        return s.copy(
            canUndo = history.canUndo,
            canRedo = history.canRedo,
            dirty = history.isDirty(snap)
        )
    }

    private fun mutate(record: Boolean = true, block: (EditorUiState) -> EditorUiState) {
        val s = _state.value
        history.recordForMutation(snapshotOf(s), record)
        _state.value = refreshFlags(block(s))
        requestRender()
    }

    fun beginSliderCommit() {
        history.beginSliderCommit(snapshotOf(_state.value))
    }

    fun endSliderCommit() {
        history.endSliderCommit()
        _state.value = refreshFlags(_state.value)
    }

    fun undo() {
        val s = _state.value
        val snap = history.undo(snapshotOf(s)) ?: return
        applySnapshot(snap)
    }

    fun redo() {
        val s = _state.value
        val snap = history.redo(snapshotOf(s)) ?: return
        applySnapshot(snap)
    }

    private fun applySnapshot(snap: Snapshot) {
        val s = _state.value
        val selection = s.selectedLayerId?.takeIf { id -> snap.layers.any { it.id == id } }
        _state.value = refreshFlags(
            s.copy(
                transform = snap.transform, adjust = snap.adjust, layers = snap.layers,
                cutOps = snap.cutOps, selectedLayerId = selection
            )
        )
        requestRender()
    }

    fun selectTool(tool: EditorTool) {
        val cur = _state.value
        val newTool = if (cur.tool == tool) EditorTool.NONE else tool
        val keep = cur.selected?.takeIf { it.isInteractiveWith(newTool) }?.id
        _state.value = cur.copy(tool = newTool, selectedLayerId = keep)
        if (newTool == EditorTool.CROP) cropOps.enterCrop()
        else if (cur.cropSession != null) _state.value = _state.value.copy(cropSession = null)
        liveGestures.clearLive()
    }

    fun setDrawSettings(
        color: Long? = null, widthScreenPx: Float? = null, eraser: Boolean? = null, style: BrushStyle? = null
    ) {
        _state.value = _state.value.copy(
            drawColor = color ?: _state.value.drawColor,
            drawWidthScreenPx = widthScreenPx ?: _state.value.drawWidthScreenPx,
            drawEraser = eraser ?: _state.value.drawEraser,
            drawStyle = style ?: _state.value.drawStyle
        )
    }

    fun setShapeSettings(
        kind: ShapeKind? = null, strokeColor: Long? = null, fillColor: Long? = null,
        widthScreenPx: Float? = null, clearFill: Boolean = false
    ) {
        _state.value = _state.value.copy(
            shapeKind = kind ?: _state.value.shapeKind,
            shapeStrokeColor = strokeColor ?: _state.value.shapeStrokeColor,
            shapeFillColor = if (clearFill) null else (fillColor ?: _state.value.shapeFillColor),
            shapeWidthScreenPx = widthScreenPx ?: _state.value.shapeWidthScreenPx
        )
    }

    fun applyFilter(filter: FilterPreset) {
        mutate { it.copy(adjust = filter.adjust) }
    }

    fun updateAdjust(record: Boolean = false, block: (Adjust) -> Adjust) {
        mutate(record) { it.copy(adjust = block(it.adjust)) }
    }

    fun resetAdjust() {
        if (_state.value.adjust.isIdentity) return
        mutate { it.copy(adjust = Adjust()) }
    }

    fun setShowOriginal(show: Boolean) {
        _showOriginal.value = show
    }

    enum class PipPreset { PLAIN, CIRCLE, CARD, POLAROID, STICKER }
    enum class PipAlign { CENTER_H, CENTER_V, FIT_WIDTH, FILL }

    // --- Delegations to extracted collaborators ---

    fun discardDraft() = draftManager.discard()

    fun addTextLayer() = layerOps.addTextLayer()

    fun updateSelectedText(record: Boolean = true, block: (EditLayer.Text) -> EditLayer.Text) =
        layerOps.updateSelectedText(record, block)

    fun addImageLayer(uriString: String) = layerOps.addImageLayer(uriString)

    fun deleteSelectedLayer() = layerOps.deleteSelectedLayer()

    fun reorderSelected(front: Boolean) = layerOps.reorderSelected(front)

    fun setSelectedOpacity(opacity: Float) = layerOps.setSelectedOpacity(opacity)

    fun flipSelectedImage(horizontal: Boolean) = layerOps.flipSelectedImage(horizontal)

    fun updateSelectedImage(record: Boolean = true, block: (EditLayer.Image) -> EditLayer.Image) =
        layerOps.updateSelectedImage(record, block)

    fun duplicateSelectedImage() = layerOps.duplicateSelectedImage()

    fun toggleSelectedImageVisible() = layerOps.toggleSelectedImageVisible()

    fun replaceSelectedImage(uriString: String) = layerOps.replaceSelectedImage(uriString)

    fun applyPipPreset(preset: PipPreset) = layerOps.applyPipPreset(preset)

    fun alignSelectedImage(kind: PipAlign) = layerOps.alignSelectedImage(kind)

    fun updateSelectedShape(record: Boolean = true, block: (EditLayer.Shape) -> EditLayer.Shape) =
        layerOps.updateSelectedShape(record, block)

    fun setCutSettings(mode: CutMode? = null, shape: CutShape? = null) =
        liveGestures.setCutSettings(mode, shape)

    fun setCutBrush(sizeScreenPx: Float? = null, hardness: Int? = null) =
        liveGestures.setCutBrush(sizeScreenPx, hardness)

    fun resetCut() = liveGestures.resetCut()

    fun removeLastCut() = liveGestures.removeLastCut()

    fun autoRemoveBackground() = liveGestures.autoRemoveBackground()

    fun setCutTuning(tolerance: Int? = null, edgeStop: Int? = null, feather: Int? = null) =
        liveGestures.setCutTuning(tolerance, edgeStop, feather)

    override fun beginGesture() = liveGestures.beginGesture()

    override fun endGesture() = liveGestures.endGesture()

    override fun onCutTap(docX: Float, docY: Float) = liveGestures.onCutTap(docX, docY)

    override fun onCutPathPoint(docX: Float, docY: Float, start: Boolean) =
        liveGestures.onCutPathPoint(docX, docY, start)

    override fun onCutShapePoints(points: List<Pair<Float, Float>>) =
        liveGestures.onCutShapePoints(points)

    override fun onCutPathFinish() = liveGestures.onCutPathFinish()

    override fun onCutBrushPoint(docX: Float, docY: Float, start: Boolean) =
        liveGestures.onCutBrushPoint(docX, docY, start)

    override fun onCutBrushFinish() = liveGestures.onCutBrushFinish()

    override fun onCanvasTap(docX: Float, docY: Float) = liveGestures.onCanvasTap(docX, docY)

    override fun onLayerMove(deltaDocX: Float, deltaDocY: Float) =
        liveGestures.onLayerMove(deltaDocX, deltaDocY)

    override fun onLayerGeo(centerX: Float, centerY: Float, scale: Float, rotation: Float) =
        liveGestures.onLayerGeo(centerX, centerY, scale, rotation)

    override fun onEraseStrokeAt(docX: Float, docY: Float, start: Boolean) =
        liveGestures.onEraseStrokeAt(docX, docY, start)

    override fun onStrokePoint(docX: Float, docY: Float, start: Boolean) =
        liveGestures.onStrokePoint(docX, docY, start)

    override fun onStrokeFinish() = liveGestures.onStrokeFinish()

    override fun onShapeDrag(docX: Float, docY: Float, start: Boolean) =
        liveGestures.onShapeDrag(docX, docY, start)

    override fun onShapeDragFinish() = liveGestures.onShapeDragFinish()

    override fun cancelLive() = liveGestures.cancelLive()

    fun rotateQuarter(delta: Int) = cropOps.rotateQuarter(delta)

    fun flipTransform(horizontal: Boolean) = cropOps.flipTransform(horizontal)

    fun setFreeRotation(degrees: Float) = cropOps.setFreeRotation(degrees)

    fun setFreeRotationLive(degrees: Float) = cropOps.setFreeRotationLive(degrees)

    fun resetTransform() = cropOps.resetTransform()

    fun enterCrop() = cropOps.enterCrop()

    fun updateCropFrame(frame: FloatRect) = cropOps.updateCropFrame(frame)

    fun setCropAspect(aspect: CropAspect) = cropOps.setCropAspect(aspect)

    fun setCropGridVisible(visible: Boolean) = cropOps.setCropGridVisible(visible)

    fun resetCropFrame() = cropOps.resetCropFrame()

    fun currentCropAspectRatio(): Float? = cropOps.currentCropAspectRatio()

    fun applyCropSession() = cropOps.applyCropSession()

    fun cancelCropSession() = cropOps.cancelCropSession()

    private val exportCtl = ImageExportController(
        scope = viewModelScope,
        getState = { _state.value },
        setSaving = { saving -> _state.value = _state.value.copy(saving = saving) },
        emit = { e -> if (e is EditorEvent.Saved) discardDraft(); _events.trySend(e) },
        saveFailedRes = R.string.ie_save_failed,
        replaceFailedRes = R.string.ie_replace_failed,
        saveAsCopyOp = { snapshot, baseName, format, quality, scale ->
            ImageExporter.saveAsCopy(
                scanFiles, fonts, imagePath, snapshot.transform, snapshot.layers, snapshot.cutOps,
                baseName, format, quality, adjust = snapshot.adjust, scale = scale
            )
        },
        replaceOriginalOp = { snapshot, quality ->
            ImageExporter.replaceOriginal(
                scanFiles, fonts, imagePath, snapshot.transform, snapshot.layers, snapshot.cutOps,
                quality, adjust = snapshot.adjust
            )
        }
    )

    fun saveCopy(baseName: String, format: ExportFormat, quality: Int, scale: Float = 1f) {
        exportCtl.saveCopy(baseName, format, quality, scale)
    }

    fun replaceOriginal(quality: Int) {
        exportCtl.replaceOriginal(quality)
    }
}
