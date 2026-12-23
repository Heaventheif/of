package org.openfilemanager.core.imageedit

import kotlin.math.cos
import kotlin.math.sin

data class Affine2(
    val a: Float, val b: Float,
    val c: Float, val d: Float,
    val tx: Float, val ty: Float
) {
    fun apply(x: Float, y: Float): Pair<Float, Float> =
        Pair(a * x + c * y + tx, b * x + d * y + ty)

    fun applyVector(x: Float, y: Float): Pair<Float, Float> = Pair(a * x + c * y, b * x + d * y)

    fun then(next: Affine2): Affine2 {
        val na = next.a * a + next.c * b
        val nb = next.b * a + next.d * b
        val nc = next.a * c + next.c * d
        val nd = next.b * c + next.d * d
        val ntx = next.a * tx + next.c * ty + next.tx
        val nty = next.b * tx + next.d * ty + next.ty
        return Affine2(na, nb, nc, nd, ntx, nty)
    }

    val determinant: Float get() = a * d - c * b

    val meanScale: Float
        get() {
            val sx = kotlin.math.hypot(a, b)
            val sy = kotlin.math.hypot(c, d)
            return (sx + sy) / 2f
        }

    fun inverted(): Affine2? {
        val det = determinant
        if (det == 0f) return null
        val ia = d / det
        val ic = -c / det
        val ib = -b / det
        val id = a / det
        return Affine2(
            ia, ib, ic, id,
            -(ia * tx + ic * ty),
            -(ib * tx + id * ty)
        )
    }

    companion object {
        val IDENTITY = Affine2(1f, 0f, 0f, 1f, 0f, 0f)

        fun translation(tx: Float, ty: Float) = Affine2(1f, 0f, 0f, 1f, tx, ty)

        fun scaling(sx: Float, sy: Float) = Affine2(sx, 0f, 0f, sy, 0f, 0f)

        fun rotationDegrees(degrees: Float): Affine2 {
            val r = Math.toRadians(degrees.toDouble())
            val c = cos(r).toFloat()
            val s = sin(r).toFloat()
            return Affine2(c, s, -s, c, 0f, 0f)
        }

        fun horizontalMirror(width: Float): Affine2 = Affine2(-1f, 0f, 0f, 1f, width, 0f)

        fun verticalMirror(height: Float): Affine2 = Affine2(1f, 0f, 0f, -1f, 0f, height)

        fun quarterTurnCw(width: Float, height: Float): Affine2 =
            Affine2(0f, 1f, -1f, 0f, height, 0f)
    }
}
