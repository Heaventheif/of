package org.openfilemanager.imageedit.engine

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.TextAlignment
import org.openfilemanager.core.imageedit.Affine2
import kotlin.math.ceil
import kotlin.math.max


object TextRenderer {

    private fun typefaceOf(layer: EditLayer.Text, fonts: EditorFonts): Typeface =
        fonts.resolve(layer.fontFamily, layer.bold, layer.italic)

    private fun autoOutlineColor(textColor: Int): Int {
        val lum = (Color.red(textColor) * 0.299f + Color.green(textColor) * 0.587f +
            Color.blue(textColor) * 0.114f) / 255f
        return if (lum > 0.5f) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }

    private fun textPaintOf(layer: EditLayer.Text, style: Paint.Style, alpha: Int, fonts: EditorFonts): TextPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = layer.color.toInt()
            textSize = layer.fontSizePx
            typeface = typefaceOf(layer, fonts)
            isUnderlineText = layer.underline
            isStrikeThruText = layer.strike
            letterSpacing = layer.letterSpacing
            this.alpha = alpha
            if (style == Paint.Style.STROKE) {
                this.style = Paint.Style.STROKE
                strokeWidth = if (layer.outlineWidthPx > 0f) layer.outlineWidthPx else layer.fontSizePx * 0.08f
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                color = layer.outlineColor?.toInt() ?: autoOutlineColor(layer.color.toInt())
                this.alpha = alpha
            } else if (layer.shadow) {
                setShadowLayer(
                    layer.fontSizePx * 0.12f, layer.fontSizePx * 0.05f, layer.fontSizePx * 0.05f,
                    layer.shadowColor.toInt()
                )
            }
        }

    fun textMaxWidth(layer: EditLayer.Text, docW: Float): Float =
        max(layer.fontSizePx, docW * layer.boxWidthFrac.coerceIn(0.1f, 1f))

    @Suppress("DEPRECATION")
    private fun buildLayout(layer: EditLayer.Text, paint: TextPaint, width: Int): StaticLayout {
        val text = layer.text.ifEmpty { " " }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(1))
            .setAlignment(
                when (layer.alignment) {
                    TextAlignment.START -> Layout.Alignment.ALIGN_NORMAL
                    TextAlignment.CENTER -> Layout.Alignment.ALIGN_CENTER
                    TextAlignment.END -> Layout.Alignment.ALIGN_OPPOSITE
                }
            )
            .setLineSpacing(0f, layer.lineSpacing.coerceIn(0.5f, 3f))
            .setIncludePad(true)
            .build()
    }

    fun textLayout(
        layer: EditLayer.Text,
        maxDocWidth: Float,
        alpha: Int = 255,
        style: Paint.Style = Paint.Style.FILL,
        fonts: EditorFonts
    ): StaticLayout {
        val paint = textPaintOf(layer, style, alpha, fonts)
        val wide = buildLayout(layer, paint, ceil(max(1f, maxDocWidth)).toInt())
        var w = 0f
        for (i in 0 until wide.lineCount) w = max(w, wide.getLineWidth(i))
        val finalWidth = ceil(w).toInt().coerceAtLeast(1) + 2
        return if (finalWidth == wide.width) wide else buildLayout(layer, paint, finalWidth)
    }

    fun textContentSize(layer: EditLayer.Text, maxDocWidth: Float, fonts: EditorFonts): Pair<Float, Float> {
        val sl = textLayout(layer, maxDocWidth, fonts = fonts)
        return Pair(sl.width.toFloat(), sl.height.toFloat())
    }

    internal fun drawTextLayer(
        canvas: Canvas, layer: EditLayer.Text, full: Affine2, upright: Affine2, docW: Float, fonts: EditorFonts
    ) {
        val maxW = textMaxWidth(layer, docW)
        val alpha = (layer.opacity * 255).toInt().coerceIn(0, 255)
        val fillLayout = textLayout(layer, maxW, alpha, fonts = fonts)
        val w = fillLayout.width.toFloat()
        val h = fillLayout.height.toFloat()
        if (w <= 0f || h <= 0f) return

        val total = ImageRenderer.uprightPlacement(
            Affine2.rotationDegrees(layer.rotation), full, upright, layer.centerX, layer.centerY
        )

        canvas.save()
        canvas.concat(ImageRenderer.toAndroidMatrix(total))
        canvas.translate(-w / 2f, -h / 2f)

        if (layer.bgColor != null) {
            val pad = layer.fontSizePx * ImageRenderer.TEXT_PADDING
            val bgArgb = layer.bgColor.toInt()
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = bgArgb
                this.alpha = (Color.alpha(bgArgb) * layer.opacity).toInt().coerceIn(0, 255)
            }
            canvas.drawRoundRect(
                RectF(-pad, -pad, w + pad, h + pad),
                layer.fontSizePx * 0.35f, layer.fontSizePx * 0.35f, bg
            )
        }

        if (layer.outline) {
            textLayout(layer, maxW, alpha, Paint.Style.STROKE, fonts).draw(canvas)
        }
        fillLayout.draw(canvas)
        canvas.restore()
    }

}
