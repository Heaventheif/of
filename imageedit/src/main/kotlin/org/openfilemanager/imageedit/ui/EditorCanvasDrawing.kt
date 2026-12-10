package org.openfilemanager.imageedit.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.drawText
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.LiveCut
import org.openfilemanager.imageedit.model.CutMode
import org.openfilemanager.core.imageedit.CropHandle
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.EditorTool
import org.openfilemanager.imageedit.model.isInteractiveWith
import org.openfilemanager.core.imageedit.FloatRect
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
        android.graphics.BitmapShader(bmp, android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT)
    )
}


internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawEditorFrame(
    preview: Bitmap?,
    state: EditorUiState,
    cropRect: FloatRect?,
    liveCut: LiveCut?,
    geom: () -> Layer0Geom,
    textMeasurer: androidx.compose.ui.text.TextMeasurer
) {
    val bmp = preview ?: return
    val g = geom()
    drawRect(
        brush = checkerBrush,
        topLeft = Offset(g.originX, g.originY),
        size = Size(g.outW * g.effScale, g.outH * g.effScale)
    )
    drawImage(
        image = bmp.asImageBitmap(),
        dstOffset = IntOffset(g.originX.roundToInt(), g.originY.roundToInt()),
        dstSize = IntSize(
            (g.outW * g.effScale).roundToInt().coerceAtLeast(1),
            (g.outH * g.effScale).roundToInt().coerceAtLeast(1)
        )
    )

    if (liveCut != null) drawLiveCutOverlay(g, liveCut)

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
                drawPath(path, Color.White.copy(alpha = 0.95f), style = Stroke(2f))
                for (c in corners) {
                    drawCircle(Color.Black.copy(alpha = 0.55f), radius = 14f, center = c)
                    drawCircle(Color.White, radius = 11f, center = c)
                }
                val topMid = Offset((corners[0].x + corners[1].x) / 2f, (corners[0].y + corners[1].y) / 2f)
                drawLine(Color.White, topMid, rotHandle, strokeWidth = 2f)
                drawCircle(Color.Black.copy(alpha = 0.55f), radius = 14f, center = rotHandle)
                drawCircle(Color.White, radius = 11f, center = rotHandle)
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
        val scrim = Color.Black.copy(alpha = 0.55f)
        drawRect(scrim, topLeft = Offset(0f, 0f), size = Size(size.width, minY))
        drawRect(scrim, topLeft = Offset(0f, maxY), size = Size(size.width, size.height - maxY))
        drawRect(scrim, topLeft = Offset(0f, minY), size = Size(minX, maxY - minY))
        drawRect(scrim, topLeft = Offset(maxX, minY), size = Size((size.width - maxX).coerceAtLeast(0f), maxY - minY))

        val border = Path().apply {
            moveTo(c[0].x, c[0].y)
            for (i in 1 until 4) lineTo(c[i].x, c[i].y)
            close()
        }
        drawPath(border, Color.White, style = Stroke(2.5f))

        if (state.cropSession?.showGrid != false) {
            for (i in 1..2) {
                val f1 = Offset(c[0].x + (c[1].x - c[0].x) * i / 3f, c[0].y + (c[1].y - c[0].y) * i / 3f)
                val f2 = Offset(c[3].x + (c[2].x - c[3].x) * i / 3f, c[3].y + (c[2].y - c[3].y) * i / 3f)
                drawLine(Color.White.copy(alpha = 0.6f), f1, f2, strokeWidth = 1.2f)
                val h1 = Offset(c[0].x + (c[3].x - c[0].x) * i / 3f, c[0].y + (c[3].y - c[0].y) * i / 3f)
                val h2 = Offset(c[1].x + (c[2].x - c[1].x) * i / 3f, c[1].y + (c[2].y - c[1].y) * i / 3f)
                drawLine(Color.White.copy(alpha = 0.6f), h1, h2, strokeWidth = 1.2f)
            }
        }

        val d = 12f
        val edgeLen = 20f
        for ((handle, p) in g.cropHandlePoints(rect)) {
            val isCorner = handle == CropHandle.TOP_LEFT || handle == CropHandle.TOP_RIGHT ||
                handle == CropHandle.BOTTOM_RIGHT || handle == CropHandle.BOTTOM_LEFT
            if (isCorner) {
                drawRect(
                    Color.Black.copy(alpha = 0.55f),
                    topLeft = Offset(p.x - d / 2f, p.y - d / 2f), size = Size(d, d)
                )
                drawRect(
                    Color.White,
                    topLeft = Offset(p.x - d / 2f + 2f, p.y - d / 2f + 2f),
                    size = Size(d - 4f, d - 4f)
                )
            } else {
                val horizontal = handle == CropHandle.TOP || handle == CropHandle.BOTTOM
                val (w, h) = if (horizontal) edgeLen to 4f else 4f to edgeLen
                drawRect(
                    Color.Black.copy(alpha = 0.55f),
                    topLeft = Offset(p.x - w / 2f, p.y - h / 2f), size = Size(w, h)
                )
                drawRect(
                    Color.White,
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
                    color = Color.White,
                    fontSize = 12.sp,
                    background = Color.Black.copy(alpha = 0.6f)
                )
            )
            val cxScreen = (minX + maxX) / 2f
            val badgeY = (minY - 28f).coerceAtLeast(4f)
            drawText(
                textResult,
                topLeft = Offset(cxScreen - textResult.size.width / 2f, badgeY)
            )
        }
    }
}

private val CutKeepColor = Color(0xFF00E5FF)
private val CutEraseColor = Color(0xFFFF5252)
private val CutRestoreColor = Color(0xFF00E676)
private val CutMosaicColor = Color(0xFFFFB300)

internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLiveCutOverlay(
    g: Layer0Geom,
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
                    drawPath(path, color.copy(alpha = 0.35f), style = Stroke(radius))
                }
                val head = screen.last()
                drawCircle(color.copy(alpha = 0.18f), radius = radius, center = head)
                drawCircle(color, radius = radius, center = head, style = Stroke(1.5f))
                drawCircle(color, radius = 3f, center = head)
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
                        drawPath(outside, Color.Black.copy(alpha = 0.62f))
                    }
                } else {
                    drawPath(path, CutEraseColor.copy(alpha = 0.45f))
                }
                drawPath(path, Color.Black.copy(alpha = 0.55f), style = Stroke(5f))
                drawPath(path, accent, style = Stroke(2.5f))
                drawCircle(Color.Black.copy(alpha = 0.55f), radius = 9f, center = screen[0])
                drawCircle(accent, radius = 6.5f, center = screen[0])
                drawCircle(Color.White, radius = 2.5f, center = screen[0])
                val head = screen.last()
                drawCircle(Color.White, radius = 5f, center = head)
            }
            CutMode.WAND -> Unit
        }
    }
}
