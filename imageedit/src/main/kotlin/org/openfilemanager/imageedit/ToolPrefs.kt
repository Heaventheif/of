package org.openfilemanager.imageedit

import android.content.Context
import android.content.SharedPreferences
import org.openfilemanager.imageedit.model.BrushStyle
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.EditorFontFamily
import org.openfilemanager.imageedit.model.PipMask
import org.openfilemanager.imageedit.model.PipStyle
import org.openfilemanager.imageedit.model.ShapeKind
import org.openfilemanager.imageedit.model.TextAlignment

/**
 * Last-used tool settings, kept across images and app restarts. Only styling is
 * stored: crop, rotate, cut and adjustments belong to one image and are not.
 */
internal class ToolPrefs(context: Context) {
    private val p = context.getSharedPreferences("ofm_editor_tools", Context.MODE_PRIVATE)

    fun restore(s: EditorUiState) = s.copy(
        drawColor = p.getLong("draw.color", s.drawColor),
        drawWidthScreenPx = p.getFloat("draw.width", s.drawWidthScreenPx),
        drawStyle = p.enum("draw.style", s.drawStyle),
        shapeKind = p.enum("shape.kind", s.shapeKind),
        shapeStrokeColor = p.getLong("shape.stroke", s.shapeStrokeColor),
        shapeFillColor = p.color("shape.fill", s.shapeFillColor),
        shapeOutlineColor = p.color("shape.outline", s.shapeOutlineColor),
        shapeWidthScreenPx = p.getFloat("shape.width", s.shapeWidthScreenPx)
    )

    fun save(s: EditorUiState) {
        p.edit()
            .putLong("draw.color", s.drawColor)
            .putFloat("draw.width", s.drawWidthScreenPx)
            .putString("draw.style", s.drawStyle.name)
            .putString("shape.kind", s.shapeKind.name)
            .putLong("shape.stroke", s.shapeStrokeColor)
            .putLong("shape.fill", s.shapeFillColor ?: NO_COLOR)
            .putLong("shape.outline", s.shapeOutlineColor ?: NO_COLOR)
            .putFloat("shape.width", s.shapeWidthScreenPx)
            .apply()
    }

    /** Sizes are stored relative to the image so they look the same on any resolution. */
    fun saveText(t: EditLayer.Text, docMinSide: Float) {
        p.edit()
            .putFloat("text.size", t.fontSizePx / docMinSide)
            .putFloat("text.outlineWidth", t.outlineWidthPx / t.fontSizePx.coerceAtLeast(1f))
            .putLong("text.color", t.color)
            .putLong("text.bg", t.bgColor ?: NO_COLOR)
            .putString("text.align", t.alignment.name)
            .putString("text.font", t.fontFamily.name)
            .putBoolean("text.bold", t.bold)
            .putBoolean("text.italic", t.italic)
            .putBoolean("text.underline", t.underline)
            .putBoolean("text.strike", t.strike)
            .putBoolean("text.shadow", t.shadow)
            .putBoolean("text.outline", t.outline)
            .putLong("text.outlineColor", t.outlineColor ?: NO_COLOR)
            .putLong("text.shadowColor", t.shadowColor)
            .putFloat("text.lineSpacing", t.lineSpacing)
            .putFloat("text.letterSpacing", t.letterSpacing)
            .putFloat("text.boxWidth", t.boxWidthFrac)
            .apply()
    }

    fun styled(t: EditLayer.Text, docMinSide: Float): EditLayer.Text {
        if (!p.contains("text.size")) return t
        val size = p.getFloat("text.size", 0f) * docMinSide
        return t.copy(
            fontSizePx = size,
            outlineWidthPx = p.getFloat("text.outlineWidth", 0f) * size,
            color = p.getLong("text.color", t.color),
            bgColor = p.color("text.bg", t.bgColor),
            alignment = p.enum("text.align", t.alignment),
            fontFamily = p.enum("text.font", t.fontFamily),
            bold = p.getBoolean("text.bold", t.bold),
            italic = p.getBoolean("text.italic", t.italic),
            underline = p.getBoolean("text.underline", t.underline),
            strike = p.getBoolean("text.strike", t.strike),
            shadow = p.getBoolean("text.shadow", t.shadow),
            outline = p.getBoolean("text.outline", t.outline),
            outlineColor = p.color("text.outlineColor", t.outlineColor),
            shadowColor = p.getLong("text.shadowColor", t.shadowColor),
            lineSpacing = p.getFloat("text.lineSpacing", t.lineSpacing),
            letterSpacing = p.getFloat("text.letterSpacing", t.letterSpacing),
            boxWidthFrac = p.getFloat("text.boxWidth", t.boxWidthFrac)
        )
    }

    fun savePip(s: PipStyle) {
        p.edit()
            .putString("pip.mask", s.mask.name)
            .putFloat("pip.corner", s.cornerRadiusFrac)
            .putFloat("pip.borderWidth", s.borderWidthFrac)
            .putLong("pip.borderColor", s.borderColor)
            .putBoolean("pip.shadow", s.shadow)
            .putFloat("pip.shadowRadius", s.shadowRadiusFrac)
            .putFloat("pip.shadowOffset", s.shadowOffsetYFrac)
            .putLong("pip.shadowColor", s.shadowColor)
            .putLong("pip.bg", s.backgroundColor ?: NO_COLOR)
            .putFloat("pip.frameWidth", s.frameWidthFrac)
            .putLong("pip.frameColor", s.frameColor)
            .putBoolean("pip.polaroid", s.polaroid)
            .apply()
    }

    fun pip(d: PipStyle = PipStyle()) = PipStyle(
        mask = p.enum("pip.mask", d.mask),
        cornerRadiusFrac = p.getFloat("pip.corner", d.cornerRadiusFrac),
        borderWidthFrac = p.getFloat("pip.borderWidth", d.borderWidthFrac),
        borderColor = p.getLong("pip.borderColor", d.borderColor),
        shadow = p.getBoolean("pip.shadow", d.shadow),
        shadowRadiusFrac = p.getFloat("pip.shadowRadius", d.shadowRadiusFrac),
        shadowOffsetYFrac = p.getFloat("pip.shadowOffset", d.shadowOffsetYFrac),
        shadowColor = p.getLong("pip.shadowColor", d.shadowColor),
        backgroundColor = p.color("pip.bg", d.backgroundColor),
        frameWidthFrac = p.getFloat("pip.frameWidth", d.frameWidthFrac),
        frameColor = p.getLong("pip.frameColor", d.frameColor),
        polaroid = p.getBoolean("pip.polaroid", d.polaroid)
    )

    private fun SharedPreferences.color(key: String, default: Long?): Long? =
        if (!contains(key)) default else getLong(key, NO_COLOR).takeIf { it != NO_COLOR }

    private inline fun <reified E : Enum<E>> SharedPreferences.enum(key: String, default: E): E =
        getString(key, null)?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default

    private companion object {
        /** Colours are unsigned 32-bit ARGB, so a negative value is never a colour. */
        const val NO_COLOR = -1L
    }
}
