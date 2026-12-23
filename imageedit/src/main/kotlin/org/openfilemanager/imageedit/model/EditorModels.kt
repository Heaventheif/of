package org.openfilemanager.imageedit.model

import android.graphics.Bitmap
import org.openfilemanager.core.imageedit.FloatRect

val EDITABLE_IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "heif")

fun isEditableImage(path: String): Boolean =
    EDITABLE_IMAGE_EXTENSIONS.contains(path.substringAfterLast('.', "").lowercase())

typealias Argb = Long

enum class EditorTool { NONE, ADJUST, CROP, CUT, ROTATE, TEXT, DRAW, SHAPES, IMAGE }

enum class BrushStyle { PEN, MARKER, NEON }

enum class TextAlignment { START, CENTER, END }

enum class EditorFontGroup { ARABIC, ENGLISH }

enum class EditorFontFamily(
    val systemName: String,
    val group: EditorFontGroup,
    val asset: String? = null,
    val assetBold: String? = null
) {
    DEFAULT("sans-serif", EditorFontGroup.ENGLISH),
    SANS("sans-serif", EditorFontGroup.ENGLISH),
    SERIF("serif", EditorFontGroup.ENGLISH),
    MONOSPACE("monospace", EditorFontGroup.ENGLISH),
    CURSIVE("cursive", EditorFontGroup.ENGLISH),

    AR_AMIRI("serif", EditorFontGroup.ARABIC, "Amiri-Regular.ttf", "Amiri-Bold.ttf"),
    AR_SCHEHERAZADE("serif", EditorFontGroup.ARABIC, "ScheherazadeNew-Regular.ttf", "ScheherazadeNew-Bold.ttf"),
    AR_TAJAWAL("sans-serif", EditorFontGroup.ARABIC, "Tajawal-Regular.ttf", "Tajawal-Bold.ttf"),
    AR_ALMARAI("sans-serif", EditorFontGroup.ARABIC, "Almarai-Regular.ttf", "Almarai-Bold.ttf"),
    AR_LATEEF("serif", EditorFontGroup.ARABIC, "Lateef-Regular.ttf", null),

    AR_NASKH("serif", EditorFontGroup.ARABIC),
    AR_SANS("sans-serif", EditorFontGroup.ARABIC),
    AR_MEDIUM("sans-serif-medium", EditorFontGroup.ARABIC),
    AR_LIGHT("sans-serif-light", EditorFontGroup.ARABIC),
    AR_CONDENSED("sans-serif-condensed", EditorFontGroup.ARABIC),
    AR_BLACK("sans-serif-black", EditorFontGroup.ARABIC),

    EN_THIN("sans-serif-thin", EditorFontGroup.ENGLISH),
    EN_LIGHT("sans-serif-light", EditorFontGroup.ENGLISH),
    EN_MEDIUM("sans-serif-medium", EditorFontGroup.ENGLISH),
    EN_BLACK("sans-serif-black", EditorFontGroup.ENGLISH),
    EN_CONDENSED("sans-serif-condensed", EditorFontGroup.ENGLISH),
    EN_CASUAL("casual", EditorFontGroup.ENGLISH),
    EN_SMALLCAPS("sans-serif-smallcaps", EditorFontGroup.ENGLISH),
    EN_SERIF_MONO("serif-monospace", EditorFontGroup.ENGLISH);

    companion object {
        val ARABIC_LIST = listOf(AR_AMIRI, AR_SCHEHERAZADE, AR_TAJAWAL, AR_ALMARAI, AR_LATEEF, AR_NASKH, AR_SANS, AR_MEDIUM, AR_LIGHT, AR_CONDENSED, AR_BLACK)
        val ENGLISH_LIST = listOf(
            SANS, SERIF, MONOSPACE, CURSIVE, EN_THIN, EN_LIGHT, EN_MEDIUM, EN_BLACK,
            EN_CONDENSED, EN_CASUAL, EN_SMALLCAPS, EN_SERIF_MONO
        )
    }
}

enum class ShapeKind {
    LINE, ARROW, DOUBLE_ARROW, BLOCK_ARROW,
    RECT, SQUARE, ROUNDED_RECT, CIRCLE, ELLIPSE,
    TRIANGLE, RIGHT_TRIANGLE, DIAMOND, PENTAGON, HEXAGON,
    STAR, HEART, PLUS, CHEVRON, BUBBLE;

    val isLinear: Boolean get() = this == LINE || this == ARROW || this == DOUBLE_ARROW
}

sealed interface EditLayer {
    val id: Long
    val centerX: Float
    val centerY: Float
    val rotation: Float
    val opacity: Float
    val visible: Boolean

    data class Text(
        override val id: Long,
        override val centerX: Float,
        override val centerY: Float,
        override val rotation: Float = 0f,
        override val opacity: Float = 1f,
        override val visible: Boolean = true,
        val text: String,
        val fontSizePx: Float,
        val color: Argb = 0xFFFFFFFF,
        val bgColor: Argb? = null,
        val alignment: TextAlignment = TextAlignment.CENTER,
        val fontFamily: EditorFontFamily = EditorFontFamily.DEFAULT,
        val bold: Boolean = false,
        val shadow: Boolean = false,
        val outline: Boolean = false,
        val outlineWidthPx: Float = 0f,
        val italic: Boolean = false,
        val underline: Boolean = false,
        val strike: Boolean = false,
        val lineSpacing: Float = 1f,
        val letterSpacing: Float = 0f,
        val boxWidthFrac: Float = 0.9f,
        val outlineColor: Argb? = null,
        val shadowColor: Argb = 0xB3000000
    ) : EditLayer

    data class Image(
        override val id: Long,
        override val centerX: Float,
        override val centerY: Float,
        override val rotation: Float = 0f,
        override val opacity: Float = 1f,
        override val visible: Boolean = true,
        val docWidth: Float,
        val docHeight: Float? = null,
        val flipH: Boolean = false,
        val flipV: Boolean = false,
        val sourcePath: String? = null,
        val crop: PipCrop = PipCrop(),
        val fit: PipFit = PipFit.COVER,
        val style: PipStyle = PipStyle(),
        val bitmap: Bitmap
    ) : EditLayer {
        val frameHeightDoc: Float
            get() = docHeight ?: (docWidth * bitmap.height / bitmap.width)
    }

    data class Stroke(
        override val id: Long,
        override val centerX: Float,
        override val centerY: Float,
        override val rotation: Float = 0f,
        override val opacity: Float = 1f,
        override val visible: Boolean = true,
        val points: List<Pair<Float, Float>>,
        val color: Argb,
        val widthPx: Float,
        val style: BrushStyle = BrushStyle.PEN
    ) : EditLayer

    data class Shape(
        override val id: Long,
        override val centerX: Float,
        override val centerY: Float,
        override val rotation: Float = 0f,
        override val opacity: Float = 1f,
        override val visible: Boolean = true,
        val kind: ShapeKind,
        val x1: Float, val y1: Float, val x2: Float, val y2: Float,
        val strokeColor: Argb,
        val fillColor: Argb? = null,
        val strokeWidthPx: Float,
        val bubbleText: String? = null,
        val textColor: Argb = 0xFF000000,
        val outlineColor: Argb? = null
    ) : EditLayer
}

enum class ExportFormat(val extension: String, val compressFormat: Bitmap.CompressFormat) {
    JPEG("jpg", Bitmap.CompressFormat.JPEG),
    PNG("png", Bitmap.CompressFormat.PNG),
    WEBP("webp", Bitmap.CompressFormat.WEBP_LOSSY)
}

enum class PipMask { RECT, ROUNDED, CIRCLE, ELLIPSE, SQUIRCLE }

enum class PipFit { COVER, CONTAIN, STRETCH }

data class PipCrop(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    val normalized: PipCrop
        get() {
            val l = left.coerceIn(0f, 1f); val r = right.coerceIn(0f, 1f)
            val t = top.coerceIn(0f, 1f); val b = bottom.coerceIn(0f, 1f)
            return PipCrop(minOf(l, r), minOf(t, b), maxOf(l, r), maxOf(t, b))
        }
}

data class PipStyle(
    val mask: PipMask = PipMask.RECT,
    val cornerRadiusFrac: Float = 0f,
    val borderWidthFrac: Float = 0f,
    val borderColor: Argb = 0xFFFFFFFF,
    val shadow: Boolean = false,
    val shadowRadiusFrac: Float = 0.08f,
    val shadowOffsetYFrac: Float = 0.03f,
    val shadowColor: Argb = 0x66000000,
    val backgroundColor: Argb? = null,
    val frameWidthFrac: Float = 0f,
    val frameColor: Argb = 0xFFFFFFFF,
    val polaroid: Boolean = false
)

fun EditLayer.isInteractiveWith(tool: EditorTool): Boolean = when (tool) {
    EditorTool.TEXT -> this is EditLayer.Text
    EditorTool.IMAGE -> this is EditLayer.Image
    EditorTool.SHAPES -> this is EditLayer.Shape
    EditorTool.NONE -> this !is EditLayer.Stroke
    EditorTool.DRAW, EditorTool.CROP, EditorTool.ROTATE, EditorTool.CUT, EditorTool.ADJUST -> false
}

enum class CutMode {
    KEEP,
    ERASE,
    WAND,
    ERASER,
    RESTORE,
    MOSAIC
}

const val CUT_TOLERANCE_DEFAULT = 30
const val CUT_EDGE_DEFAULT = 35

/** Backdrop shown behind the image while cutting. Preview only; never exported. */
enum class CutBackdrop { CHECKER, WHITE, BLACK, RED }

/**
 * How a new Keep cut joins the cuts applied before it:
 * ADD keeps both (union), SUBTRACT removes the new area from them and
 * REPLACE drops the earlier Keep cuts so only this shape remains.
 */
enum class CutCombine { ADD, SUBTRACT, REPLACE }

/**
 * Combine mode for Wand and AutoBg. These ops always erase the detected area;
 * ADD would composite the original background pixels back over the cut.
 */
val AUTO_MASK_COMBINE: CutCombine get() = CutCombine.SUBTRACT

sealed interface CutOp {
    val feather: Int

    /**
     * [autoCrop] records the crop this cut applied, so removing the cut can
     * revert exactly that crop. Drafts older than version 4 have no value here;
     * their crop stays as the user left it.
     */
    data class Keep(
        val points: List<Pair<Float, Float>>,
        override val feather: Int = 0,
        val autoCrop: FloatRect? = null,
        val combine: CutCombine = CutCombine.SUBTRACT
    ) : CutOp
    data class Erase(
        val points: List<Pair<Float, Float>>,
        override val feather: Int = 0,
        val combine: CutCombine = CutCombine.SUBTRACT
    ) : CutOp

    data class Wand(
        val x: Float,
        val y: Float,
        val tolerance: Int,
        val edgeStop: Int = CUT_EDGE_DEFAULT,
        override val feather: Int = 0,
        val choke: Int = 0,
        /** false = Contiguous (flood fill), true = Global (all similar pixels). */
        val global: Boolean = false,
        val combine: CutCombine = CutCombine.SUBTRACT
    ) : CutOp

    data class AutoBg(
        val tolerance: Int,
        val edgeStop: Int = CUT_EDGE_DEFAULT,
        override val feather: Int = 0,
        val choke: Int = 0,
        val combine: CutCombine = CutCombine.SUBTRACT
    ) : CutOp

    /** Swaps transparent and opaque pixels of the current result. */
    data object Invert : CutOp {
        override val feather: Int get() = 0
    }

    data class EraseStroke(
        val points: List<Pair<Float, Float>>,
        val widthDoc: Float,
        val hardness: Int = 100
    ) : CutOp {
        override val feather: Int get() = 0
    }

    data class Restore(
        val points: List<Pair<Float, Float>>,
        val widthDoc: Float,
        val hardness: Int = 100
    ) : CutOp {
        override val feather: Int get() = 0
    }

    data class Pixelate(
        val points: List<Pair<Float, Float>>,
        val widthDoc: Float,
        val cellFrac: Float = 0.03f
    ) : CutOp {
        override val feather: Int get() = 0
    }
}

val CutOp.acceptsTolerance: Boolean
    get() = this is CutOp.Wand || this is CutOp.AutoBg

val CutOp.acceptsFeather: Boolean
    get() = this is CutOp.Keep || this is CutOp.Erase || this is CutOp.Wand || this is CutOp.AutoBg

/** Positive shrinks the kept subject (removes halos), negative grows it. */
fun CutOp.withChoke(value: Int): CutOp = when (this) {
    is CutOp.Wand -> copy(choke = value)
    is CutOp.AutoBg -> copy(choke = value)
    else -> this
}

fun CutOp.withFeather(value: Int): CutOp {
    val v = value.coerceIn(0, 100)
    return when (this) {
        is CutOp.Keep -> copy(feather = v)
        is CutOp.Erase -> copy(feather = v)
        is CutOp.Wand -> copy(feather = v)
        is CutOp.AutoBg -> copy(feather = v)
        else -> this
    }
}

fun CutOp.withTolerance(tolerance: Int, edgeStop: Int): CutOp = when (this) {
    is CutOp.Wand -> copy(tolerance = tolerance.coerceIn(0, 100), edgeStop = edgeStop.coerceIn(0, 100))
    is CutOp.AutoBg -> copy(tolerance = tolerance.coerceIn(0, 100), edgeStop = edgeStop.coerceIn(0, 100))
    else -> this
}

val CutOp.isMaskOp: Boolean
    get() = this is CutOp.Keep || this is CutOp.Erase || this is CutOp.Wand || this is CutOp.AutoBg

/** The ops that actually take effect: a REPLACE mask drops every earlier mask. */
/**
 * Adds [op] to [prior]: a REPLACE mask drops only earlier mask ops, so brush
 * strokes and Invert are preserved exactly like [effectiveCutOps].
 */
fun replaceCutOps(prior: List<CutOp>, op: CutOp, replace: Boolean): List<CutOp> =
    if (replace) prior.filterNot { it.isMaskOp } + op else prior + op

fun effectiveCutOps(ops: List<CutOp>): List<CutOp> {
    val out = ArrayList<CutOp>(ops.size)
    for (op in ops) {
        val replaces = when (op) {
            is CutOp.Keep -> op.combine
            is CutOp.Erase -> op.combine
            is CutOp.Wand -> op.combine
            is CutOp.AutoBg -> op.combine
            else -> null
        } == CutCombine.REPLACE
        if (replaces) out.removeAll { it.isMaskOp }
        out.add(op)
    }
    return out
}

/**
 * Combine mode to store on a shape cut. [removes] is true when the shape is cut
 * away (Erase tool, or Keep with Subtract).
 */
fun storedCombine(selected: CutCombine, removes: Boolean, prior: List<CutOp>): CutCombine = when {
    selected == CutCombine.REPLACE -> CutCombine.REPLACE
    // A cut-away shape must never turn into "restore".
    removes -> CutCombine.SUBTRACT
    // ADD has nothing to add to yet: the first selection removes the rest.
    selected == CutCombine.ADD && prior.none { it.isMaskOp } -> CutCombine.SUBTRACT
    else -> selected
}
