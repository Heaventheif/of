@file:Suppress("MaxLineLength")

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
import org.openfilemanager.imageedit.model.effectiveCutOps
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
    @Volatile var basePreview: Bitmap? = null
    private var originalPreview: Bitmap? = null
    private var renderJob: Job? = null
    private val renderSignal = Channel<Unit>(Channel.CONFLATED)

    fun start() {
        renderJob = scope.launch(AppDispatchers.compute.limitedParallelism(1)) {
            var lastRenderAt = 0L
            for (signal in renderSignal) {
                // Frame pacing: input events push one signal per move, and
                // every rendered frame allocates a full preview bitmap.
                // Pacing to ~60 fps skips only sub-refresh intermediate
                // frames — the CONFLATED channel keeps the latest pending
                // signal, so the final state always renders.
                val wait = lastRenderAt + FRAME_MIN_INTERVAL_MS - android.os.SystemClock.uptimeMillis()
                if (wait > 0) kotlinx.coroutines.delay(wait)
                lastRenderAt = android.os.SystemClock.uptimeMillis()
                val base = basePreview ?: continue
                val s = state()
                if (showOriginal.value) {
                    val orig = originalPreview ?: runCatching {
                        ImageRenderer.render(base, ImageTransform(), emptyList(), s.previewScale, fonts = fonts)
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
                    ImageRenderer.render(renderBase, t, s.layers + extras, s.previewScale, adjust = s.adjust, fonts = fonts)
                }.getOrNull()
                if (rendered != null) preview.value = rendered
            }
        }
    }

    @Volatile private var cutCache: Pair<List<CutOp>, Bitmap>? = null
    /** Everything but the last op, so retuning that op does not replay the rest. */
    @Volatile private var cutPrefixCache: Pair<List<CutOp>, Bitmap>? = null

    /**
     * Scratch for the LIVE cut brush. apply() would allocate a full preview
     * copy per gesture frame; the single-threaded render loop is the only
     * reader/writer, so one reusable buffer (recreated when the committed
     * base changes size) removes that allocation entirely.
     */
    private var liveCutScratch: Bitmap? = null

    @Volatile var liveCutOp: CutOp? = null

    /**
     * A slider is moving: cut masks are built at half resolution so each frame
     * stays cheap; releasing the slider recomputes at [CutEngine.WORK_MAX].
     * The caches are keyed by ops only, so a change in mask size must drop them.
     */
    @Volatile
    var fastCut: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            cutCache = null
            cutPrefixCache = null
        }

    private fun workMax(): Int = if (fastCut) CutEngine.WORK_DRAG else CutEngine.WORK_MAX

    private fun cutBaseFor(base: Bitmap, s: EditorUiState): Bitmap {
        val live = liveCutOp
        val ops = s.cutOps
        if (ops.isEmpty() && live == null) return base
        // Cache by what actually takes effect, so a REPLACE is never stacked
        // on top of a cached prefix that still holds the masks it drops.
        val committed = if (ops.isEmpty()) base else committedBase(base, effectiveCutOps(ops), s.docW)
        if (live == null) return committed
        return runCatching {
            val scratch = liveCutScratch?.takeIf {
                !it.isRecycled && it.width == committed.width && it.height == committed.height
            } ?: Bitmap.createBitmap(committed.width, committed.height, Bitmap.Config.ARGB_8888)
                .also { liveCutScratch = it }
            // No bitmap-to-bitmap pixel copy API exists on Bitmap: an
            // allocation-free copy is a canvas draw onto the scratch.
            android.graphics.Canvas(scratch).drawBitmap(committed, 0f, 0f, null)
            CutEngine.applyInPlace(scratch, base, listOf(live), s.docW, workMax())
            scratch
        }.getOrDefault(committed)
    }

    private fun committedBase(base: Bitmap, ops: List<CutOp>, docW: Float): Bitmap {
        val c = cutCache
        if (c != null && c.first == ops) return c.second
        val prefix = ops.dropLast(1)
        val before = when {
            prefix.isEmpty() -> base
            cutPrefixCache?.first == prefix -> cutPrefixCache!!.second
            c != null && c.first == prefix -> c.second
            else -> CutEngine.apply(base, prefix, docW, workMax = workMax())
        }
        cutPrefixCache = if (prefix.isEmpty()) null else prefix to before
        val result = CutEngine.apply(before, ops.takeLast(1), docW, original = base, workMax = workMax())
        // No manual recycle() of the replaced cache entry: a shared bitmap
        // (Compose keeps the previous frame's snapshot for a few frames, and
        // the render loop may hold it) is never safely recyclable here. ART
        // GC reclaims it once the last reference drops — same rule the
        // ViewModel documents for overlay bitmaps.
        cutCache = ops to result
        return result
    }

    fun requestRender() {
        if (basePreview == null) return
        renderSignal.trySend(Unit)
    }
    /**
     * Stops the render loop and releases pipeline-owned bitmaps.
     *
     * Recycling must NOT happen on the caller (main) thread while the
     * single-threaded compute coroutine may still be inside
     * [ImageRenderer.render] drawing from these bitmaps — that races and
     * crashes with "Canvas: trying to use a recycled bitmap". Instead,
     * [Job.invokeOnCompletion] fires exactly once after the render loop has
     * returned (including after cancellation), so recycling runs exclusively
     * after the render thread — the sole consumer — has exited.
     *
     * [afterRenderLoopExits] lets the owner (ViewModel) recycle bitmaps it
     * owns (layer overlays) on the same safe timeline.
     */
    fun onCleared(afterRenderLoopExits: () -> Unit = {}) {
        renderSignal.close()
        val job = renderJob
        renderJob = null
        val owned = basePreview // REV-L3: capture before nulling the field
        basePreview = null
        val release = {
            recycleOwnedBitmaps(owned)
            afterRenderLoopExits()
        }
        if (job == null || job.isCompleted) {
            // No render loop is running (or it already finished); nothing can
            // be drawing from these bitmaps.
            release()
        } else {
            job.cancel()
            job.invokeOnCompletion { release() }
        }
    }

    private fun recycleOwnedBitmaps(owned: android.graphics.Bitmap?) {
        // Pipeline-owned intermediates are recycled ONLY here (after the render
        // loop exits — the sole consumer), never while a frame may still hold
        // them; `preview.value` (handed to Compose) is deliberately NOT
        // recycled (see committedBase's ownership note).
        val shown = preview.value
        originalPreview?.let { if (it !== shown && !it.isRecycled) it.recycle() }
        originalPreview = null
        liveCutScratch?.let {
            if (it !== shown && it !== owned && !it.isRecycled) it.recycle()
        }
        liveCutScratch = null
        cutCache?.let { (_, bmp) ->
            if (bmp !== owned && bmp !== shown && !bmp.isRecycled) bmp.recycle()
        }
        cutCache = null
        cutPrefixCache = null
    }

    private companion object {
        /** Frame pacing floor (~60 fps) for gesture-driven renders. */
        const val FRAME_MIN_INTERVAL_MS = 16L
    }
}
