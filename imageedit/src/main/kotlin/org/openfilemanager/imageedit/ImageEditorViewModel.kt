@file:Suppress("MaxLineLength")

package org.openfilemanager.imageedit

import org.openfilemanager.imageedit.draft.EditorDraftStore
import org.openfilemanager.imageedit.draft.DraftLayer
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers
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

    private val toolPrefs = ToolPrefs(app)
    private val _state = MutableStateFlow(
        toolPrefs.restore(EditorUiState(name = imagePath.substringAfterLast('/')))
    )
    val state: StateFlow<EditorUiState> = _state.asStateFlow()

    private val _events = Channel<EditorEvent>(Channel.BUFFERED)
    val events: kotlinx.coroutines.flow.Flow<EditorEvent> = _events.receiveAsFlow()

    private val _preview = MutableStateFlow<Bitmap?>(null)
    val preview: StateFlow<Bitmap?> = _preview.asStateFlow()

    private val _liveCut = MutableStateFlow<LiveCut?>(null)
    val liveCut: StateFlow<LiveCut?> = _liveCut.asStateFlow()

    private val _showOriginal = MutableStateFlow(false)

    private val _thumbBase = MutableStateFlow<Bitmap?>(null)
    val thumbBase: StateFlow<Bitmap?> = _thumbBase.asStateFlow()

    private val history: ImageEditHistory<Snapshot> = ImageEditHistory(
        baseline = Snapshot(ImageTransform(), Adjust(), emptyList()),
        // Bitmap-identities cost: a shared bitmap counts once no matter how
        // many snapshots reference it, so text/stroke sessions keep their full
        // undo depth while dozens of overlay adds are bounded by bytes.
        retainedCostOf = ::retainedBitmapBytes,
        // NOTE: dropped snapshots are intentionally NOT recycled here. This
        // callback runs on the main thread while RenderPipeline's compute
        // coroutine may still be rendering a previously captured state that
        // references the same bitmaps; recycling them here caused
        // "Canvas: trying to use a recycled bitmap" crashes. Unreferenced
        // bitmaps are reclaimed by ART's native bitmap GC instead.
    )
    private val idGen = AtomicLong(1)

    /** Sum of DISTINCT image-layer bitmap bytes retained by [states]. */
    @Suppress("LoopWithTooManyJumpStatements")
    private fun retainedBitmapBytes(states: List<Snapshot>): Long {
        val seen = HashSet<Bitmap>()
        var total = 0L
        for (s in states) {
            for (layer in s.layers) {
                val img = layer as? EditLayer.Image ?: continue
                val bmp = img.bitmap ?: continue
                if (bmp.isRecycled) continue
                if (seen.add(bmp)) total += bmp.allocationByteCount
            }
        }
        return total
    }

    private val draftManager: EditorDraftManager = EditorDraftManager(
        store = EditorDraftStore(java.io.File(app.filesDir, EditorDraftStore.DIR_NAME)),
        imagePath = imagePath,
        scope = viewModelScope,
        state = _state,
        events = _events,
        snapshotOf = ::snapshotOf,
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
        liveCut = _liveCut,
        density = { app.resources.displayMetrics.density }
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

    private suspend fun failLoad() {
        withContext(AppDispatchers.mainImmediate) {
            _state.value = _state.value.copy(loading = false, failed = true)
        }
    }

    private suspend fun load() {
        try {
            val path = Paths.get(imagePath)
            val bounds = ImageDecoder.readBounds(path)
            if (bounds == null) {
                failLoad()
                return
            }
            val decoded = ImageDecoder.decodePreview(path, bounds.exifOrientation, 2048)
            if (decoded == null) {
                failLoad()
                return
            }
            if (!currentCoroutineContext().isActive) {
                // Cleared while decoding: do not publish bitmaps into a dead ViewModel.
                decoded.recycle()
                return
            }
            val thumb = runCatching {
                val k = 72f / maxOf(decoded.width, decoded.height)
                Bitmap.createScaledBitmap(
                    decoded, maxOf(1, (decoded.width * k).toInt()), maxOf(1, (decoded.height * k).toInt()), true
                )
            }.getOrNull()
            val scale = decoded.width.toFloat() / bounds.width
            // Compose-observed state and the history baseline are Main-confined;
            // loading stays true until any draft restore has finished so user
            // edits cannot race (and be overwritten by) the restored draft.
            withContext(AppDispatchers.mainImmediate) {
                pipeline.basePreview = decoded
                _thumbBase.value = thumb
                history.resetSessionBaseline(Snapshot(ImageTransform(), Adjust(), emptyList()))
                _state.value = _state.value.copy(
                    name = path.fileName?.toString() ?: imagePath.substringAfterLast('/'),
                    docW = bounds.width.toFloat(),
                    docH = bounds.height.toFloat(),
                    previewScale = scale,
                    transform = ImageTransform(),
                    adjust = Adjust(),
                    layers = emptyList()
                )
            }
            if (resumeDraft) runCatching { restoreDraftIfAny() }
            withContext(AppDispatchers.mainImmediate) {
                _state.value = _state.value.copy(loading = false)
            }
            draftManager.startAutosave()
            requestRender()
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            // REV-L3: rethrow so cancellation is not converted into a "failed"
            // UI state (the ViewModel is going away; the load never failed).
            throw e
        } catch (e: Exception) {
            failLoad()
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
        _thumbBase.value?.recycle()
        _thumbBase.value = null
        // Layer bitmaps are read by both the render loop and any running
        // export; recycle them only after BOTH jobs have completed.
        val layerBitmaps = _state.value.layers.mapNotNull { (it as? EditLayer.Image)?.bitmap }
        val remaining = java.util.concurrent.atomic.AtomicInteger(2)
        val recycle = {
            if (remaining.decrementAndGet() == 0) {
                for (bmp in layerBitmaps) if (!bmp.isRecycled) bmp.recycle()
            }
        }
        exportCtl.cancel(recycle)
        pipeline.onCleared(recycle)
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
        pipeline.requestRender()
    }

    // Only cut-related sliders (CutToolPanel.CutSlider) should drop to the
    // half-resolution mask path; generic sliders must not invalidate cut caches.
    fun beginCutSliderCommit() {
        history.beginSliderCommit(snapshotOf(_state.value))
        pipeline.fastCut = true
    }

    fun endCutSliderCommit() {
        history.endSliderCommit()
        _state.value = refreshFlags(_state.value)
        pipeline.fastCut = false
        pipeline.requestRender()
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
        toolPrefs.save(_state.value)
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
        toolPrefs.save(_state.value)
    }

    fun setShapeOutline(color: Long?) {
        _state.value = _state.value.copy(shapeOutlineColor = color)
        toolPrefs.save(_state.value)
        if (_state.value.selected is EditLayer.Shape) updateSelectedShape { it.copy(outlineColor = color) }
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

    fun updateSelectedText(record: Boolean = true, block: (EditLayer.Text) -> EditLayer.Text) {
        layerOps.updateSelectedText(record, block)
        val s = _state.value
        (s.selected as? EditLayer.Text)?.let { toolPrefs.saveText(it, minOf(s.docW, s.docH)) }
    }

    fun addImageLayer(uriString: String) = layerOps.addImageLayer(uriString)

    fun deleteSelectedLayer() = layerOps.deleteSelectedLayer()

    fun reorderSelected(front: Boolean) = layerOps.reorderSelected(front)

    fun setSelectedOpacity(opacity: Float) = layerOps.setSelectedOpacity(opacity)

    fun flipSelectedImage(horizontal: Boolean) = layerOps.flipSelectedImage(horizontal)

    fun updateSelectedImage(record: Boolean = true, block: (EditLayer.Image) -> EditLayer.Image) {
        layerOps.updateSelectedImage(record, block)
        rememberPipStyle()
    }

    private fun rememberPipStyle() {
        (_state.value.selected as? EditLayer.Image)?.let { toolPrefs.savePip(it.style) }
    }

    fun duplicateSelectedImage() = layerOps.duplicateSelectedImage()

    fun toggleSelectedImageVisible() = layerOps.toggleSelectedImageVisible()

    fun replaceSelectedImage(uriString: String) = layerOps.replaceSelectedImage(uriString)

    fun applyPipPreset(preset: PipPreset) {
        layerOps.applyPipPreset(preset)
        rememberPipStyle()
    }

    fun alignSelectedImage(kind: PipAlign) = layerOps.alignSelectedImage(kind)

    fun updateSelectedShape(record: Boolean = true, block: (EditLayer.Shape) -> EditLayer.Shape) =
        layerOps.updateSelectedShape(record, block)

    fun setCutSettings(mode: CutMode? = null, shape: CutShape? = null) =
        liveGestures.setCutSettings(mode, shape)

    fun setCutPolygon(enabled: Boolean) = liveGestures.setCutPolygon(enabled)
    fun setCutCombine(mode: org.openfilemanager.imageedit.model.CutCombine) = liveGestures.setCutCombine(mode)
    fun setCutAutoTrim(enabled: Boolean) = liveGestures.setCutAutoTrim(enabled)
    fun undoCutPolygonPoint() = liveGestures.undoCutPolygonPoint()
    fun closeCutPolygon() = liveGestures.closeCutPolygon()
    fun cancelCutPolygon() = liveGestures.cancelCutPolygon()
    fun applyCutEdit() = liveGestures.applyCutEdit()
    fun cancelCutEdit() = liveGestures.cancelCutEdit()

    fun setCutBrush(sizeScreenPx: Float? = null, hardness: Int? = null) =
        liveGestures.setCutBrush(sizeScreenPx, hardness)

    fun resetCut() = liveGestures.resetCut()

    fun invertCut() = liveGestures.invertCut()

    fun setWandGlobal(global: Boolean) = liveGestures.setWandGlobal(global)

    fun setCutBackdrop(backdrop: org.openfilemanager.imageedit.model.CutBackdrop) =
        liveGestures.setCutBackdrop(backdrop)

    fun removeLastCut() = liveGestures.removeLastCut()

    fun autoRemoveBackground() = liveGestures.autoRemoveBackground()

    fun setCutTuning(tolerance: Int? = null, edgeStop: Int? = null, feather: Int? = null, choke: Int? = null) =
        liveGestures.setCutTuning(tolerance, edgeStop, feather, choke)

    override fun beginGesture() = liveGestures.beginGesture()

    override fun endGesture() = liveGestures.endGesture()

    override fun onCutTap(docX: Float, docY: Float) = liveGestures.onCutTap(docX, docY)

    override fun onCutPolygonTap(docX: Float, docY: Float) = liveGestures.onCutPolygonTap(docX, docY)

    override fun onCutEditMovePoint(index: Int, docX: Float, docY: Float) = liveGestures.onCutEditMovePoint(index, docX, docY)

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
        emit = { e ->
            if (e is EditorEvent.Saved && e.replace) discardDraft()
            _events.trySend(e)
        },
        saveFailedRes = R.string.ie_save_failed,
        replaceFailedRes = R.string.ie_replace_failed,
        saveAsCopyOp = { snapshot, baseName, format, quality, scale, background ->
            ImageExporter.saveAsCopy(
                scanFiles, fonts, imagePath, snapshot.transform, snapshot.layers, snapshot.cutOps,
                baseName, format, quality, adjust = snapshot.adjust, scale = scale,
                backgroundColor = background
            )
        },
        replaceOriginalOp = { snapshot, quality, background ->
            ImageExporter.replaceOriginal(
                scanFiles, fonts, imagePath, snapshot.transform, snapshot.layers, snapshot.cutOps,
                quality, adjust = snapshot.adjust, backgroundColor = background
            )
        }
    )

    fun saveCopy(baseName: String, format: ExportFormat, quality: Int, scale: Float = 1f, background: Long? = null) {
        exportCtl.saveCopy(baseName, format, quality, scale, background)
    }

    fun replaceOriginal(quality: Int, background: Long? = null) {
        exportCtl.replaceOriginal(quality, background)
    }
}
