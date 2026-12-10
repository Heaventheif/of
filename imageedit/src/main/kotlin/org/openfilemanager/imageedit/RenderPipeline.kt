package org.openfilemanager.imageedit

import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.imageedit.model.CutOp
import org.openfilemanager.core.imageedit.ImageTransform
import org.openfilemanager.imageedit.engine.CutEngine
import org.openfilemanager.imageedit.engine.EditorFonts
import org.openfilemanager.imageedit.engine.ImageRenderer
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.EditorTool

internal class RenderPipeline(
    private val scope: CoroutineScope,
    private val state: () -> EditorUiState,
    private val showOriginal: StateFlow<Boolean>,
    private val preview: MutableStateFlow<Bitmap?>,
    private val fonts: EditorFonts,
    private val liveStroke: () -> EditLayer.Stroke?,
    private val liveShape: () -> EditLayer.Shape?
) {
    var basePreview: Bitmap? = null
    private var originalPreview: Bitmap? = null
    private var renderJob: Job? = null
    private val renderSignal = Channel<Unit>(Channel.CONFLATED)

    fun start() {
        renderJob = scope.launch(AppDispatchers.compute.limitedParallelism(1)) {
            for (signal in renderSignal) {
                val base = basePreview ?: continue
                val s = state()
                if (showOriginal.value) {
                    val orig = originalPreview ?: runCatching {
                        ImageRenderer.render(base, ImageTransform(), emptyList(), s.previewScale, opaqueBackground = false, fonts = fonts)
                    }.getOrNull()?.also { originalPreview = it }
                    if (orig != null) preview.value = orig
                    continue
                }
                val t = if (s.tool == EditorTool.CROP) s.transform.withCrop(null) else s.transform
                val extras = buildList {
                    liveStroke()?.let { add(it) }
                    liveShape()?.let { add(it) }
                }
                val renderBase = runCatching { cutBaseFor(base, s) }.getOrDefault(base)
                val rendered = runCatching {
                    ImageRenderer.render(renderBase, t, s.layers + extras, s.previewScale, opaqueBackground = false, adjust = s.adjust, fonts = fonts)
                }.getOrNull()
                if (rendered != null) preview.value = rendered
            }
        }
    }

    private var cutCache: Pair<List<CutOp>, Bitmap>? = null

    @Volatile var liveCutOp: CutOp? = null

    private fun cutBaseFor(base: Bitmap, s: EditorUiState): Bitmap {
        val live = liveCutOp
        val ops = s.cutOps
        if (ops.isEmpty() && live == null) return base
        val committed = if (ops.isEmpty()) base else committedBase(base, ops, s.docW)
        if (live == null) return committed
        return runCatching { CutEngine.apply(committed, listOf(live), s.docW, original = base) }.getOrDefault(committed)
    }

    private fun committedBase(base: Bitmap, ops: List<CutOp>, docW: Float): Bitmap {
        val c = cutCache
        if (c != null && c.first == ops) return c.second
        val result = if (c != null && ops.size > c.first.size && ops.subList(0, c.first.size) == c.first)
            CutEngine.apply(c.second, ops.drop(c.first.size), docW, original = base)
        else CutEngine.apply(base, ops, docW)
        if (c != null && c.second !== base && !c.second.isRecycled) {
            val stillUsed = c.second === preview.value
            if (!stillUsed) c.second.recycle()
        }
        cutCache = ops to result
        return result
    }

    fun requestRender() {
        if (basePreview == null) return
        renderSignal.trySend(Unit)
    }
    fun onCleared() {
        renderSignal.close()
        renderJob?.cancel()
        basePreview = null
        originalPreview?.recycle()
        originalPreview = null
        cutCache?.let { (_, bmp) ->
            if (bmp !== basePreview && !bmp.isRecycled) bmp.recycle()
        }
        cutCache = null
    }
}
