@file:Suppress("MagicNumber")

package org.openfilemanager.core.imageedit

import kotlin.math.abs

data class FloatRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {

    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val isEmpty: Boolean get() = width <= 0f || height <= 0f

    fun coerceIn(boundsWidth: Float, boundsHeight: Float): FloatRect = FloatRect(
        left.coerceIn(0f, boundsWidth), top.coerceIn(0f, boundsHeight),
        right.coerceIn(0f, boundsWidth), bottom.coerceIn(0f, boundsHeight)
    )

    fun translate(dx: Float, dy: Float): FloatRect =
        FloatRect(left + dx, top + dy, right + dx, bottom + dy)

    fun clampedKeepingSizeWithScale(boundsWidth: Float, boundsHeight: Float): Pair<FloatRect, Float> {
        val w = width
        val h = height
        if (w <= 0f || h <= 0f) return Pair(clampedKeepingSize(boundsWidth, boundsHeight), 1f)
        val scale = minOf(boundsWidth / w, boundsHeight / h).coerceAtMost(1f)
        if (scale >= 1f) return Pair(clampedKeepingSize(boundsWidth, boundsHeight), 1f)
        val sw = w * scale
        val sh = h * scale
        return Pair(
            FloatRect.xywh((left + right) / 2f - sw / 2f, (top + bottom) / 2f - sh / 2f, sw, sh)
                .clampedKeepingSize(boundsWidth, boundsHeight),
            scale
        )
    }

    fun clampedKeepingAspect(
        boundsWidth: Float,
        boundsHeight: Float,
        aspect: Float?
    ): Pair<FloatRect, Float> {
        if (aspect == null || aspect <= 0f) return clampedKeepingSizeWithScale(boundsWidth, boundsHeight)
        var w = width
        var h = if (w > 0f) w / aspect else height
        if (h > height && height > 0f) { h = height; w = h * aspect }
        if (w <= 0f || h <= 0f) return Pair(clampedKeepingSize(boundsWidth, boundsHeight), 1f)
        // Shrink uniformly until the aspect-correct box fits the bounds.
        val scale = minOf(boundsWidth / w, boundsHeight / h).coerceAtMost(1f)
        val cx = (left + right) / 2f
        val cyv = (top + bottom) / 2f
        val sw = w * scale
        val sh = h * scale
        return Pair(
            FloatRect.xywh(cx - sw / 2f, cyv - sh / 2f, sw, sh)
                .clampedKeepingSize(boundsWidth, boundsHeight),
            scale
        )
    }

    fun clampedKeepingSize(boundsWidth: Float, boundsHeight: Float): FloatRect {
        var l = left; var t = top; var r = right; var b = bottom
        if (l < 0f) { r -= l; l = 0f }
        if (t < 0f) { b -= t; t = 0f }
        if (r > boundsWidth) { l -= (r - boundsWidth); r = boundsWidth }
        if (b > boundsHeight) { t -= (b - boundsHeight); b = boundsHeight }
        return FloatRect(
            l.coerceAtLeast(0f), t.coerceAtLeast(0f),
            r.coerceAtMost(boundsWidth), b.coerceAtMost(boundsHeight)
        )
    }

    companion object {
        fun xywh(x: Float, y: Float, w: Float, h: Float) = FloatRect(x, y, x + w, y + h)
    }
}

enum class CropHandle {
    TOP_LEFT, TOP, TOP_RIGHT, RIGHT,
    BOTTOM_RIGHT, BOTTOM, BOTTOM_LEFT, LEFT, MOVE
}

@Suppress("TooManyFunctions")
object CropMath {

    const val MIN_SIZE = 16f

    fun resizeCrop(
        frame: FloatRect,
        handle: CropHandle,
        pointerX: Float,
        pointerY: Float,
        bounds: FloatRect,
        aspect: Float?,
        minSize: Float = MIN_SIZE
    ): FloatRect {
        if (handle == CropHandle.MOVE) return frame.clampedKeepingSize(bounds.width, bounds.height)
        val min = minSize.coerceAtLeast(0f)

        val px = pointerX.coerceIn(0f, bounds.width)
        val py = pointerY.coerceIn(0f, bounds.height)

        val dragsLeft = handle == CropHandle.TOP_LEFT || handle == CropHandle.LEFT || handle == CropHandle.BOTTOM_LEFT
        val dragsRight = handle == CropHandle.TOP_RIGHT || handle == CropHandle.RIGHT || handle == CropHandle.BOTTOM_RIGHT
        val dragsTop = handle == CropHandle.TOP_LEFT || handle == CropHandle.TOP || handle == CropHandle.TOP_RIGHT
        val dragsBottom = handle == CropHandle.BOTTOM_LEFT || handle == CropHandle.BOTTOM || handle == CropHandle.BOTTOM_RIGHT

        fun spanFrom(anchor: Float, pointer: Float, negativeWhenCrossed: Boolean): Float {
            val raw = if (negativeWhenCrossed) anchor - pointer else pointer - anchor
            return if (kotlin.math.abs(raw) < min) (if (raw >= 0f) min else -min) else raw
        }

        var w: Float
        var h: Float
        if (dragsLeft || dragsRight) {
            w = spanFrom(if (dragsLeft) frame.right else frame.left, px, dragsLeft)
        } else {
            w = frame.width
        }
        if (dragsTop || dragsBottom) {
            h = spanFrom(if (dragsTop) frame.bottom else frame.top, py, dragsTop)
        } else {
            h = frame.height
        }

        if (aspect != null && aspect > 0f) {
            val (fw, fh) = fittedSize(w, h, aspect, min, handle)
            w = fw
            h = fh
        }

        val l: Float
        val r: Float
        if (dragsLeft) {
            r = frame.right; l = r - w
        } else if (dragsRight) {
            l = frame.left; r = l + w
        } else {
            l = (frame.left + frame.right) / 2f - w / 2f; r = l + w
        }
        val leftFinal = kotlin.math.min(l, r)
        val rightFinal = kotlin.math.max(l, r)

        val t: Float
        val b: Float
        if (dragsTop) {
            b = frame.bottom; t = b - h
        } else if (dragsBottom) {
            t = frame.top; b = t + h
        } else {
            t = (frame.top + frame.bottom) / 2f - h / 2f; b = t + h
        }
        val topFinal = kotlin.math.min(t, b)
        val bottomFinal = kotlin.math.max(t, b)

        var outL = leftFinal; var outR = rightFinal; var outT = topFinal; var outB = bottomFinal
        if (aspect != null && aspect > 0f) {
            if (!dragsLeft && !dragsRight && (dragsTop || dragsBottom)) {
                val cx = (frame.left + frame.right) / 2f
                outL = cx - kotlin.math.abs(w) / 2f; outR = outL + kotlin.math.abs(w)
            }
            if (!dragsTop && !dragsBottom && (dragsLeft || dragsRight)) {
                val cy = (frame.top + frame.bottom) / 2f
                outT = cy - kotlin.math.abs(h) / 2f; outB = outT + kotlin.math.abs(h)
            }
        } else {
            if (!dragsLeft && !dragsRight) { outL = frame.left; outR = frame.right }
            if (!dragsTop && !dragsBottom) { outT = frame.top; outB = frame.bottom }
        }

        var out = FloatRect(
            kotlin.math.min(outL, outR), kotlin.math.min(outT, outB),
            kotlin.math.max(outL, outR), kotlin.math.max(outT, outB)
        )
        if (aspect != null && aspect > 0f) {
            val (kept, _) = out.clampedKeepingAspect(bounds.width, bounds.height, aspect)
            out = kept
        } else {
            out = out.clampedKeepingSize(bounds.width, bounds.height)
        }
        if (out.width < min || out.height < min) {
            val w2 = out.width.coerceAtLeast(min.coerceAtMost(bounds.width))
            val h2 = out.height.coerceAtLeast(min.coerceAtMost(bounds.height))
            val cx = (out.left + out.right) / 2f
            val cyv = (out.top + out.bottom) / 2f
            out = FloatRect.xywh(cx - w2 / 2f, cyv - h2 / 2f, w2, h2)
                .clampedKeepingSize(bounds.width, bounds.height)
        }
        return out
    }

    private fun cy(t: Float, b: Float): Float = (t + b) / 2f

    fun fitAspect(rect: FloatRect, aspect: Float?): FloatRect {
        if (aspect == null || aspect <= 0f || rect.isEmpty) return rect
        val cx = (rect.left + rect.right) / 2f
        val cy = (rect.top + rect.bottom) / 2f
        var w = rect.width
        var h = w / aspect
        if (h > rect.height) { h = rect.height; w = h * aspect }
        return FloatRect.xywh(cx - w / 2f, cy - h / 2f, w, h)
    }

    fun withAspectInside(
        rect: FloatRect, boundsWidth: Float, boundsHeight: Float, aspect: Float?
    ): FloatRect {
        val fitted = fitAspect(rect, aspect).coerceIn(boundsWidth, boundsHeight)
        val min = MIN_SIZE
        val w = fitted.width.coerceAtLeast(min.coerceAtMost(boundsWidth))
        val h = fitted.height.coerceAtLeast(min.coerceAtMost(boundsHeight))
        val cx = (fitted.left + fitted.right) / 2f
        val cy = (fitted.top + fitted.bottom) / 2f
        val base = FloatRect.xywh(cx - w / 2f, cy - h / 2f, w, h)
        return if (aspect != null && aspect > 0f)
            base.clampedKeepingAspect(boundsWidth, boundsHeight, aspect).first
        else base.clampedKeepingSize(boundsWidth, boundsHeight)
    }

    fun rotateQuarterCw(rect: FloatRect, oldWidth: Float, oldHeight: Float): FloatRect =
        FloatRect(
            left = oldHeight - rect.bottom,
            top = rect.left,
            right = oldHeight - rect.top,
            bottom = rect.right
        )

    fun rotateQuarterCcw(rect: FloatRect, oldWidth: Float, oldHeight: Float): FloatRect =
        FloatRect(
            left = rect.top,
            top = oldWidth - rect.right,
            right = rect.bottom,
            bottom = oldWidth - rect.left
        )

    fun rotateHalf(rect: FloatRect, oldWidth: Float, oldHeight: Float): FloatRect =
        FloatRect(
            left = oldWidth - rect.right,
            top = oldHeight - rect.bottom,
            right = oldWidth - rect.left,
            bottom = oldHeight - rect.top
        )

    fun mirrorHorizontally(rect: FloatRect, width: Float): FloatRect =
        FloatRect(width - rect.right, rect.top, width - rect.left, rect.bottom)

    fun mirrorVertically(rect: FloatRect, height: Float): FloatRect =
        FloatRect(rect.left, height - rect.bottom, rect.right, height - rect.top)

    /**
     * Largest axis-aligned rectangle that fits inside a [width] x [height]
     * image after a rotation by [degrees]. The result sits in the rotated
     * bounds (the pre-crop space of a free rotation), so a crop with it
     * removes the empty corners and keeps the most pixels.
     *
     * The angle is symmetric: -30, 30 and 150 give the same rectangle.
     * Based on the standard "largest rectangle in a rotated rectangle"
     * solution (two cases: half-constrained and fully constrained).
     */
    @Suppress("ReturnCount", "CyclomaticComplexMethod")
    fun largestInscribedRect(width: Float, height: Float, degrees: Float): FloatRect {
        if (width <= 0f || height <= 0f) {
            return FloatRect.xywh(0f, 0f, width.coerceAtLeast(0f), height.coerceAtLeast(0f))
        }
        // Normalise to [0, 90].
        var a = ((degrees % 180f) + 180f) % 180f
        if (a > 90f) a = 180f - a
        // Handle (45, 90] by swapping the input sides so cos(2θ) never hits 0.
        val swapped = a > 45f
        var w = width
        var h = height
        var angle = a
        if (swapped) {
            val t = w; w = h; h = t
            angle = 90f - a
        }
        val (bw, bh) = rotatedBounds(width, height, degrees)
        if (angle < 0.001f) {
            // No effective rotation: the whole (possibly side-swapped) image.
            return FloatRect.xywh(0f, 0f, bw, bh)
        }

        val rad = Math.toRadians(angle.toDouble())
        val sinA = abs(kotlin.math.sin(rad)).toFloat()
        val cosA = abs(kotlin.math.cos(rad)).toFloat()
        val longerW = w >= h
        val longSide = if (longerW) w else h
        val shortSide = if (longerW) h else w

        var rw: Float
        var rh: Float
        val halfConstrained = angle >= 44.999f || shortSide <= 2f * sinA * cosA * longSide + 0.5f
        if (halfConstrained) {
            // Half-constrained: the rectangle touches all four rotated edges.
            val half = 0.5f * shortSide
            if (angle <= 45f) {
                rw = if (longerW) half / sinA.coerceAtLeast(0.0001f) else half / cosA.coerceAtLeast(0.0001f)
                rh = if (longerW) half / cosA.coerceAtLeast(0.0001f) else half / sinA.coerceAtLeast(0.0001f)
            } else {
                rw = w
                rh = h
            }
        } else {
            val cos2a = cosA * cosA - sinA * sinA
            if (cos2a > 0f) {
                rw = (w * cosA - h * sinA) / cos2a
                rh = (h * cosA - w * sinA) / cos2a
            } else {
                rw = w
                rh = h
            }
        }
        // Undo the swap.
        if (swapped) {
            val t = rw; rw = rh; rh = t
        }
        rw = rw.coerceIn(0f, bw)
        rh = rh.coerceIn(0f, bh)
        return FloatRect.xywh((bw - rw) / 2f, (bh - rh) / 2f, rw, rh)
    }

    /**
     * Crop that trims the empty corners left by straightening. The inscribed
     * rect belongs to the image AFTER its quarter turns, at the free angle only.
     */
    fun straightenCrop(docW: Float, docH: Float, quarterTurns: Int, freeDegrees: Float): FloatRect {
        val swapped = quarterTurns % 2 != 0
        return largestInscribedRect(
            if (swapped) docH else docW, if (swapped) docW else docH, freeDegrees
        )
    }

    fun rotatedBounds(width: Float, height: Float, degrees: Float): Pair<Float, Float> {
        val rad = Math.toRadians(degrees.toDouble())
        val c = abs(kotlin.math.cos(rad)).toFloat()
        val s = abs(kotlin.math.sin(rad)).toFloat()
        return Pair(width * c + height * s, width * s + height * c)
    }
}

/** Aspect-corrected size for a crop drag, never smaller than [min] per side. */
private fun fittedSize(
    w0: Float,
    h0: Float,
    aspect: Float,
    min: Float,
    handle: CropHandle
): Pair<Float, Float> {
    var w = w0
    var h = h0
    val horizontal = handle != CropHandle.TOP && handle != CropHandle.BOTTOM && handle != CropHandle.MOVE
    val vertical = handle != CropHandle.LEFT && handle != CropHandle.RIGHT && handle != CropHandle.MOVE
    if (horizontal) h = w / aspect else if (vertical) w = h * aspect
    return minSize(w, h, min)
}

private fun minSize(w0: Float, h0: Float, min: Float): Pair<Float, Float> {
    var w = w0
    var h = h0
    val aw = abs(w)
    val ah = abs(h)
    if (aw >= min && ah >= min) return w to h
    val s = maxOf(if (aw > 0f) min / aw else 1f, if (ah > 0f) min / ah else 1f)
    w *= s
    h *= s
    if (abs(w) < min) w = if (w < 0f) -min else min
    if (abs(h) < min) h = if (h < 0f) -min else min
    return w to h
}
