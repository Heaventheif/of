@file:Suppress("MagicNumber", "MaxLineLength")

package org.openfilemanager.imageedit.engine

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import org.openfilemanager.imageedit.model.CutOp
import org.openfilemanager.imageedit.model.effectiveCutOps
import org.openfilemanager.imageedit.model.CutCombine
import org.openfilemanager.core.imageedit.CutAlgorithms

object CutEngine {
    const val WORK_MAX = 2048

    /** Fast mask size while a slider moves; the release refines at WORK_MAX. */
    const val WORK_DRAG = 1024

    private const val DECONTAMINATE_RADIUS = 4
    private const val ALPHA_MASK = 0xFF shl 24

    // The key bitmap is held WEAKLY: the cache is process-static, and a
    // strong key would pin the last editor's full preview bitmap (≤16 MB)
    // for the process lifetime after the session closed. While a session is
    // alive its preview is strongly reachable, so hits keep working; once it
    // closes, the entry dies with the key.
    private var pixelCache: Triple<java.lang.ref.WeakReference<Bitmap>, Int, Bitmap>? = null

    @Suppress("ReturnCount")
    fun apply(
        src: Bitmap,
        ops: List<CutOp>,
        docW: Float,
        original: Bitmap = src,
        workMax: Int = WORK_MAX
    ): Bitmap {
        if (ops.isEmpty()) return src
        val out = src.copy(Bitmap.Config.ARGB_8888, true) ?: return src
        applyInPlace(out, original, ops, docW, workMax)
        return out
    }

    @Suppress("LongMethod", "CyclomaticComplexMethod", "NestedBlockDepth", "ComplexCondition")
    fun applyInPlace(
        out: Bitmap,
        original: Bitmap,
        ops: List<CutOp>,
        docW: Float,
        workMax: Int = WORK_MAX
    ) {
        if (ops.isEmpty() || docW <= 0f || out.width <= 0 || out.height <= 0) return
        val s = out.width / docW
        val canvas = Canvas(out)
        for (op in effectiveCutOps(ops)) {
            when (op) {
                is CutOp.Keep -> eraseMask(canvas, out, { ww, wh, k ->
                    CutAlgorithms.fillPolygon(
                        scale(op.points, k * s), ww, wh, invert = op.combine != CutCombine.ADD
                    )
                }, op.feather, workMax = workMax, cleanMask = false, additive = op.combine == CutCombine.ADD, original = original)
                is CutOp.Erase -> eraseMask(canvas, out, { ww, wh, k ->
                    CutAlgorithms.fillPolygon(scale(op.points, k * s), ww, wh)
                }, op.feather, workMax = workMax, cleanMask = false)
                is CutOp.Wand -> eraseMask(canvas, out, { ww, wh, k ->
                    val px = pixels(out, ww, wh, k)
                    val sx = (op.x * s * k).toInt().coerceIn(0, ww - 1)
                    val sy = (op.y * s * k).toInt().coerceIn(0, wh - 1)
                    if (op.global) {
                        CutAlgorithms.floodGlobal(px, ww, wh, px[sy * ww + sx], op.tolerance)
                    } else {
                        val seed = sy * ww + sx
                        CutAlgorithms.flood(px, ww, wh, intArrayOf(seed), px[seed], op.tolerance, op.edgeStop)
                    }
                }, op.feather, op.choke, workMax, additive = op.combine == CutCombine.ADD, original = original)
                is CutOp.AutoBg -> eraseMask(canvas, out, { ww, wh, k ->
                    CutAlgorithms.autoBackground(pixels(out, ww, wh, k), ww, wh, op.tolerance, op.edgeStop)
                }, op.feather, op.choke, workMax, additive = op.combine == CutCombine.ADD, original = original)
                is CutOp.Invert -> invertAlpha(out)
                is CutOp.EraseStroke ->
                    canvas.drawPath(strokePath(op.points, s), strokePaint(op.widthDoc * s, op.hardness))
                is CutOp.Restore -> {
                    // Original pixels masked by a stroke as soft as the eraser's.
                    val pad = (op.widthDoc * s / 2f) + 8f
                    var minX = Float.MAX_VALUE
                    var minY = Float.MAX_VALUE
                    var maxX = Float.MIN_VALUE
                    var maxY = Float.MIN_VALUE
                    for (p in op.points) {
                        val x = p.first * s
                        val y = p.second * s
                        if (x < minX) minX = x
                        if (y < minY) minY = y
                        if (x > maxX) maxX = x
                        if (y > maxY) maxY = y
                    }
                    if (op.points.isEmpty()) { minX = 0f; minY = 0f; maxX = 0f; maxY = 0f }
                    val bounds = android.graphics.RectF(
                        (minX - pad).coerceIn(0f, out.width.toFloat()),
                        (minY - pad).coerceIn(0f, out.height.toFloat()),
                        (maxX + pad).coerceIn(0f, out.width.toFloat()),
                        (maxY + pad).coerceIn(0f, out.height.toFloat())
                    )
                    if (bounds.width() <= 0f || bounds.height() <= 0f) {
                        // Degenerate stroke: fall back to the full canvas.
                        canvas.saveLayer(null, null)
                        canvas.drawBitmap(original, 0f, 0f, null)
                        canvas.saveLayer(null, Paint().apply {
                            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
                        })
                        val mask = strokePaint(op.widthDoc * s, op.hardness).apply {
                            xfermode = null
                            color = android.graphics.Color.BLACK
                        }
                        canvas.drawPath(strokePath(op.points, s), mask)
                        canvas.restore()
                        canvas.restore()
                    } else {
                        canvas.saveLayer(bounds, null)
                        canvas.drawBitmap(original, 0f, 0f, null)
                        canvas.saveLayer(bounds, Paint().apply {
                            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
                        })
                        val mask = strokePaint(op.widthDoc * s, op.hardness).apply {
                            xfermode = null
                            color = android.graphics.Color.BLACK
                        }
                        canvas.drawPath(strokePath(op.points, s), mask)
                        canvas.restore()
                        canvas.restore()
                    }
                }
                is CutOp.Pixelate -> {
                    val cell = max(2, (docW * op.cellFrac * s).roundToInt())
                    val outline = strokeOutline(scale(op.points, s), op.widthDoc * s)
                    // SRC_ATOP keeps pixels erased by earlier cuts transparent.
                    val paint = Paint().apply {
                        isFilterBitmap = false
                        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP)
                    }
                    canvas.save()
                    canvas.clipPath(outline)
                    canvas.drawBitmap(pixelated(original, cell), null, Rect(0, 0, out.width, out.height), paint)
                    canvas.restore()
                }
            }
        }
    }

    private fun workSize(b: Bitmap, workMax: Int): Pair<Int, Int> {
        val k = if (max(b.width, b.height) <= workMax) 1f else workMax / max(b.width, b.height).toFloat()
        return Pair(max(1, (b.width * k).roundToInt()), max(1, (b.height * k).roundToInt()))
    }

    @Suppress("LongParameterList")
    private inline fun eraseMask(
        canvas: Canvas, out: Bitmap,
        build: (ww: Int, wh: Int, k: Float) -> BooleanArray,
        feather: Int,
        choke: Int = 0,
        workMax: Int = WORK_MAX,
        cleanMask: Boolean = true,
        additive: Boolean = false,
        original: Bitmap? = null
    ) {
        val (ww, wh) = workSize(out, workMax)
        val k = ww.toFloat() / out.width
        // The slider is in pixels of a 2048 px mask; scale it for smaller ones.
        val shift = Math.round(choke * max(ww, wh) / 2048f)
        val built = build(ww, wh, k)
        val cleaned = if (cleanMask) CutAlgorithms.cleanMask(built, ww, wh) else built
        val mask = CutAlgorithms.shiftEdge(cleaned, ww, wh, shift)
        val alpha = CutAlgorithms.soften(mask, ww, wh, CutAlgorithms.featherRadius(feather, max(ww, wh)))
        val maskBmp = Bitmap.createBitmap(ww, wh, Bitmap.Config.ALPHA_8)
        maskBmp.copyPixelsFromBuffer(ByteBuffer.wrap(alpha))
        if (additive && original != null) {
            // Union: restore original pixels inside the mask onto the result.
            canvas.saveLayer(null, null)
            canvas.drawBitmap(original, 0f, 0f, null)
            val mp = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            canvas.drawBitmap(maskBmp, null, Rect(0, 0, out.width, out.height), mp)
            canvas.restore()
        } else {
            val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
            }
            canvas.drawBitmap(maskBmp, null, Rect(0, 0, out.width, out.height), paint)
        }
        maskBmp.recycle()
        // Only the feathered edge has partly transparent pixels to clean.
        if (feather > 0 && !additive) decontaminateEdges(out)
    }

    /**
     * Pulls partly transparent pixels toward the nearest opaque colour, in
     * horizontal tiles so a full-resolution export never allocates a second
     * full-image buffer.
     */
    private fun decontaminateEdges(out: Bitmap) {
        val w = out.width
        val radius = DECONTAMINATE_RADIUS
        val band = 128
        var y = 0
        while (y < out.height) {
            val rows = minOf(band, out.height - y)
            val padTop = minOf(radius, y)
            val padBottom = minOf(radius, out.height - (y + rows))
            val total = padTop + rows + padBottom
            val px = IntArray(w * total)
            out.getPixels(px, 0, w, 0, y - padTop, w, total)
            CutAlgorithms.decontaminate(px, w, total, radius)
            out.setPixels(px, padTop * w, w, 0, y, w, rows)
            y += rows
        }
    }

    /** Flips the alpha of every pixel, leaving RGB alone. Tiled like the above. */
    private fun invertAlpha(out: Bitmap) {
        val w = out.width
        val band = 128
        var y = 0
        while (y < out.height) {
            val rows = minOf(band, out.height - y)
            val px = IntArray(w * rows)
            out.getPixels(px, 0, w, 0, y, w, rows)
            for (i in px.indices) px[i] = px[i] xor ALPHA_MASK
            out.setPixels(px, 0, w, 0, y, w, rows)
            y += rows
        }
    }

    private fun pixels(b: Bitmap, ww: Int, wh: Int, k: Float): IntArray {
        val work = if (k < 1f) Bitmap.createScaledBitmap(b, ww, wh, true) else b
        val px = IntArray(ww * wh)
        work.getPixels(px, 0, ww, 0, 0, ww, wh)
        if (work !== b) work.recycle()
        return px
    }

    private fun scale(points: List<Pair<Float, Float>>, k: Float): List<Pair<Float, Float>> =
        points.map { Pair(it.first * k, it.second * k) }

    private fun strokePath(points: List<Pair<Float, Float>>, s: Float): Path {
        val path = Path()
        if (points.isEmpty()) return path
        path.moveTo(points[0].first * s, points[0].second * s)
        for (i in 1 until points.size) path.lineTo(points[i].first * s, points[i].second * s)
        // A single tap needs a tiny segment so the round cap paints a dot.
        if (points.size == 1) path.lineTo(points[0].first * s + 0.01f, points[0].second * s)
        return path
    }

    private fun strokePaint(widthPx: Float, hardness: Int): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = widthPx.coerceAtLeast(0.5f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        val soft = (100 - hardness.coerceIn(0, 100)) / 100f
        if (soft > 0f) maskFilter = BlurMaskFilter(widthPx * soft / 2f, BlurMaskFilter.Blur.NORMAL)
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }

    private fun strokeOutline(points: List<Pair<Float, Float>>, widthPx: Float): Path {
        val r = widthPx.coerceAtLeast(0.5f) / 2f
        val src = strokePath(points, 1f)
        val outline = Path()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = r * 2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val ok = runCatching { paint.getFillPath(src, outline) }.getOrDefault(false)
        if (!ok || outline.isEmpty) {
            outline.rewind()
            for (p in points) outline.addCircle(p.first, p.second, r, Path.Direction.CW)
        } else if (points.size == 1) {
            outline.rewind()
            outline.addCircle(points[0].first, points[0].second, r, Path.Direction.CW)
        }
        return outline
    }

    @Synchronized
    @Suppress("ComplexCondition")
    private fun pixelated(original: Bitmap, cell: Int): Bitmap {
        val c = pixelCache
        if (c != null && c.first.get() === original && c.second == cell && !c.third.isRecycled) return c.third
        val small = Bitmap.createScaledBitmap(
            original, max(1, ceil(original.width / cell.toDouble()).toInt()),
            max(1, ceil(original.height / cell.toDouble()).toInt()), false
        )
        pixelCache = Triple(java.lang.ref.WeakReference(original), cell, small)
        return small
    }

    // The cache is global to the process and released by trimMemory() under
    // memory pressure; closing one editor session must not clear it for others.
    @Synchronized
    fun trimMemory() {
        pixelCache = null
    }
}
