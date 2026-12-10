package org.openfilemanager.imageedit.engine

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import org.openfilemanager.imageedit.model.BrushStyle
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.core.imageedit.Affine2


object StrokeRenderer {

    internal fun drawStrokeLayer(canvas: Canvas, layer: EditLayer.Stroke, m: Affine2) {
        val width = layer.widthPx * m.meanScale
        if (layer.points.size == 1) {
            val p = m.apply(layer.points[0].first, layer.points[0].second)
            for (paint in strokePaints(layer, width)) canvas.drawCircle(p.first, p.second, width / 2f, paint)
            return
        }
        val path = Path()
        var first = true
        for (pt in layer.points) {
            val mapped = m.apply(pt.first, pt.second)
            if (first) { path.moveTo(mapped.first, mapped.second); first = false }
            else path.lineTo(mapped.first, mapped.second)
        }
        for (paint in strokePaints(layer, width)) canvas.drawPath(path, paint)
    }

    private fun strokePaints(layer: EditLayer.Stroke, width: Float): List<Paint> {
        fun stroke(alpha: Float, w: Float) = ImageRenderer.paintFor(layer.opacity * alpha).apply {
            color = layer.color.toInt()
            style = Paint.Style.STROKE
            strokeWidth = w.coerceAtLeast(0.5f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        return when (layer.style) {
            BrushStyle.PEN -> listOf(stroke(1f, width))
            BrushStyle.MARKER -> listOf(stroke(0.4f, width * 2.2f))
            BrushStyle.NEON -> listOf(
                stroke(0.85f, width * 2.6f).apply {
                    maskFilter = BlurMaskFilter(width * 0.9f, BlurMaskFilter.Blur.NORMAL)
                },
                stroke(0.35f, width * 2.2f),
                stroke(1f, width * 0.55f).apply {
                    color = lighten(layer.color, 0.65f)
                }
            )
        }
    }

    private fun lighten(argb: Long, amount: Float): Int {
        val c = argb.toInt()
        fun ch(v: Int): Int = (v + (255 - v) * amount).toInt().coerceIn(0, 255)
        return (c and 0xFF000000.toInt()) or (ch(Color.red(c)) shl 16) or (ch(Color.green(c)) shl 8) or ch(Color.blue(c))
    }

}
