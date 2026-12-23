@file:Suppress("MagicNumber")

package org.openfilemanager.imageedit.draft

import org.openfilemanager.imageedit.model.BrushStyle
import org.openfilemanager.imageedit.model.CutCombine
import org.openfilemanager.imageedit.model.CutOp
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.EditorFontFamily
import org.openfilemanager.imageedit.model.PipCrop
import org.openfilemanager.imageedit.model.PipFit
import org.openfilemanager.imageedit.model.PipMask
import org.openfilemanager.imageedit.model.PipStyle
import org.openfilemanager.imageedit.model.ShapeKind
import org.openfilemanager.imageedit.model.TextAlignment
import org.openfilemanager.core.imageedit.Adjust
import org.openfilemanager.core.imageedit.FloatRect
import org.openfilemanager.core.imageedit.ImageTransform

object EditorDraftCodec {
    private const val MAGIC = "OFMDRAFT"
    const val VERSION = 5

    fun encode(d: EditorDraft): String {
        val w = DraftFieldWriter()
        w.str(MAGIC); w.int(VERSION)
        w.str(d.imagePath); w.long(d.imageSize); w.long(d.imageModified)
        with(d.transform) {
            w.int(quarterTurns); w.bool(flipH); w.bool(flipV); w.float(freeRotation)
            w.optional(crop) { r -> w.float(r.left); w.float(r.top); w.float(r.right); w.float(r.bottom) }
        }
        with(d.adjust) { w.int(brightness); w.int(contrast); w.int(saturation); w.int(warmth); w.int(vignette) }
        w.long(d.nextId); w.optional(d.selectedLayerId) { w.long(it) }
        w.int(d.layers.size); d.layers.forEach { w.layer(it) }
        w.int(d.cutOps.size); d.cutOps.forEach { w.cutOp(it) }
        return w.toString()
    }

    fun decode(text: String): EditorDraft? = runCatching {
        val r = DraftFieldReader(text)
        require(r.str() == MAGIC)
        val version = r.int()
        require(version in 1..VERSION)
        val path = r.str(); val size = r.long(); val modified = r.long()
        val transform = ImageTransform(
            quarterTurns = r.int(), flipH = r.bool(), flipV = r.bool(), freeRotation = r.float(),
            crop = r.optional { FloatRect(r.float(), r.float(), r.float(), r.float()) }
        )
        val adjust = Adjust(r.int(), r.int(), r.int(), r.int(), r.int())
        val nextId = r.long(); val selected = r.optional { r.long() }
        val layers = List(r.count()) { r.layer(version) }
        val cutOps = List(r.count()) { r.cutOp(version) }
        require(r.atEnd())
        EditorDraft(path, size, modified, transform, adjust, layers, cutOps, selected, nextId)
    }.getOrNull()

    private fun DraftFieldWriter.common(l: EditLayer) {
        long(l.id); float(l.centerX); float(l.centerY); float(l.rotation); float(l.opacity); bool(l.visible)
    }

    private fun DraftFieldWriter.layer(dl: DraftLayer) {
        when (dl) {
            is DraftLayer.ImageSpec -> with(dl.spec) {
                str("image")
                long(id); float(centerX); float(centerY); float(rotation); float(opacity); bool(visible)
                float(docWidth); optional(docHeight) { float(it) }; bool(flipH); bool(flipV); str(sourcePath)
                float(crop.left); float(crop.top); float(crop.right); float(crop.bottom); str(fit.name)
                style(style)
            }
            is DraftLayer.Plain -> when (val l = dl.layer) {
                is EditLayer.Text -> {
                    str("text"); common(l)
                    str(l.text); float(l.fontSizePx); long(l.color); optional(l.bgColor) { long(it) }
                    str(l.alignment.name); str(l.fontFamily.name)
                    bool(l.bold); bool(l.shadow); bool(l.outline); float(l.outlineWidthPx)
                    bool(l.italic); bool(l.underline); bool(l.strike)
                    float(l.lineSpacing); float(l.letterSpacing); float(l.boxWidthFrac)
                    optional(l.outlineColor) { long(it) }; long(l.shadowColor)
                }
                is EditLayer.Stroke -> {
                    str("stroke"); common(l)
                    points(l.points); long(l.color); float(l.widthPx); str(l.style.name)
                }
                is EditLayer.Shape -> {
                    str("shape"); common(l)
                    str(l.kind.name); float(l.x1); float(l.y1); float(l.x2); float(l.y2)
                    long(l.strokeColor); optional(l.fillColor) { long(it) }; float(l.strokeWidthPx)
                    optional(l.bubbleText) { str(it) }; long(l.textColor)
                    optional(l.outlineColor) { long(it) }
                }
                is EditLayer.Image -> error("unreachable: guarded by DraftLayer.Plain")
            }
        }
    }

    private fun DraftFieldWriter.style(s: PipStyle) {
        str(s.mask.name); float(s.cornerRadiusFrac); float(s.borderWidthFrac); long(s.borderColor)
        bool(s.shadow); float(s.shadowRadiusFrac); float(s.shadowOffsetYFrac); long(s.shadowColor)
        optional(s.backgroundColor) { long(it) }; float(s.frameWidthFrac); long(s.frameColor); bool(s.polaroid)
    }

    private fun DraftFieldWriter.cutOp(op: CutOp) {
        when (op) {
            is CutOp.Keep -> {
                str("keep"); points(op.points); int(op.feather)
                optional(op.autoCrop) { r -> float(r.left); float(r.top); float(r.right); float(r.bottom) }
                str(op.combine.name)
            }
            is CutOp.Erase -> { str("erase"); points(op.points); int(op.feather); str(op.combine.name) }
            is CutOp.Wand -> {
                str("wand"); float(op.x); float(op.y); int(op.tolerance); int(op.edgeStop)
                int(op.feather); int(op.choke); bool(op.global); str(op.combine.name)
            }
            is CutOp.Invert -> str("invert")
            is CutOp.AutoBg -> {
                str("autobg"); int(op.tolerance); int(op.edgeStop); int(op.feather); int(op.choke)
                str(op.combine.name)
            }
            is CutOp.EraseStroke -> { str("erasestroke"); points(op.points); float(op.widthDoc); int(op.hardness) }
            is CutOp.Restore -> { str("restore"); points(op.points); float(op.widthDoc); int(op.hardness) }
            is CutOp.Pixelate -> { str("pixelate"); points(op.points); float(op.widthDoc); float(op.cellFrac) }
        }
    }

    private fun DraftFieldReader.layer(version: Int): DraftLayer = when (str()) {
        "image" -> DraftLayer.ImageSpec(
            ImageLayerSpec(
                id = long(), centerX = float(), centerY = float(), rotation = float(), opacity = float(), visible = bool(),
                docWidth = float(), docHeight = optional { float() }, flipH = bool(), flipV = bool(), sourcePath = str(),
                crop = PipCrop(float(), float(), float(), float()), fit = enum<PipFit>(), style = style()
            )
        )
        "text" -> DraftLayer.Plain(
            EditLayer.Text(
                id = long(), centerX = float(), centerY = float(), rotation = float(), opacity = float(), visible = bool(),
                text = str(), fontSizePx = float(), color = long(), bgColor = optional { long() },
                alignment = enum<TextAlignment>(), fontFamily = enum<EditorFontFamily>(),
                bold = bool(), shadow = bool(), outline = bool(), outlineWidthPx = float(),
                italic = bool(), underline = bool(), strike = bool(),
                lineSpacing = float(), letterSpacing = float(), boxWidthFrac = float(),
                outlineColor = optional { long() }, shadowColor = long()
            )
        )
        "stroke" -> DraftLayer.Plain(
            EditLayer.Stroke(
                id = long(), centerX = float(), centerY = float(), rotation = float(), opacity = float(), visible = bool(),
                points = points(), color = long(), widthPx = float(), style = enum<BrushStyle>()
            )
        )
        "shape" -> DraftLayer.Plain(
            EditLayer.Shape(
                id = long(), centerX = float(), centerY = float(), rotation = float(), opacity = float(), visible = bool(),
                kind = enum<ShapeKind>(), x1 = float(), y1 = float(), x2 = float(), y2 = float(),
                strokeColor = long(), fillColor = optional { long() }, strokeWidthPx = float(),
                bubbleText = optional { str() }, textColor = long(),
                outlineColor = if (version >= 2) optional { long() } else null
            )
        )
        else -> error("unknown layer tag")
    }

    private fun DraftFieldReader.style() = PipStyle(
        mask = enum<PipMask>(), cornerRadiusFrac = float(), borderWidthFrac = float(), borderColor = long(),
        shadow = bool(), shadowRadiusFrac = float(), shadowOffsetYFrac = float(), shadowColor = long(),
        backgroundColor = optional { long() }, frameWidthFrac = float(), frameColor = long(), polaroid = bool()
    )

    private fun DraftFieldReader.cutOp(version: Int): CutOp = when (str()) {
        "keep" -> CutOp.Keep(
            points(), int(),
            if (version >= 4) optional { FloatRect(float(), float(), float(), float()) } else null,
            combine(version)
        )
        "erase" -> CutOp.Erase(points(), int(), combine(version))
        "wand" -> CutOp.Wand(
            float(), float(), int(), int(), int(),
            if (version >= 3) int() else 0,
            if (version >= 4) bool() else false,
            combine(version)
        )
        "invert" -> CutOp.Invert
        "autobg" -> CutOp.AutoBg(int(), int(), int(), if (version >= 3) int() else 0, combine(version))
        "erasestroke" -> CutOp.EraseStroke(points(), float(), int())
        "restore" -> CutOp.Restore(points(), float(), int())
        "pixelate" -> CutOp.Pixelate(points(), float(), float())
        else -> error("unknown cut op tag")
    }

    /** Drafts before version 5 did not store the combine mode. */
    private fun DraftFieldReader.combine(version: Int): CutCombine =
        if (version >= 5) enum<CutCombine>() else CutCombine.SUBTRACT
}

internal class DraftFieldWriter {
    private val sb = StringBuilder()
    fun str(v: String) { sb.append(v.length).append(':').append(v) }
    fun int(v: Int) = str(v.toString())
    fun long(v: Long) = str(v.toString())
    fun float(v: Float) = str(v.toString())
    fun bool(v: Boolean) = str(if (v) "1" else "0")
    fun <T : Any> optional(v: T?, write: (T) -> Unit) {
        if (v == null) bool(false) else { bool(true); write(v) }
    }
    fun points(p: List<Pair<Float, Float>>) = str(p.joinToString(",") { "${it.first},${it.second}" })
    override fun toString() = sb.toString()
}

internal class DraftFieldReader(private val s: String) {
    private var pos = 0
    fun atEnd() = pos == s.length

    fun str(): String {
        val colon = s.indexOf(':', pos)
        require(colon > pos) { "bad field" }
        val len = s.substring(pos, colon).toInt()
        require(len >= 0) { "bad length" }
        val start = colon + 1
        val end = start + len
        require(end <= s.length) { "truncated" }
        pos = end
        return s.substring(start, end)
    }

    fun int() = str().toInt()
    fun long() = str().toLong()
    fun float() = str().toFloat()
    fun bool(): Boolean = when (str()) { "1" -> true; "0" -> false; else -> error("bad bool") }
    fun <T> optional(read: () -> T): T? = if (bool()) read() else null
    inline fun <reified E : Enum<E>> enum(): E = enumValueOf<E>(str())

    fun count(): Int = int().also { require(it in 0..200_000) { "bad count" } }

    fun points(): List<Pair<Float, Float>> {
        val t = str()
        if (t.isEmpty()) return emptyList()
        val p = t.split(',')
        require(p.size % 2 == 0) { "odd point list" }
        return List(p.size / 2) { p[it * 2].toFloat() to p[it * 2 + 1].toFloat() }
    }
}
