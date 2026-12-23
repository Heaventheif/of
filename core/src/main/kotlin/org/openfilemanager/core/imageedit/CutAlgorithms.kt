package org.openfilemanager.core.imageedit

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

object CutAlgorithms {

    const val MIN_ALPHA = 16

    // Named constants for the magic numbers used below (DTK-2).
    private const val REDMEAN_BASE = 512
    private const val REDMEAN_DB_BASE = 767
    private const val CHANNEL_SHIFT_RED = 16
    private const val CHANNEL_SHIFT_GREEN = 8
    private const val CHANNEL_MASK = 0xFF
    private const val FULL_ALPHA = 255
    private const val REDMEAN_GREEN_WEIGHT = 4
    private const val REDMEAN_DIVISOR = 3
    private const val SECONDARY_BG_TOLERANCE = 12
    private const val SECONDARY_BG_QUANTIZATION = 0xE0E0E0
    private const val SECONDARY_BG_MIN_FRACTION_DENOM = 4
    private const val SECONDARY_BG_MAX_COUNT = 2

    /**
     * Squared "redmean" distance: weights channels closer to how the eye sees
     * them. Divided by 3 so black to white matches the plain RGB scale that
     * [toleranceDistance] is calibrated for.
     */
    fun colorDistance2(a: Int, b: Int): Int {
        val ra = (a shr CHANNEL_SHIFT_RED) and CHANNEL_MASK
        val rb = (b shr CHANNEL_SHIFT_RED) and CHANNEL_MASK
        val mean = (ra + rb) / 2
        val dr = ra - rb
        val dg = ((a shr CHANNEL_SHIFT_GREEN) and CHANNEL_MASK) - ((b shr CHANNEL_SHIFT_GREEN) and CHANNEL_MASK)
        val db = (a and CHANNEL_MASK) - (b and CHANNEL_MASK)
        val term1 = ((REDMEAN_BASE + mean) * dr * dr) shr CHANNEL_SHIFT_GREEN
        val term2 = REDMEAN_GREEN_WEIGHT * dg * dg
        val term3 = ((REDMEAN_DB_BASE - mean) * db * db) shr CHANNEL_SHIFT_GREEN
        return (term1 + term2 + term3) / REDMEAN_DIVISOR
    }

    fun toleranceDistance(tolerance: Int): Int = (tolerance.coerceIn(0, 100) * 442) / 100

    fun flood(
        px: IntArray, w: Int, h: Int,
        seeds: IntArray, seedColor: Int,
        tolerance: Int, edgeStop: Int
    ): BooleanArray {
        val removed = BooleanArray(w * h)
        if (w <= 0 || h <= 0 || seeds.isEmpty()) return removed
        val thr = toleranceDistance(tolerance)
        val thr2 = thr * thr
        val edge = (thr * (1f - 0.85f * edgeStop.coerceIn(0, 100) / 100f)).toInt()
        val edge2 = max(edge, 4) * max(edge, 4)
        val queue = IntArray(w * h)
        var tail = 0
        for (s in seeds) {
            if (s !in px.indices || removed[s]) continue
            if ((px[s] ushr 24) < MIN_ALPHA) continue
            if (colorDistance2(px[s], seedColor) > thr2) continue
            removed[s] = true
            queue[tail++] = s
        }
        var head = 0
        while (head < tail) {
            val i = queue[head++]
            val x = i % w
            val y = i / w
            if (x > 0) visit(px, removed, queue, i - 1, i, seedColor, thr2, edge2, tail).let { tail = it }
            if (x < w - 1) visit(px, removed, queue, i + 1, i, seedColor, thr2, edge2, tail).let { tail = it }
            if (y > 0) visit(px, removed, queue, i - w, i, seedColor, thr2, edge2, tail).let { tail = it }
            if (y < h - 1) visit(px, removed, queue, i + w, i, seedColor, thr2, edge2, tail).let { tail = it }
        }
        return removed
    }

    private fun visit(
        px: IntArray, removed: BooleanArray, queue: IntArray,
        n: Int, from: Int, seedColor: Int, thr2: Int, edge2: Int, tail: Int
    ): Int {
        if (removed[n]) return tail
        val c = px[n]
        if ((c ushr 24) < MIN_ALPHA) return tail
        if (colorDistance2(c, seedColor) > thr2) return tail
        if (colorDistance2(c, px[from]) > edge2) return tail
        removed[n] = true
        queue[tail] = n
        return tail + 1
    }

    /**
     * Wand with the "Global" option: every pixel within tolerance of the seed
     * colour, connected or not. Unlike [flood] it ignores the edge-stop rule
     * and the region shape, so it can also remove similar colours inside the
     * subject — that is the point of the option.
     */
    fun floodGlobal(px: IntArray, w: Int, h: Int, seedColor: Int, tolerance: Int): BooleanArray {
        val out = BooleanArray(px.size)
        val thr = toleranceDistance(tolerance)
        val thr2 = thr * thr
        if (w > 0 && h > 0 && ((seedColor ushr 24) and 0xFF) >= MIN_ALPHA) {
            for (i in px.indices) {
                val c = px[i]
                if (((c ushr 24) and 0xFF) < MIN_ALPHA) continue
                if (colorDistance2(c, seedColor) <= thr2) out[i] = true
            }
        }
        return out
    }

    /**
     * Removes isolated specks and fills isolated pinholes with a 1 px square
     * element: one open (erode, dilate) then one close (dilate, erode). Large
     * regions and thin one-pixel lines are left alone by the open only when
     * they are isolated; genuine cut edges are unchanged by the close.
     */
    fun cleanMask(mask: BooleanArray, w: Int, h: Int): BooleanArray {
        if (w <= 0 || h <= 0 || mask.isEmpty()) return mask
        val a = BooleanArray(w * h)
        val b = BooleanArray(w * h)
        morph3(mask, a, w, h, needed = 9)
        morph3(a, b, w, h, needed = 1)
        morph3(b, a, w, h, needed = 1)
        morph3(a, b, w, h, needed = 9)
        return b
    }

    /** 3x3 morphology: [needed] = 9 erodes, 1 dilates; edges clamp to the border. */
    private fun morph3(src: BooleanArray, dst: BooleanArray, w: Int, h: Int, needed: Int) {
        for (y in 0 until h) {
            for (x in 0 until w) dst[y * w + x] = countNeighbours(src, w, h, x, y) >= needed
        }
    }

    private fun countNeighbours(src: BooleanArray, w: Int, h: Int, x: Int, y: Int): Int {
        val y0 = if (y > 0) y - 1 else 0
        val y1 = if (y < h - 1) y + 1 else h - 1
        val x0 = if (x > 0) x - 1 else 0
        val x1 = if (x < w - 1) x + 1 else w - 1
        var count = 0
        for (yy in y0..y1) for (xx in x0..x1) if (src[yy * w + xx]) count++
        return count
    }

    /**
     * Colour decontamination. A feathered edge keeps a blend of the removed
     * backdrop colour, which shows as a halo on any solid backdrop. For every
     * partly transparent pixel, pull the colour toward the nearest fully opaque
     * pixel in proportion to its alpha. In place, ARGB pixels.
     *
     * The caller passes a tile, so the source copy is tile-sized, not full-image.
     */
    fun decontaminate(px: IntArray, w: Int, h: Int, radius: Int = 4) {
        if (radius <= 0 || w <= 0 || h <= 0) return
        val src = px.copyOf()
        val neighbourhood = Neighbourhood(src, w, h, ringOffsets(radius))
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val c = src[i]
                val a = (c ushr 24) and 0xFF
                if (a == 0 || a == 255) continue
                val fg = neighbourhood.nearestOpaque(x, y) ?: continue
                val keep = a / 255f
                val r = blend((fg shr 16) and 0xFF, (c shr 16) and 0xFF, keep)
                val g = blend((fg shr 8) and 0xFF, (c shr 8) and 0xFF, keep)
                val b = blend(fg and 0xFF, c and 0xFF, keep)
                px[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    private fun blend(from: Int, to: Int, t: Float): Int =
        (from + (to - from) * t).toInt().coerceIn(0, 255)

    /** Offsets ordered by ring, so the first opaque hit is the nearest one. */
    private fun ringOffsets(radius: Int): IntArray {
        val out = IntArray(8 * radius * (radius + 1))
        var k = 0
        for (r in 1..radius) {
            for (d in -r..r) {
                out[k++] = d; out[k++] = -r
                out[k++] = d; out[k++] = r
            }
            for (d in -r + 1 until r) {
                out[k++] = -r; out[k++] = d
                out[k++] = r; out[k++] = d
            }
        }
        return out
    }

    private class Neighbourhood(val px: IntArray, val w: Int, val h: Int, val offsets: IntArray) {
        @Suppress("MagicNumber")
        fun nearestOpaque(x: Int, y: Int): Int? {
            for (k in offsets.indices step 2) {
                val nx = x + offsets[k]
                val ny = y + offsets[k + 1]
                if (nx !in 0 until w || ny !in 0 until h) continue
                val c = px[ny * w + nx]
                if (((c ushr 24) and CHANNEL_MASK) == FULL_ALPHA) return c
            }
            return null
        }
    }

    fun borderIndices(w: Int, h: Int): IntArray {
        if (w <= 0 || h <= 0) return IntArray(0)
        val out = IntArray(2 * w + 2 * max(0, h - 2))
        var k = 0
        for (x in 0 until w) { out[k++] = x; out[k++] = (h - 1) * w + x }
        for (y in 1 until h - 1) { out[k++] = y * w; out[k++] = y * w + w - 1 }
        return out.copyOf(k)
    }

    fun estimateBackgroundColor(px: IntArray, w: Int, h: Int): Int? {
        val border = borderIndices(w, h).filter { (px[it] ushr 24) >= MIN_ALPHA }
        if (border.isEmpty()) return null
        fun median(shift: Int): Int {
            val vals = IntArray(border.size) { (px[border[it]] shr shift) and 0xFF }
            vals.sort()
            return vals[vals.size / 2]
        }
        return (0xFF shl 24) or (median(16) shl 16) or (median(8) shl 8) or median(0)
    }

    fun autoBackground(
        px: IntArray, w: Int, h: Int, tolerance: Int, edgeStop: Int
    ): BooleanArray {
        val mask = BooleanArray(w * h)
        val main = estimateBackgroundColor(px, w, h) ?: return mask
        val seeds = borderIndices(w, h)
        for (color in listOf(main) + secondaryBackgrounds(px, w, main)) {
            val part = flood(px, w, h, seeds, color, tolerance, edgeStop)
            for (i in mask.indices) if (part[i]) mask[i] = true
        }
        return mask
    }

    /**
     * Other backdrop colours of a two-tone picture: each must cover a quarter of
     * the TOP row, which a subject touching the edges rarely does.
     */
    private fun secondaryBackgrounds(px: IntArray, w: Int, main: Int): List<Int> {
        val distinct = toleranceDistance(SECONDARY_BG_TOLERANCE).let { it * it }
        return (0 until w).map { px[it] }
            .filter { (it ushr 24) >= MIN_ALPHA && colorDistance2(it, main) > distinct }
            .groupBy { it and SECONDARY_BG_QUANTIZATION }
            .values.filter { it.size * SECONDARY_BG_MIN_FRACTION_DENOM >= w }
            .sortedByDescending { it.size }
            .take(SECONDARY_BG_MAX_COUNT)
            .map { group -> group[group.size / 2] }
    }

    /** Ramer-Douglas-Peucker: drops points closer than [epsilon] to the line, keeping corners. */
    fun simplify(points: List<Pair<Float, Float>>, epsilon: Float): List<Pair<Float, Float>> {
        if (points.size < 3) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.lastIndex] = true
        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to points.lastIndex)
        while (stack.isNotEmpty()) {
            val (from, to) = stack.removeLast()
            val (ax, ay) = points[from]
            val dx = points[to].first - ax
            val dy = points[to].second - ay
            val lengthSq = dx * dx + dy * dy
            var far = -1
            var best = epsilon
            for (i in from + 1 until to) {
                val ex = points[i].first - ax
                val ey = points[i].second - ay
                val t = if (lengthSq > 0f) ((ex * dx + ey * dy) / lengthSq).coerceIn(0f, 1f) else 0f
                val distance = hypot(ex - t * dx, ey - t * dy)
                if (distance > best) { best = distance; far = i }
            }
            if (far >= 0) {
                keep[far] = true
                stack.addLast(from to far)
                stack.addLast(far to to)
            }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }

    /** Area enclosed by the closed path (shoelace). */
    fun polygonArea(points: List<Pair<Float, Float>>): Float {
        var sum = 0f
        for (i in points.indices) {
            val (x1, y1) = points[i]
            val (x2, y2) = points[(i + 1) % points.size]
            sum += x1 * y2 - x2 * y1
        }
        return kotlin.math.abs(sum) / 2f
    }

    /** Grows (r > 0) or shrinks (r < 0) the removed area by |r| pixels. */
    fun shiftEdge(mask: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        if (r == 0) return mask
        val tmp = BooleanArray(w * h)
        val out = BooleanArray(w * h)
        windowPass(WindowArgs(mask, tmp, w, h, r, true))
        windowPass(WindowArgs(tmp, out, w, h, r, false))
        return out
    }

    private data class WindowArgs(
        val src: BooleanArray, val dst: BooleanArray, val w: Int, val h: Int,
        val r: Int, val horizontal: Boolean
    )

    private fun windowPass(a: WindowArgs) {
        val src = a.src; val dst = a.dst; val w = a.w; val h = a.h; val r = a.r; val horizontal = a.horizontal
        val size = kotlin.math.abs(r)
        val lines = if (horizontal) h else w
        val len = if (horizontal) w else h
        val stride = if (horizontal) 1 else w
        // Growing needs any pixel of the window set; shrinking needs all of them.
        val needed = if (r > 0) 1 else 2 * size + 1
        for (line in 0 until lines) {
            val base = if (horizontal) line * w else line
            fun at(i: Int) = if (src[base + i.coerceIn(0, len - 1) * stride]) 1 else 0
            var count = 0
            for (k in -size..size) count += at(k)
            for (i in 0 until len) {
                dst[base + i * stride] = count >= needed
                count += at(i + size + 1) - at(i - size)
            }
        }
    }

    /**
     * Turns the removal mask into 0..255 alpha. The ramp is symmetric around
     * the boundary: it neither grows the kept area (which left a halo of old
     * background) nor shrinks it. Uses two byte buffers only.
     */
    fun soften(mask: BooleanArray, w: Int, h: Int, radius: Int): ByteArray {
        val out = ByteArray(w * h)
        for (i in mask.indices) out[i] = if (mask[i]) 0xFF.toByte() else 0
        if (radius <= 0) return out
        val tmp = ByteArray(w * h)
        for (r in intArrayOf(radius, max(1, radius / 2))) {
            boxBlur(BoxBlurArgs(out, tmp, w, h, r, true))
            boxBlur(BoxBlurArgs(tmp, out, w, h, r, false))
        }
        return out
    }

    private data class BoxBlurArgs(
        val src: ByteArray, val dst: ByteArray, val w: Int, val h: Int,
        val r: Int, val horizontal: Boolean
    )

    private fun boxBlur(a: BoxBlurArgs) {
        val src = a.src; val dst = a.dst; val w = a.w; val h = a.h; val r = a.r; val horizontal = a.horizontal
        val lines = if (horizontal) h else w
        val len = if (horizontal) w else h
        val stride = if (horizontal) 1 else w
        val n = 2 * r + 1
        for (line in 0 until lines) {
            val base = if (horizontal) line * w else line
            var acc = 0
            for (k in -r..r) acc += src[base + k.coerceIn(0, len - 1) * stride].toInt() and 0xFF
            for (i in 0 until len) {
                dst[base + i * stride] = ((acc + n / 2) / n).toByte()
                val add = (i + r + 1).coerceAtMost(len - 1)
                val sub = (i - r).coerceAtLeast(0)
                acc += (src[base + add * stride].toInt() and 0xFF) - (src[base + sub * stride].toInt() and 0xFF)
            }
        }
    }

    fun <T> thinOut(points: List<T>, minDist: Float, x: (T) -> Float, y: (T) -> Float): List<T> {
        val out = ArrayList<T>(points.size / 2 + 2)
        var lx = Float.NaN
        var ly = Float.NaN
        for (p in points) {
            val px = x(p); val py = y(p)
            if (lx.isNaN() || hypot(px - lx, py - ly) >= minDist) {
                out.add(p); lx = px; ly = py
            }
        }
        return out
    }

    fun smoothClosed(points: List<Pair<Float, Float>>, iterations: Int = 2): List<Pair<Float, Float>> {
        var cur = points
        repeat(iterations) {
            if (cur.size < 3) return cur
            val next = ArrayList<Pair<Float, Float>>(cur.size * 2)
            for (i in cur.indices) {
                val p = cur[i]
                val q = cur[(i + 1) % cur.size]
                next.add(Pair(0.75f * p.first + 0.25f * q.first, 0.75f * p.second + 0.25f * q.second))
                next.add(Pair(0.25f * p.first + 0.75f * q.first, 0.25f * p.second + 0.75f * q.second))
            }
            cur = next
        }
        return cur
    }

    fun fillPolygon(
        points: List<Pair<Float, Float>>, w: Int, h: Int, invert: Boolean = false
    ): BooleanArray {
        val mask = BooleanArray(w * h)
        val n = points.size
        if (n < 3 || w <= 0 || h <= 0) return mask
        if (invert) {
            java.util.Arrays.fill(mask, true)
        }
        val minY = IntArray(n); val maxY = IntArray(n)
        for (i in 0 until n) {
            val a = points[i]; val b = points[(i + 1) % n]
            if (a.second == b.second) { minY[i] = Int.MAX_VALUE; maxY[i] = Int.MIN_VALUE; continue }
            minY[i] = floor(min(a.second, b.second) - 0.5f).coerceIn(0f, (h - 1).toFloat()).toInt()
            maxY[i] = ceil(max(a.second, b.second) - 0.5f).coerceIn(0f, (h - 1).toFloat()).toInt()
        }
        val starting = Array(h) { ArrayList<Int>() }
        for (i in 0 until n) if (minY[i] <= maxY[i]) starting[minY[i]].add(i)
        val active = ArrayList<Int>()
        val xs = FloatArray(n)
        for (row in 0 until h) {
            starting[row].forEach { active.add(it) }
            var k = 0
            while (k < active.size) {
                val e = active[k]
                if (row >= maxY[e]) { active.removeAt(k) } else k++
            }
            val cy = row + 0.5f
            var m = 0
            for (e in active) {
                val a = points[e]; val b = points[(e + 1) % n]
                if ((a.second > cy) == (b.second > cy)) continue
                xs[m++] = a.first + (cy - a.second) * (b.first - a.first) / (b.second - a.second)
            }
            xs.sort(0, m)
            var j = 0
            while (j + 1 < m) {
                val x0 = ceil(xs[j] - 0.5f).coerceAtLeast(0f).toInt()
                val x1 = ceil(xs[j + 1] - 0.5f).coerceAtMost(w.toFloat()).toInt()
                if (x1 > x0) java.util.Arrays.fill(mask, row * w + x0, row * w + x1, !invert)
                j += 2
            }
        }
        return mask
    }

    fun featherRadius(feather: Int, maskMaxSide: Int): Int =
        ((feather.coerceIn(0, 100) / 100f) * 0.02f * maskMaxSide + 0.5f).toInt()

}
