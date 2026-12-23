@file:Suppress("MagicNumber")

package org.openfilemanager.imageedit.engine

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.ShapeKind
import org.openfilemanager.core.imageedit.Affine2
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin


object ShapeRenderer {

    fun shapePath(kind: ShapeKind, l: Float, t: Float, r: Float, b: Float): Path? {
        val w = r - l
        val h = b - t
        val cx = (l + r) / 2f
        val cy = (t + b) / 2f
        val p = Path()
        fun poly(vararg pts: Float) {
            p.moveTo(pts[0], pts[1])
            var i = 2
            while (i < pts.size) { p.lineTo(pts[i], pts[i + 1]); i += 2 }
            p.close()
        }
        when (kind) {
            ShapeKind.RECT, ShapeKind.SQUARE -> p.addRect(RectF(l, t, r, b), Path.Direction.CW)
            ShapeKind.ROUNDED_RECT -> {
                val rad = minOf(w, h) * 0.22f
                p.addRoundRect(RectF(l, t, r, b), rad, rad, Path.Direction.CW)
            }
            ShapeKind.CIRCLE, ShapeKind.ELLIPSE -> p.addOval(RectF(l, t, r, b), Path.Direction.CW)
            ShapeKind.TRIANGLE -> poly(cx, t, r, b, l, b)
            ShapeKind.RIGHT_TRIANGLE -> poly(l, t, r, b, l, b)
            ShapeKind.DIAMOND -> poly(cx, t, r, cy, cx, b, l, cy)
            ShapeKind.PENTAGON, ShapeKind.HEXAGON, ShapeKind.STAR -> {
                val n = if (kind == ShapeKind.PENTAGON) 5 else if (kind == ShapeKind.HEXAGON) 6 else 10
                val start = if (kind == ShapeKind.HEXAGON) 0.0 else -90.0
                val step = 360.0 / n
                for (i in 0 until n) {
                    val rr = if (kind == ShapeKind.STAR && i % 2 == 1) 0.42f else 1f
                    val a = Math.toRadians(start + step * i)
                    val x = cx + (w / 2f) * rr * cos(a).toFloat()
                    val y = cy + (h / 2f) * rr * sin(a).toFloat()
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                p.close()
            }
            ShapeKind.HEART -> {
                p.moveTo(cx, t + h * 0.30f)
                p.cubicTo(cx, t, l, t, l, t + h * 0.35f)
                p.cubicTo(l, t + h * 0.65f, cx, t + h * 0.80f, cx, b)
                p.cubicTo(cx, t + h * 0.80f, r, t + h * 0.65f, r, t + h * 0.35f)
                p.cubicTo(r, t, cx, t, cx, t + h * 0.30f)
                p.close()
            }
            ShapeKind.PLUS -> poly(
                l + w / 3f, t, r - w / 3f, t, r - w / 3f, t + h / 3f, r, t + h / 3f,
                r, b - h / 3f, r - w / 3f, b - h / 3f, r - w / 3f, b, l + w / 3f, b,
                l + w / 3f, b - h / 3f, l, b - h / 3f, l, t + h / 3f, l + w / 3f, t + h / 3f
            )
            ShapeKind.CHEVRON -> poly(
                l, t, r - w * 0.35f, t, r, cy, r - w * 0.35f, b, l, b, l + w * 0.35f, cy
            )
            ShapeKind.BLOCK_ARROW -> poly(
                l, t + h * 0.25f, r - w * 0.4f, t + h * 0.25f, r - w * 0.4f, t, r, cy,
                r - w * 0.4f, b, r - w * 0.4f, b - h * 0.25f, l, b - h * 0.25f
            )
            ShapeKind.LINE, ShapeKind.ARROW, ShapeKind.DOUBLE_ARROW, ShapeKind.BUBBLE -> return null
        }
        return p
    }

    internal fun drawShapeLayer(canvas: Canvas, layer: EditLayer.Shape, full: Affine2, upright: Affine2) {
        val rot = Affine2.translation(-layer.centerX, -layer.centerY)
            .then(Affine2.rotationDegrees(layer.rotation))
            .then(Affine2.translation(layer.centerX, layer.centerY))
        val geom = rot.then(full)

        val sw = layer.strokeWidthPx.coerceAtLeast(0.5f)
        val opacity = layer.opacity.coerceIn(0f, 1f)
        if (opacity <= 0f) return
        val outlineWidth = 2f * max(sw * 0.35f, 1f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = layer.strokeColor.toInt()
            style = Paint.Style.STROKE
            strokeWidth = sw
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fillPaint = layer.fillColor?.let {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = it.toInt(); style = Paint.Style.FILL
            }
        }

        val left = minOf(layer.x1, layer.x2); val top = minOf(layer.y1, layer.y2)
        val right = maxOf(layer.x1, layer.x2); val bottom = maxOf(layer.y1, layer.y2)
        val rect = RectF(left, top, right, bottom)

        canvas.save()
        canvas.concat(ImageRenderer.toAndroidMatrix(geom))
        // Outline and shape share one layer. With opacity below 100% a paint-level
        // alpha would let the wider outline show through the stroke on top of it;
        // layer alpha composites the finished pair once.
        val layered = opacity < 1f
        if (layered) {
            val pad = sw + outlineWidth + 2f
            // Arrow heads extend past the endpoint rect; cover their full length.
            val arrowPad = if (layer.kind == ShapeKind.ARROW || layer.kind == ShapeKind.DOUBLE_ARROW) {
                max(sw * 3.5f, hypot(layer.x2 - layer.x1, layer.y2 - layer.y1) * 0.12f) + outlineWidth + 2f
            } else 0f
            val bounds = RectF(rect).apply {
                val total = pad + arrowPad
                inset(-total, -total)
            }
            if (layer.kind == ShapeKind.BUBBLE) {
                val tail = minOf(rect.width(), rect.height()) * 0.35f
                bounds.bottom += tail + pad
            }
            canvas.saveLayerAlpha(bounds, (opacity * 255f).toInt().coerceIn(0, 255))
        }
        // Outline: the same strokes drawn wider underneath the shape.
        layer.outlineColor?.let {
            val outline = Paint(paint).apply {
                color = it.toInt()
                strokeWidth = sw + outlineWidth
            }
            drawGeometry(canvas, layer, rect, outline, null, sw)
        }
        drawGeometry(canvas, layer, rect, paint, fillPaint, sw)
        if (layered) canvas.restore()
        canvas.restore()

        drawBubbleText(canvas, layer, rect, geom, upright)
    }

    @Suppress("LongParameterList")
    private fun drawGeometry(
        canvas: Canvas, layer: EditLayer.Shape, rect: RectF, paint: Paint, fillPaint: Paint?, sw: Float
    ) {
        val left = rect.left; val top = rect.top; val right = rect.right; val bottom = rect.bottom
        when (layer.kind) {
            ShapeKind.LINE -> canvas.drawLine(layer.x1, layer.y1, layer.x2, layer.y2, paint)
            ShapeKind.ARROW -> {
                canvas.drawLine(layer.x1, layer.y1, layer.x2, layer.y2, paint)
                drawArrowHead(canvas, layer.x1, layer.y1, layer.x2, layer.y2, paint, sw)
            }
            ShapeKind.DOUBLE_ARROW -> {
                canvas.drawLine(layer.x1, layer.y1, layer.x2, layer.y2, paint)
                drawArrowHead(canvas, layer.x1, layer.y1, layer.x2, layer.y2, paint, sw)
                drawArrowHead(canvas, layer.x2, layer.y2, layer.x1, layer.y1, paint, sw)
            }
            ShapeKind.BUBBLE -> {
                val r = minOf(rect.width(), rect.height()) * 0.3f
                fillPaint?.let { canvas.drawRoundRect(rect, r, r, it) }
                canvas.drawRoundRect(rect, r, r, paint)
                val tail = minOf(rect.width(), rect.height()) * 0.35f
                val tipX = rect.centerX() - tail * 0.6f
                val tipY = bottom + tail
                val baseL = rect.centerX() - tail * 0.5f
                val baseR = rect.centerX() + tail * 0.25f
                val tailPath = Path()
                tailPath.moveTo(baseL, bottom - sw * 0.5f)
                tailPath.lineTo(tipX, tipY)
                tailPath.lineTo(baseR, bottom - sw * 0.5f)
                tailPath.close()
                fillPaint?.let { canvas.drawPath(tailPath, it) }
                canvas.drawPath(tailPath, paint)
            }
            else -> {
                val path = shapePath(layer.kind, left, top, right, bottom)
                if (path != null) {
                    fillPaint?.let { canvas.drawPath(path, it) }
                    canvas.drawPath(path, paint)
                }
            }
        }
    }

    private fun drawBubbleText(
        canvas: Canvas, layer: EditLayer.Shape, rect: RectF, geom: Affine2, upright: Affine2
    ) {
        if (layer.kind == ShapeKind.BUBBLE) {
            val text = layer.bubbleText
            if (!text.isNullOrBlank() && rect.width() > 4f && rect.height() > 4f) {
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = layer.textColor.toInt()
                    textSize = minOf(rect.width(), rect.height()) * 0.18f
                    this.alpha = (layer.opacity * 255).toInt().coerceIn(0, 255)
                }
                val sl = StaticLayout.Builder
                    .obtain(text, 0, text.length, tp, max(1, (rect.width() * 0.8f).toInt()))
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .build()
                val center = geom.apply(rect.centerX(), rect.centerY())
                val linear = Affine2(upright.a, upright.b, upright.c, upright.d, 0f, 0f)
                val total = Affine2.rotationDegrees(layer.rotation).then(linear)
                    .then(Affine2.translation(center.first, center.second))
                canvas.save()
                canvas.concat(ImageRenderer.toAndroidMatrix(total))
                canvas.translate(-sl.width / 2f, -sl.height / 2f)
                sl.draw(canvas)
                canvas.restore()
            }
        }
    }

    @Suppress("LongParameterList")
    private fun drawArrowHead(
        canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, paint: Paint, baseWidth: Float
    ) {
        val angle = atan2(y2 - y1, x2 - x1)
        val len = max(baseWidth * 3.5f, hypot(x2 - x1, y2 - y1) * 0.12f)
        val spread = Math.toRadians(26.0).toFloat()
        val a1 = (angle + Math.PI + spread).toFloat()
        val a2 = (angle + Math.PI - spread).toFloat()
        val path = Path()
        path.moveTo(x2, y2)
        path.lineTo(x2 + len * cos(a1), y2 + len * sin(a1))
        path.moveTo(x2, y2)
        path.lineTo(x2 + len * cos(a2), y2 + len * sin(a2))
        canvas.drawPath(path, paint)
    }

}
