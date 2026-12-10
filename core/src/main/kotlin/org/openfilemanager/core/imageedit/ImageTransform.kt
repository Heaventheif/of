package org.openfilemanager.core.imageedit

import kotlin.math.roundToInt

data class ImageTransform(
    val quarterTurns: Int = 0,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val freeRotation: Float = 0f,
    val crop: FloatRect? = null
) {

    val totalRotationDegrees: Float
        get() = 90f * (((quarterTurns % 4) + 4) % 4) + freeRotation

    fun preCropSize(srcWidth: Float, srcHeight: Float): Pair<Float, Float> {
        var w = srcWidth
        var h = srcHeight
        repeat(((quarterTurns % 4) + 4) % 4) { val t = w; w = h; h = t }
        val rot = freeRotation
        if (rot != 0f) {
            val (bw, bh) = CropMath.rotatedBounds(w, h, rot)
            w = bw; h = bh
        }
        return Pair(w, h)
    }

    fun finalSize(srcWidth: Float, srcHeight: Float): Pair<Float, Float> {
        val (pw, ph) = preCropSize(srcWidth, srcHeight)
        val c = crop ?: return Pair(pw, ph)
        return Pair(c.width, c.height)
    }

    fun preCropMatrix(srcWidth: Float, srcHeight: Float): Affine2 {
        var m = Affine2.IDENTITY
        var w = srcWidth
        var h = srcHeight
        if (flipH) { m = m.then(Affine2.horizontalMirror(w)) }
        if (flipV) { m = m.then(Affine2.verticalMirror(h)) }
        repeat(((quarterTurns % 4) + 4) % 4) {
            m = m.then(Affine2.quarterTurnCw(w, h))
            val t = w; w = h; h = t
        }
        val rot = freeRotation
        if (rot != 0f) {
            val (bw, bh) = CropMath.rotatedBounds(w, h, rot)
            m = m.then(Affine2.translation(-w / 2f, -h / 2f))
            m = m.then(Affine2.rotationDegrees(rot))
            m = m.then(Affine2.translation(bw / 2f, bh / 2f))
        }
        return m
    }

    fun fullMatrix(srcWidth: Float, srcHeight: Float): Affine2 {
        val m = preCropMatrix(srcWidth, srcHeight)
        val c = crop ?: return m
        return m.then(Affine2.translation(-c.left, -c.top))
    }

    fun normalized(): ImageTransform {
        var turns = ((quarterTurns % 4) + 4) % 4
        var h = flipH
        var v = flipV
        var free = freeRotation
        if (h && v) { h = false; v = false; turns = (turns + 2) % 4 }
        if (free > 45f || free <= -45f) {
            val q = (free / 90f).roundToInt()
            turns = (((turns + q) % 4) + 4) % 4
            free -= q * 90f
        }
        if (kotlin.math.abs(free) < 0.01f) free = 0f
        return if (turns == quarterTurns && h == flipH && v == flipV && free == freeRotation) this
        else ImageTransform(turns, h, v, free, crop)
    }

    fun appendedQuarterTurn(srcWidth: Float, srcHeight: Float, delta: Int): ImageTransform {
        val base = normalized()
        val (pw, ph) = base.preCropSize(srcWidth, srcHeight)
        val newCrop = base.crop?.let { c ->
            when (((delta % 4) + 4) % 4) {
                1 -> CropMath.rotateQuarterCw(c, pw, ph)
                3 -> CropMath.rotateQuarterCcw(c, pw, ph)
                2 -> CropMath.rotateHalf(c, pw, ph)
                else -> c
            }
        }
        val total = base.totalRotationDegrees + 90f * delta
        return decompose(total, base.flipH, base.flipV, newCrop)
    }

    fun appendedFlip(srcWidth: Float, srcHeight: Float, horizontal: Boolean): ImageTransform {
        val base = normalized()
        val (pw, ph) = base.preCropSize(srcWidth, srcHeight)
        val newCrop = base.crop?.let { c ->
            if (horizontal) CropMath.mirrorHorizontally(c, pw) else CropMath.mirrorVertically(c, ph)
        }
        val newTotal = -base.totalRotationDegrees
        return if (horizontal) {
            when {
                !base.flipH && !base.flipV -> decompose(newTotal, flipH = true, flipV = false, newCrop)
                base.flipH -> decompose(newTotal, flipH = false, flipV = false, newCrop)
                base.flipV -> decompose(newTotal + 180f, flipH = false, flipV = false, newCrop)
                else -> decompose(newTotal, flipH = true, flipV = false, newCrop)
            }
        } else {
            when {
                !base.flipH && !base.flipV -> decompose(newTotal, flipH = false, flipV = true, newCrop)
                base.flipV -> decompose(newTotal, flipH = false, flipV = false, newCrop)
                base.flipH -> decompose(newTotal + 180f, flipH = false, flipV = false, newCrop)
                else -> decompose(newTotal, flipH = false, flipV = true, newCrop)
            }
        }
    }

    fun withFreeRotation(degrees: Float): ImageTransform {
        val clamped = degrees.coerceIn(-45f, 45f)
        return copy(freeRotation = clamped).normalized()
    }

    fun withCrop(rect: FloatRect?): ImageTransform = copy(crop = rect).normalized()

    companion object {
        internal fun decompose(
            totalDegrees: Float, flipH: Boolean, flipV: Boolean, crop: FloatRect?
        ): ImageTransform {
            var total = ((totalDegrees % 360f) + 360f) % 360f
            var turns = (total / 90f).toInt()
            var free = total - 90f * turns
            if (free > 45f) { turns += 1; free -= 90f }
            turns = ((turns % 4) + 4) % 4
            if (kotlin.math.abs(free) < 0.01f) free = 0f
            return ImageTransform(turns, flipH, flipV, free, crop)
        }
    }
}
