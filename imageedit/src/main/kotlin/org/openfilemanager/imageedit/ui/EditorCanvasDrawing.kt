@file:Suppress("MagicNumber")

package org.openfilemanager.imageedit.ui

import androidx.compose.ui.graphics.drawscope.clipPath
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import org.openfilemanager.core.imageedit.CropHandle
import org.openfilemanager.core.imageedit.FloatRect
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.LiveCut
import org.openfilemanager.imageedit.model.CutBackdrop
import org.openfilemanager.imageedit.model.CutMode
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.EditorTool
import org.openfilemanager.imageedit.model.isInteractiveWith
import org.openfilemanager.ui.theme.OfmContentColors
import kotlin.math.roundToInt


private val checkerBrush: androidx.compose.ui.graphics.ShaderBrush by lazy {
    val cell = 12
    val bmp = Bitmap.createBitmap(cell * 2, cell * 2, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val p = android.graphics.Paint()
    p.color = 0xFF3A3A3A.toInt(); c.drawRect(0f, 0f, cell * 2f, cell * 2f, p)
    p.color = 0xFF565656.toInt()
    c.drawRect(0f, 0f, cell.toFloat(), cell.toFloat(), p)
    c.drawRect(cell.toFloat(), cell.toFloat(), cell * 2f, cell * 2f, p)
    androidx.compose.ui.graphics.ShaderBrush(
        android.graphics.BitmapShader(
            bmp, android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT
        )
    )
}


@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod", "NestedBlockDepth")
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawEditorFrame(
    preview: Bitmap?,
    state: EditorUiState,
    cropRect: FloatRect?,
    liveCut: LiveCut?,
    geom: () -> EditorCanvasGeom,
    textMeasurer: androidx.compose.ui.text.TextMeasurer,
    loupe: androidx.compose.ui.geometry.Offset? = null
) {
    val bmp = preview ?: return
    val g = geom()
    val origin = Offset(g.originX, g.originY)
    val frameSize = Size(g.outW * g.effScale, g.outH * g.effScale)
    // The cut tool can swap the transparency checkerboard for a solid backdrop
    // so the new edge is easy to judge. Preview only: it is never exported.
    when (if (state.tool == EditorTool.CUT) state.cutBackdrop else CutBackdrop.CHECKER) {
        CutBackdrop.CHECKER -> drawRect(brush = checkerBrush, topLeft = origin, size = frameSize)
        CutBackdrop.WHITE -> drawRect(OfmContentColors.OnMedia, topLeft = origin, size = frameSize)
        CutBackdrop.BLACK -> drawRect(OfmContentColors.MediaBackground, topLeft = origin, size = frameSize)
        CutBackdrop.RED -> drawRect(OfmContentColors.BackdropRed, topLeft = origin, size = frameSize)
    }
    drawImage(
        image = bmp.asImageBitmap(),
        dstOffset = IntOffset(g.originX.roundToInt(), g.originY.roundToInt()),
        dstSize = IntSize(
            (g.outW * g.effScale).roundToInt().coerceAtLeast(1),
            (g.outH * g.effScale).roundToInt().coerceAtLeast(1)
        )
    )

    if (liveCut != null) drawLiveCutOverlay(g, liveCut)

    // Polygon lasso: corners accumulate until the user closes the shape.
    if (state.tool == EditorTool.CUT && state.cutPolygon && state.cutPolygonPoints.isNotEmpty()) {
        val screen = state.cutPolygonPoints.map { g.docToScreen(it.first, it.second) }
        val p = Path().apply {
            moveTo(screen[0].x, screen[0].y)
            for (i in 1 until screen.size) lineTo(screen[i].x, screen[i].y)
        }
        drawPath(p, OfmContentColors.Guide, style = Stroke(scaled(2.5f)))
        for (pt in screen) {
            drawCircle(OfmContentColors.MediaBackground.copy(alpha = 0.55f), radius = scaled(9f), center = pt)
            drawCircle(OfmContentColors.Guide, radius = scaled(6.5f), center = pt)
            drawCircle(OfmContentColors.OnMedia, radius = scaled(2.5f), center = pt)
        }
    }
    // Closed shape waiting to be applied: draggable corners.
    if (state.tool == EditorTool.CUT && state.cutPreview != null && state.cutPreview.points.isNotEmpty()) {
        val screen = state.cutPreview.points.map { g.docToScreen(it.first, it.second) }
        val p = Path().apply {
            moveTo(screen[0].x, screen[0].y)
            for (i in 1 until screen.size) lineTo(screen[i].x, screen[i].y)
            close()
        }
        drawPath(p, OfmContentColors.Guide, style = Stroke(scaled(2.5f)))
        for (pt in screen) {
            drawCircle(OfmContentColors.MediaBackground.copy(alpha = 0.55f), radius = scaled(10f), center = pt)
            drawCircle(OfmContentColors.Guide, radius = scaled(7f), center = pt)
            drawCircle(OfmContentColors.OnMedia, radius = scaled(2.5f), center = pt)
        }
    }

    // Magnifier loupe following the finger while cutting.
    if (loupe != null && preview != null) {
        val bmp = preview
        val r = 60f * density
        val srcCenter = g.screenToOut(loupe)
        val mag = 2f
        val srcRadius = (r / g.effScale / mag).coerceAtLeast(2f)
        // Keep the source square CONSTANT so the zoom does not stretch when the
        // finger nears a border: shift the rect inward instead of shrinking it.
        val side = (srcRadius * 2f).toInt().coerceAtLeast(1)
            .coerceAtMost(minOf(bmp.width, bmp.height))
        val sx = (srcCenter.x - side / 2f).roundToInt().coerceIn(0, bmp.width - side)
        val sy = (srcCenter.y - side / 2f).roundToInt().coerceIn(0, bmp.height - side)
        val dst = androidx.compose.ui.geometry.Size(r * 2f, r * 2f)
        // Draw above the finger when there is room so the finger does not hide it.
        val center = if (loupe.y - r * 2f > 8f) Offset(loupe.x, loupe.y - r * 1.4f)
        else Offset(loupe.x, loupe.y + r * 1.4f)
        val dstOffset = Offset(center.x - r, center.y - r)
        val lens = Path().apply { addOval(Rect(center = center, radius = r)) }
        clipPath(lens) {
            drawImage(
                image = bmp.asImageBitmap(),
                srcOffset = IntOffset(sx, sy),
                srcSize = IntSize(side, side),
                dstOffset = IntOffset(dstOffset.x.toInt(), dstOffset.y.toInt()),
                dstSize = IntSize(dst.width.toInt(), dst.height.toInt())
            )
        }
        drawCrosshair(center)
        drawCircle(OfmContentColors.OnMedia, radius = r, center = center, style = Stroke(scaled(2f)))
    }

    if (state.tool != EditorTool.CROP && state.tool != EditorTool.DRAW && state.tool != EditorTool.CUT) {
        val sel = state.selected?.takeIf { it.isInteractiveWith(state.tool) }
        if (sel != null && sel !is EditLayer.Stroke) {
            val (corners, rotHandle) = g.layerHandles(sel)
            if (corners.size == 4) {
                val path = Path().apply {
                    moveTo(corners[0].x, corners[0].y)
                    for (i in 1 until 4) lineTo(corners[i].x, corners[i].y)
                    close()
                }
                drawPath(path, OfmContentColors.OnMedia.copy(alpha = 0.95f), style = Stroke(scaled(2f)))
                for (c in corners) {
                    drawCircle(
                        OfmContentColors.MediaBackground.copy(alpha = 0.55f),
                        radius = 5.5f * density,
                        center = c
                    )
                    drawCircle(OfmContentColors.OnMedia, radius = 4.5f * density, center = c)
                }
                val topMid = Offset((corners[0].x + corners[1].x) / 2f, (corners[0].y + corners[1].y) / 2f)
                drawLine(OfmContentColors.OnMedia, topMid, rotHandle, strokeWidth = scaled(2f))
                drawCircle(
                    OfmContentColors.MediaBackground.copy(alpha = 0.55f),
                    radius = 5.5f * density,
                    center = rotHandle
                )
                drawCircle(OfmContentColors.OnMedia, radius = 4.5f * density, center = rotHandle)
            }
        }
    }

    if (state.tool == EditorTool.CROP) {
        val rect = cropRect ?: g.fullPreCropRect()
        val c = g.cropCornersScreen(rect)
        val minX = c.minOf { it.x }.coerceIn(0f, size.width)
        val maxX = c.maxOf { it.x }.coerceIn(0f, size.width)
        val minY = c.minOf { it.y }.coerceIn(0f, size.height)
        val maxY = c.maxOf { it.y }.coerceIn(0f, size.height)
        val scrim = OfmContentColors.MediaBackground.copy(alpha = 0.55f)
        drawRect(scrim, topLeft = Offset(0f, 0f), size = Size(size.width, minY))
        drawRect(scrim, topLeft = Offset(0f, maxY), size = Size(size.width, size.height - maxY))
        drawRect(scrim, topLeft = Offset(0f, minY), size = Size(minX, maxY - minY))
        drawRect(scrim, topLeft = Offset(maxX, minY), size = Size((size.width - maxX).coerceAtLeast(0f), maxY - minY))

        val border = Path().apply {
            moveTo(c[0].x, c[0].y)
            for (i in 1 until 4) lineTo(c[i].x, c[i].y)
            close()
        }
        drawPath(border, OfmContentColors.OnMedia, style = Stroke(scaled(2.5f)))

        if (state.cropSession?.showGrid != false) {
            for (i in 1..2) {
                val f1 = Offset(c[0].x + (c[1].x - c[0].x) * i / 3f, c[0].y + (c[1].y - c[0].y) * i / 3f)
                val f2 = Offset(c[3].x + (c[2].x - c[3].x) * i / 3f, c[3].y + (c[2].y - c[3].y) * i / 3f)
                drawLine(OfmContentColors.OnMedia.copy(alpha = 0.6f), f1, f2, strokeWidth = scaled(1.2f))
                val h1 = Offset(c[0].x + (c[3].x - c[0].x) * i / 3f, c[0].y + (c[3].y - c[0].y) * i / 3f)
                val h2 = Offset(c[1].x + (c[2].x - c[1].x) * i / 3f, c[1].y + (c[2].y - c[1].y) * i / 3f)
                drawLine(OfmContentColors.OnMedia.copy(alpha = 0.6f), h1, h2, strokeWidth = scaled(1.2f))
            }
        }

        val d = 6f * density
        val edgeLen = 10f * density
        for ((handle, p) in g.cropHandlePoints(rect)) {
            val isCorner = handle == CropHandle.TOP_LEFT || handle == CropHandle.TOP_RIGHT ||
                handle == CropHandle.BOTTOM_RIGHT || handle == CropHandle.BOTTOM_LEFT
            if (isCorner) {
                drawRect(
                    OfmContentColors.MediaBackground.copy(alpha = 0.55f),
                    topLeft = Offset(p.x - d / 2f, p.y - d / 2f), size = Size(d, d)
                )
                drawRect(
                    OfmContentColors.OnMedia,
                    topLeft = Offset(p.x - d / 2f + 2f, p.y - d / 2f + 2f),
                    size = Size(d - 4f, d - 4f)
                )
            } else {
                val horizontal = handle == CropHandle.TOP || handle == CropHandle.BOTTOM
                val (w, h) = if (horizontal) edgeLen to 4f else 4f to edgeLen
                drawRect(
                    OfmContentColors.MediaBackground.copy(alpha = 0.55f),
                    topLeft = Offset(p.x - w / 2f, p.y - h / 2f), size = Size(w, h)
                )
                drawRect(
                    OfmContentColors.OnMedia,
                    topLeft = Offset(p.x - w / 2f + 1f, p.y - h / 2f + 1f),
                    size = Size(w - 2f, h - 2f)
                )
            }
        }

        val dims = state.cropSession?.frame
        if (dims != null) {
            val label = "${dims.width.roundToInt()} × ${dims.height.roundToInt()}"
            val textResult = textMeasurer.measure(
                label,
                style = androidx.compose.ui.text.TextStyle(
                    color = OfmContentColors.OnMedia,
                    fontSize = 12.sp,
                    background = OfmContentColors.MediaBackground.copy(alpha = 0.6f)
                )
            )
            val cxScreen = (minX + maxX) / 2f
            val badgeY = (minY - 14f * density).coerceAtLeast(4f)
            drawText(
                textResult,
                topLeft = Offset(cxScreen - textResult.size.width / 2f, badgeY)
            )
        }
    }
}

private val CutKeepColor = OfmContentColors.CutKeep
private val CutEraseColor = OfmContentColors.CutErase
private val CutRestoreColor = OfmContentColors.CutRestore
private val CutMosaicColor = OfmContentColors.CutMosaic

internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLiveCutOverlay(
    g: EditorCanvasGeom,
    live: LiveCut
) {
    val left = g.originX
    val top = g.originY
    val right = g.originX + g.outW * g.effScale
    val bottom = g.originY + g.outH * g.effScale
    if (live.points.isEmpty()) return
    clipRect(left, top, right, bottom) {
        when (live.mode) {
            CutMode.ERASER, CutMode.RESTORE, CutMode.MOSAIC -> {
                val color = when (live.mode) {
                    CutMode.ERASER -> CutEraseColor
                    CutMode.RESTORE -> CutRestoreColor
                    else -> CutMosaicColor
                }
                val screen = live.points.map { g.docToScreen(it.first, it.second) }
                val radius = live.brushScreenPx / 2f
                if (screen.size >= 2) {
                    val path = Path().apply {
                        moveTo(screen[0].x, screen[0].y)
                        for (i in 1 until screen.size) lineTo(screen[i].x, screen[i].y)
                    }
                    drawPath(path, color.copy(alpha = 0.35f), style = Stroke(live.brushScreenPx))
                }
                val head = screen.last()
                drawCircle(color.copy(alpha = 0.18f), radius = radius, center = head)
                drawCircle(color, radius = radius, center = head, style = Stroke(scaled(1.5f)))
                drawCircle(color, radius = scaled(3f), center = head)
            }
            CutMode.KEEP, CutMode.ERASE -> {
                if (live.points.size < 2) return@clipRect
                val screen = live.points.map { g.docToScreen(it.first, it.second) }
                val path = Path().apply {
                    moveTo(screen[0].x, screen[0].y)
                    for (i in 1 until screen.size) lineTo(screen[i].x, screen[i].y)
                    if (screen.size >= 3) close()
                }
                val accent = if (live.mode == CutMode.KEEP) CutKeepColor else CutEraseColor
                if (live.mode == CutMode.KEEP) {
                    if (screen.size >= 3) {
                        val outside = Path().apply {
                            addRect(Rect(Offset.Zero, size))
                            addPath(path)
                            fillType = PathFillType.EvenOdd
                        }
                        drawPath(outside, OfmContentColors.MediaBackground.copy(alpha = 0.62f))
                    }
                } else {
                    drawPath(path, CutEraseColor.copy(alpha = 0.45f))
                }
                drawPath(path, OfmContentColors.MediaBackground.copy(alpha = 0.55f), style = Stroke(scaled(5f)))
                drawPath(path, accent, style = Stroke(scaled(2.5f)))
                drawCircle(
                    OfmContentColors.MediaBackground.copy(alpha = 0.55f),
                    radius = scaled(9f),
                    center = screen[0]
                )
                drawCircle(accent, radius = scaled(6.5f), center = screen[0])
                drawCircle(OfmContentColors.OnMedia, radius = scaled(2.5f), center = screen[0])
                val head = screen.last()
                drawCircle(OfmContentColors.OnMedia, radius = scaled(5f), center = head)
            }
            CutMode.WAND -> Unit
        }
    }
}

private const val REFERENCE_DENSITY = 2.5f

private fun androidx.compose.ui.graphics.drawscope.DrawScope.scaled(px: Float): Float =
    px * density / REFERENCE_DENSITY

/** Dual-tone crosshair marking the exact pixel under the finger. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCrosshair(center: Offset) {
    val arm = scaled(14f)
    val strokes = listOf(
        OfmContentColors.MediaBackground.copy(alpha = 0.7f) to scaled(5f),
        OfmContentColors.OnMedia to scaled(2f)
    )
    for ((color, width) in strokes) {
        drawLine(color, center - Offset(arm, 0f), center + Offset(arm, 0f), strokeWidth = width)
        drawLine(color, center - Offset(0f, arm), center + Offset(0f, arm), strokeWidth = width)
    }
}
