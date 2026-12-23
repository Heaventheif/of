package org.openfilemanager.imageedit.draft

import org.openfilemanager.core.imageedit.Adjust
import org.openfilemanager.core.imageedit.FloatRect
import org.openfilemanager.core.imageedit.ImageTransform
import org.openfilemanager.imageedit.model.CutCombine
import org.openfilemanager.imageedit.model.CutOp
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.PipCrop
import org.openfilemanager.imageedit.model.PipFit
import org.openfilemanager.imageedit.model.PipStyle
import org.openfilemanager.imageedit.model.ShapeKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Draft round trip for the current version and backward compatibility for the
 * two older layouts that exist on user devices.
 */
class EditorDraftCodecTest {

    /** Field = "<length>:<text>", the format [EditorDraftCodec] writes. */
    private fun f(value: String) = "${value.length}:$value"

    private fun s(vararg parts: String) = parts.joinToString("")

    /** The codec's file header; private in the source, spelled here on purpose. */
    private val magic = "OFMDRAFT"

    private fun sampleDraft() = EditorDraft(
        imagePath = "/tmp/photo.jpg",
        imageSize = 1234L,
        imageModified = 5678L,
        transform = ImageTransform(
            quarterTurns = 1, flipH = true, flipV = false, freeRotation = 12.5f,
            crop = FloatRect(1f, 2f, 3f, 4f)
        ),
        adjust = Adjust(1, 2, 3, 4, 5),
        layers = listOf(
            DraftLayer.Plain(
                EditLayer.Text(
                    id = 1, centerX = 10f, centerY = 20f, text = "hello", fontSizePx = 24f
                )
            ),
            DraftLayer.Plain(
                EditLayer.Shape(
                    id = 2, centerX = 0f, centerY = 0f, kind = ShapeKind.HEART,
                    x1 = 0f, y1 = 0f, x2 = 10f, y2 = 10f,
                    strokeColor = 0xFF112233, fillColor = null, strokeWidthPx = 3f,
                    outlineColor = 0xFF445566
                )
            ),
            DraftLayer.ImageSpec(
                ImageLayerSpec(
                    id = 3, centerX = 1f, centerY = 2f, rotation = 0f, opacity = 1f,
                    visible = true, docWidth = 100f, docHeight = null, flipH = false, flipV = false,
                    sourcePath = "/tmp/overlay.png", crop = PipCrop(), fit = PipFit.COVER,
                    style = PipStyle()
                )
            )
        ),
        cutOps = listOf(
            CutOp.Keep(
                points = listOf(0f to 0f, 10f to 0f, 10f to 10f),
                feather = 5,
                autoCrop = FloatRect(1f, 1f, 9f, 9f)
            ),
            CutOp.Wand(5f, 6f, 30, 35, 2, -3, global = true),
            CutOp.Invert,
            CutOp.Pixelate(listOf(1f to 1f), 10f)
        ),
        selectedLayerId = 2L,
        nextId = 9L
    )

    @Test
    fun `current version round trips every layer and cut type`() {
        val draft = sampleDraft()
        val decoded = EditorDraftCodec.decode(EditorDraftCodec.encode(draft))
        assertNotNull(decoded, "the encoded draft must decode")
        assertEquals(draft, decoded)
    }

    @Test
    fun `combine mode of every mask op survives a round trip`() {
        val pts = listOf(0f to 0f, 9f to 0f, 9f to 9f)
        val draft = sampleDraft().copy(
            cutOps = listOf(
                CutOp.Keep(pts, combine = CutCombine.ADD),
                CutOp.Erase(pts, combine = CutCombine.REPLACE),
                CutOp.Wand(1f, 1f, 30, combine = CutCombine.ADD),
                CutOp.AutoBg(30, combine = CutCombine.REPLACE)
            )
        )
        assertEquals(draft.cutOps, EditorDraftCodec.decode(EditorDraftCodec.encode(draft))?.cutOps)
    }

    @Test
    fun `version 1 draft decodes without the outline colour or the edge shift`() {
        val text = s(
            f(magic), f("1"),
            f("/tmp/a.png"), f("0"), f("0"),
            f("0"), f("0"), f("0"), f("0.0"), f("0"),
            f("0"), f("0"), f("0"), f("0"), f("0"),
            f("5"), f("0"),
            f("1"),
            f("shape"), f("1"), f("0.0"), f("0.0"), f("0.0"), f("1.0"), f("1"),
            f("RECT"), f("0.0"), f("0.0"), f("10.0"), f("10.0"),
            f("255"), f("0"), f("2.0"), f("0"), f("0"),
            f("2"),
            f("keep"), f(""), f("5"),
            f("wand"), f("3.0"), f("4.0"), f("30"), f("35"), f("2")
        )
        val draft = EditorDraftCodec.decode(text)
        assertNotNull(draft, "a version 1 draft must still decode")
        val shape = (draft.layers.single() as DraftLayer.Plain).layer as EditLayer.Shape
        assertNull(shape.outlineColor, "version 1 has no outline colour")
        assertEquals(ShapeKind.RECT, shape.kind)
        val keep = draft.cutOps[0] as CutOp.Keep
        assertEquals(5, keep.feather)
        assertNull(keep.autoCrop, "version 1 keeps do not record an auto-crop")
        val wand = draft.cutOps[1] as CutOp.Wand
        assertEquals(0, wand.choke, "version 1 has no edge shift")
        assertTrue(!wand.global, "version 1 has no wand mode")
    }

    @Test
    fun `version 2 draft decodes the outline colour`() {
        val text = s(
            f(magic), f("2"),
            f("/tmp/a.png"), f("0"), f("0"),
            f("0"), f("0"), f("0"), f("0.0"), f("0"),
            f("0"), f("0"), f("0"), f("0"), f("0"),
            f("5"), f("0"),
            f("1"),
            f("shape"), f("1"), f("0.0"), f("0.0"), f("0.0"), f("1.0"), f("1"),
            f("RECT"), f("0.0"), f("0.0"), f("10.0"), f("10.0"),
            f("255"), f("0"), f("2.0"), f("0"), f("0"),
            f("1"), f("255"),
            f("1"),
            f("keep"), f(""), f("5")
        )
        val draft = EditorDraftCodec.decode(text)
        assertNotNull(draft, "a version 2 draft must still decode")
        val shape = (draft.layers.single() as DraftLayer.Plain).layer as EditLayer.Shape
        assertEquals(255L, shape.outlineColor, "the version 2 outline colour survives")
    }

    @Test
    fun `version 3 draft decodes edge shift and defaults combine to subtract`() {
        val text = s(
            f(magic), f("3"),
            f("/tmp/a.png"), f("0"), f("0"),
            f("0"), f("0"), f("0"), f("0.0"), f("0"),
            f("0"), f("0"), f("0"), f("0"), f("0"),
            f("5"), f("0"),
            f("0"),
            f("3"),
            f("keep"), f(""), f("5"),
            f("wand"), f("3.0"), f("4.0"), f("30"), f("35"), f("2"), f("-3"),
            f("autobg"), f("30"), f("35"), f("2"), f("-3")
        )
        val draft = EditorDraftCodec.decode(text)
        assertNotNull(draft, "a version 3 draft must still decode")
        val keep = draft.cutOps[0] as CutOp.Keep
        assertNull(keep.autoCrop)
        assertEquals(CutCombine.SUBTRACT, keep.combine, "older drafts default to subtract")
        val wand = draft.cutOps[1] as CutOp.Wand
        assertEquals(-3, wand.choke, "version 3 stores the edge shift")
        assertTrue(!wand.global, "version 3 has no wand mode")
        assertEquals(CutCombine.SUBTRACT, wand.combine)
        val autoBg = draft.cutOps[2] as CutOp.AutoBg
        assertEquals(-3, autoBg.choke)
        assertEquals(CutCombine.SUBTRACT, autoBg.combine)
    }

    @Test
    fun `version 4 draft decodes auto crop and wand mode with subtract default`() {
        val text = s(
            f(magic), f("4"),
            f("/tmp/a.png"), f("0"), f("0"),
            f("0"), f("0"), f("0"), f("0.0"), f("0"),
            f("0"), f("0"), f("0"), f("0"), f("0"),
            f("5"), f("0"),
            f("0"),
            f("4"),
            f("keep"), f(""), f("5"), f("1"), f("1.0"), f("9.0"), f("2.0"), f("10.0"),
            f("wand"), f("5.0"), f("6.0"), f("30"), f("35"), f("2"), f("-3"), f("1"),
            f("invert"),
            f("autobg"), f("30"), f("35"), f("2"), f("-3")
        )
        val draft = EditorDraftCodec.decode(text)
        assertNotNull(draft, "a version 4 draft must still decode")
        val keep = draft.cutOps[0] as CutOp.Keep
        assertEquals(FloatRect(1f, 9f, 2f, 10f), keep.autoCrop)
        assertEquals(CutCombine.SUBTRACT, keep.combine)
        val wand = draft.cutOps[1] as CutOp.Wand
        assertTrue(wand.global, "version 4 stores the wand mode")
        assertEquals(CutCombine.SUBTRACT, wand.combine)
        assertTrue(draft.cutOps[2] is CutOp.Invert, "non-mask ops survive the version upgrade")
        assertEquals(CutCombine.SUBTRACT, (draft.cutOps[3] as CutOp.AutoBg).combine)
    }
}
