@file:Suppress("ComplexCondition", "MaxLineLength")

package org.openfilemanager.imageedit.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.PipFit
import org.openfilemanager.imageedit.model.PipMask
import org.openfilemanager.imageedit.model.PipStyle
import org.openfilemanager.core.imageedit.Adjust
import org.openfilemanager.core.imageedit.Affine2
import org.openfilemanager.core.imageedit.FloatRect
import org.openfilemanager.core.imageedit.ImageTransform
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

object ImageRenderer {

    internal const val TEXT_PADDING = 0.25f

    fun toAndroidMatrix(m: Affine2): Matrix = Matrix().apply {
        setValues(floatArrayOf(m.a, m.c, m.tx, m.b, m.d, m.ty, 0f, 0f, 1f))
    }

    fun outputMatrix(transform: ImageTransform, docW: Float, docH: Float, docScale: Float): Affine2 =
        transform.fullMatrix(docW, docH).then(Affine2.scaling(docScale, docScale))

    fun uprightMatrix(transform: ImageTransform, docW: Float, docH: Float, docScale: Float): Affine2 {
        val noFlip = ImageTransform(
            quarterTurns = transform.quarterTurns,
            freeRotation = transform.freeRotation,
            crop = transform.crop
        )
        return outputMatrix(noFlip, docW, docH, docScale)
    }

    @Suppress("LongParameterList", "CyclomaticComplexMethod", "ComplexCondition")
    fun render(
        base: Bitmap,
        transform: ImageTransform,
        layers: List<EditLayer>,
        docScale: Float,
        adjust: Adjust = Adjust(),
        fonts: EditorFonts,
        /** Fill colour; null keeps transparency (PNG/WebP). */
        backgroundColor: Long? = null
    ): Bitmap {
        val docW = base.width / docScale
        val docH = base.height / docScale
        val (fw, fh) = transform.finalSize(docW, docH)
        val outW = max(1, (fw * docScale).toInt())
        val outH = max(1, (fh * docScale).toInt())

        val identityTransform = transform == ImageTransform()
        if (identityTransform && layers.none { it.visible } && backgroundColor == null && adjust.isIdentity) {
            return if (outW == base.width && outH == base.height) base
            else Bitmap.createScaledBitmap(base, outW, outH, true)
        }

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        if (backgroundColor != null) canvas.drawColor(backgroundColor.toInt())

        val full = outputMatrix(transform, docW, docH, docScale)
        val upright = if (transform.flipH || transform.flipV)
            uprightMatrix(transform, docW, docH, docScale) else full

        val basePaint = Paint(Paint.FILTER_BITMAP_FLAG)
        if (!adjust.isIdentity) {
            basePaint.colorFilter = ColorMatrixColorFilter(ColorMatrix(adjust.colorMatrix()))
        }
        canvas.drawBitmap(base, toAndroidMatrix(full), basePaint)
        if (adjust.vignette > 0) drawVignette(canvas, outW, outH, adjust.vignette)

        for (layer in layers) {
            if (!layer.visible) continue
            when (layer) {
                is EditLayer.Image -> drawImageLayer(canvas, layer, full, upright)
                is EditLayer.Text -> TextRenderer.drawTextLayer(canvas, layer, full, upright, docW, fonts)
                is EditLayer.Stroke -> StrokeRenderer.drawStrokeLayer(canvas, layer, full)
                is EditLayer.Shape -> ShapeRenderer.drawShapeLayer(canvas, layer, full, upright)
            }
        }
        return out
    }

    internal fun paintFor(alpha: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.alpha = (alpha * 255).toInt().coerceIn(0, 255)
    }

    private fun drawVignette(canvas: Canvas, w: Int, h: Int, strength: Int) {
        val s = strength.coerceIn(0, 100) / 100f
        val cx = w / 2f
        val cy = h / 2f
        val radius = hypot(cx, cy) * (1.35f - 0.35f * s)
        val shader = RadialGradient(
            cx, cy, radius.coerceAtLeast(1f),
            intArrayOf(Color.TRANSPARENT, Color.BLACK),
            floatArrayOf(0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.shader = shader
            alpha = (255 * 0.75f * s).toInt().coerceIn(0, 255)
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
    }

    internal fun uprightPlacement(
        inner: Affine2, full: Affine2, upright: Affine2, cx: Float, cy: Float
    ): Affine2 {
        val linear = Affine2(upright.a, upright.b, upright.c, upright.d, 0f, 0f)
        val pc = full.apply(cx, cy)
        return inner.then(linear).then(Affine2.translation(pc.first, pc.second))
    }

    private fun drawImageLayer(canvas: Canvas, layer: EditLayer.Image, full: Affine2, upright: Affine2) {
        val bmp = layer.bitmap
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return
        val frameW = layer.docWidth
        val frameH = layer.frameHeightDoc
        val st = layer.style

        // Frame and bitmap rects below are already centred on the origin.
        val inner = Affine2.scaling(if (layer.flipH) -1f else 1f, if (layer.flipV) -1f else 1f)
            .then(Affine2.rotationDegrees(layer.rotation))
        val total = uprightPlacement(inner, full, upright, layer.centerX, layer.centerY)
        val m = toAndroidMatrix(total)

        val minDim = minOf(frameW, frameH).coerceAtLeast(1f)
        val borderW = (st.borderWidthFrac.coerceIn(0f, 0.1f) * minDim)
        val frameWdt = (st.frameWidthFrac.coerceIn(0f, 0.25f) * minDim)
        val cornerR = (st.cornerRadiusFrac.coerceIn(0f, 0.5f) * minDim)
        val shadowR = (st.shadowRadiusFrac.coerceIn(0f, 1f) * minDim)

        val outerW = frameW + 2f * frameWdt
        val outerH = frameH + 2f * frameWdt + if (st.polaroid) frameWdt * 0.6f else 0f
        val contentShiftY = if (st.polaroid) -frameWdt * 0.3f else 0f
        val framePath = pipMaskPath(st, -outerW / 2f, -outerH / 2f, outerW, outerH, cornerR)

        canvas.save()
        canvas.concat(m)

        if (st.shadow) {
            val shadowBase = st.shadowColor.toInt()
            val shadowAlpha = (android.graphics.Color.alpha(shadowBase) * layer.opacity).toInt().coerceIn(0, 255)
            val shadowColor = android.graphics.Color.argb(
                shadowAlpha,
                android.graphics.Color.red(shadowBase),
                android.graphics.Color.green(shadowBase),
                android.graphics.Color.blue(shadowBase)
            )
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = shadowColor
                setShadowLayer(shadowR, 0f, st.shadowOffsetYFrac * minDim, shadowColor)
            }
            // REV-L2: bound the offscreen layer to the frame extents instead
            // of the full canvas (saveLayer(null, null) allocated a full-size
            // buffer every frame while a PiP shadow is shown).
            // Room for the blur and offset, or the shadow is cut at the frame edge.
            val pad = 2f * shadowR + kotlin.math.abs(st.shadowOffsetYFrac * minDim)
            val sc = canvas.saveLayer(-outerW / 2f - pad, -outerH / 2f - pad, outerW / 2f + pad, outerH / 2f + pad, null)
            canvas.drawPath(framePath, shadowPaint)
            canvas.restoreToCount(sc)
        }

        if (frameWdt > 0f) {
            canvas.drawPath(framePath, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = st.frameColor.toInt()
                alpha = (android.graphics.Color.alpha(color) * layer.opacity).toInt().coerceIn(0, 255)
            })
        } else if (st.backgroundColor != null && layer.fit == PipFit.CONTAIN) {
            canvas.drawPath(framePath, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = st.backgroundColor.toInt() })
        }

        val crop = layer.crop.normalized
        val srcW = (bmp.width * (crop.right - crop.left)).toInt().coerceAtLeast(1)
        val srcH = (bmp.height * (crop.bottom - crop.top)).toInt().coerceAtLeast(1)
        val src = RectF(
            bmp.width * crop.left, bmp.height * crop.top,
            bmp.width * crop.left + srcW, bmp.height * crop.top + srcH
        )
        val dst = RectF(
            -frameW / 2f + frameWdt,
            -frameH / 2f + frameWdt + contentShiftY,
            frameW / 2f - frameWdt,
            frameH / 2f - frameWdt + contentShiftY
        )
        val fittedRect = fitSrcRect(src, dst, layer.fit)
        val fitted = android.graphics.Rect(
            fittedRect.left.toInt(), fittedRect.top.toInt(),
            fittedRect.right.toInt(), fittedRect.bottom.toInt()
        )
        // CONTAIN letterboxes inside dst: the bitmap is drawn into an
        // aspect-correct sub-rect, while the clip and border keep the full dst.
        val drawDst = fitDstRect(src, dst, layer.fit)
        val p = paintFor(layer.opacity).apply { isFilterBitmap = true; isDither = true }

        val needsClip = st.mask != PipMask.RECT || frameWdt > 0f
        if (needsClip) {
            val innerPath = pipMaskPath(
                st,
                dst.left, dst.top, dst.width(), dst.height(),
                cornerR * (dst.width() / outerW.coerceAtLeast(1f))
            )
            canvas.save()
            canvas.clipPath(innerPath)
            canvas.drawBitmap(bmp, fitted, drawDst, p)
            canvas.restore()
        } else {
            canvas.drawBitmap(bmp, fitted, drawDst, p)
        }

        if (borderW > 0f) {
            val inset = borderW / 2f
            val borderPath = pipMaskPath(
                st,
                dst.left + inset, dst.top + inset,
                dst.width() - 2f * inset, dst.height() - 2f * inset,
                (cornerR - inset).coerceAtLeast(0f)
            )
            canvas.drawPath(borderPath, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = st.borderColor.toInt()
                alpha = (android.graphics.Color.alpha(color) * layer.opacity).toInt().coerceIn(0, 255)
                this.style = Paint.Style.STROKE
                strokeWidth = borderW
            })
        }
        canvas.restore()
    }

    private fun pipMaskPath(
        st: PipStyle, left: Float, top: Float, w: Float, h: Float, cornerRadius: Float
    ): Path {
        val path = Path()
        when (st.mask) {
            PipMask.RECT -> path.addRect(left, top, left + w, top + h, Path.Direction.CW)
            PipMask.ROUNDED -> path.addRoundRect(
                left, top, left + w, top + h,
                cornerRadius.coerceAtLeast(0f), cornerRClamp(cornerRadius, w, h),
                Path.Direction.CW
            )
            PipMask.CIRCLE -> {
                val r = minOf(w, h) / 2f
                val cx = left + w / 2f; val cy = top + h / 2f
                path.addCircle(cx, cy, r, Path.Direction.CW)
            }
            PipMask.ELLIPSE -> path.addOval(
                left, top, left + w, top + h, Path.Direction.CW
            )
            PipMask.SQUIRCLE -> {
                val r = cornerRadius.coerceIn(0f, minOf(w, h) / 2f)
                val right = left + w; val bottom = top + h
                val k = r * 0.55f
                path.moveTo(left + r, top)
                path.lineTo(right - r, top)
                path.cubicTo(right - r + k, top, right, top + r - k, right, top + r)
                path.lineTo(right, bottom - r)
                path.cubicTo(right, bottom - r + k, right - r + k, bottom, right - r, bottom)
                path.lineTo(left + r, bottom)
                path.cubicTo(left + r - k, bottom, left, bottom - r + k, left, bottom - r)
                path.lineTo(left, top + r)
                path.cubicTo(left, top + r - k, left + r - k, top, left + r, top)
                path.close()
            }
        }
        return path
    }

    private fun cornerRClamp(r: Float, w: Float, h: Float): Float =
        r.coerceIn(0f, minOf(w, h) / 2f)

    /** Destination rect for CONTAIN: the largest aspect-correct sub-rect of [dst]. */
    private fun fitDstRect(
        src: RectF, dst: RectF, fit: PipFit
    ): RectF {
        if (fit != PipFit.CONTAIN ||
            src.width() <= 0f || src.height() <= 0f || dst.width() <= 0f || dst.height() <= 0f
        ) {
            return dst
        }
        val srcRatio = src.width() / src.height()
        val dstRatio = dst.width() / dst.height()
        return if (srcRatio > dstRatio) {
            val h = dst.width() / srcRatio
            val cy = dst.centerY()
            RectF(dst.left, cy - h / 2f, dst.right, cy + h / 2f)
        } else {
            val w = dst.height() * srcRatio
            val cx = dst.centerX()
            RectF(cx - w / 2f, dst.top, cx + w / 2f, dst.bottom)
        }
    }

    private fun fitSrcRect(
        src: RectF, dst: RectF, fit: PipFit
    ): RectF {
        if (src.width() <= 0f || src.height() <= 0f || dst.width() <= 0f || dst.height() <= 0f) return src
        return when (fit) {
            PipFit.STRETCH -> src
            PipFit.COVER -> {
                val srcRatio = src.width() / src.height()
                val dstRatio = dst.width() / dst.height()
                if (srcRatio > dstRatio) {
                    val keep = src.height() * dstRatio
                    val cx = src.centerX()
                    RectF(cx - keep / 2f, src.top, cx + keep / 2f, src.bottom)
                } else {
                    val keep = src.width() / dstRatio
                    val cy = src.centerY()
                    RectF(src.left, cy - keep / 2f, src.right, cy + keep / 2f)
                }
            }
            PipFit.CONTAIN -> src
        }
    }

    fun layerDocCorners(layer: EditLayer, docW: Float, docH: Float, fonts: EditorFonts): List<Pair<Float, Float>> {
        val box: FloatRect = when (layer) {
            is EditLayer.Text -> {
                val (w, h) = TextRenderer.textContentSize(layer, TextRenderer.textMaxWidth(layer, docW), fonts)
                val pad = layer.fontSizePx * TEXT_PADDING
                FloatRect.xywh(layer.centerX - w / 2 - pad, layer.centerY - h / 2 - pad, w + pad * 2, h + pad * 2)
            }
            is EditLayer.Image -> {
                val h = layer.frameHeightDoc
                FloatRect.xywh(layer.centerX - layer.docWidth / 2, layer.centerY - h / 2, layer.docWidth, h)
            }
            is EditLayer.Stroke -> {
                var l = Float.MAX_VALUE; var t = Float.MAX_VALUE
                var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
                for (p in layer.points) {
                    l = minOf(l, p.first); t = minOf(t, p.second)
                    r = maxOf(r, p.first); b = maxOf(b, p.second)
                }
                if (l > r) return emptyList()
                val pad = layer.widthPx / 2
                FloatRect(l - pad, t - pad, r + pad, b + pad)
            }
            is EditLayer.Shape -> {
                val pad = if (layer.kind.isLinear) layer.strokeWidthPx * 2f else layer.strokeWidthPx / 2f
                FloatRect(
                    minOf(layer.x1, layer.x2) - pad, minOf(layer.y1, layer.y2) - pad,
                    maxOf(layer.x1, layer.x2) + pad, maxOf(layer.y1, layer.y2) + pad
                )
            }
        }
        val rad = Math.toRadians(layer.rotation.toDouble())
        val c = cos(rad).toFloat(); val s = sin(rad).toFloat()
        fun rotAroundCenter(x: Float, y: Float): Pair<Float, Float> {
            val dx = x - layer.centerX; val dy = y - layer.centerY
            return Pair(layer.centerX + dx * c - dy * s, layer.centerY + dx * s + dy * c)
        }
        return listOf(
            rotAroundCenter(box.left, box.top), rotAroundCenter(box.right, box.top),
            rotAroundCenter(box.right, box.bottom), rotAroundCenter(box.left, box.bottom)
        )
    }

    fun hitTest(layer: EditLayer, docX: Float, docY: Float, docW: Float, docH: Float, slop: Float, fonts: EditorFonts): Boolean {
        if (!layer.visible) return false
        when (layer) {
            is EditLayer.Stroke -> {
                if (layer.points.isEmpty()) return false
                val threshold = layer.widthPx / 2f + slop
                var prev = layer.points[0]
                if (layer.points.size == 1)
                    return hypot(docX - prev.first, docY - prev.second) <= threshold
                for (i in 1 until layer.points.size) {
                    val cur = layer.points[i]
                    if (distanceToSegment(docX, docY, prev, cur) <= threshold) return true
                    prev = cur
                }
                return false
            }
            is EditLayer.Shape -> if (layer.kind.isLinear) {
                val rad = Math.toRadians(layer.rotation.toDouble())
                val c = cos(rad).toFloat(); val s = sin(rad).toFloat()
                fun rot(x: Float, y: Float): Pair<Float, Float> {
                    val dx = x - layer.centerX; val dy = y - layer.centerY
                    return Pair(layer.centerX + dx * c - dy * s, layer.centerY + dx * s + dy * c)
                }
                return distanceToSegment(
                    docX, docY, rot(layer.x1, layer.y1), rot(layer.x2, layer.y2)
                ) <= layer.strokeWidthPx / 2f + slop
            }
            else -> {}
        }
        val corners = layerDocCorners(layer, docW, docH, fonts)
        if (corners.size != 4) return false
        return pointInQuad(docX, docY, corners)
    }

    private fun pointInQuad(x: Float, y: Float, quad: List<Pair<Float, Float>>): Boolean {
        var inside = false
        var j = 3
        for (i in 0 until 4) {
            val xi = quad[i].first; val yi = quad[i].second
            val xj = quad[j].first; val yj = quad[j].second
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    private fun distanceToSegment(
        px: Float, py: Float, a: Pair<Float, Float>, b: Pair<Float, Float>
    ): Float {
        val dx = b.first - a.first; val dy = b.second - a.second
        val len2 = dx * dx + dy * dy
        if (len2 == 0f) return hypot(px - a.first, py - a.second)
        var t = ((px - a.first) * dx + (py - a.second) * dy) / len2
        t = t.coerceIn(0f, 1f)
        return hypot(px - (a.first + t * dx), py - (a.second + t * dy))
    }
}
