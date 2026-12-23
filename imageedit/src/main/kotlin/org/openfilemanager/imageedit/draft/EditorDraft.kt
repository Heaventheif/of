package org.openfilemanager.imageedit.draft

import android.graphics.Bitmap
import org.openfilemanager.imageedit.model.CutOp
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.PipCrop
import org.openfilemanager.imageedit.model.PipFit
import org.openfilemanager.imageedit.model.PipStyle
import org.openfilemanager.core.imageedit.Adjust
import org.openfilemanager.core.imageedit.ImageTransform

data class EditorDraft(
    val imagePath: String,
    val imageSize: Long,
    val imageModified: Long,
    val transform: ImageTransform,
    val adjust: Adjust,
    val layers: List<DraftLayer>,
    val cutOps: List<CutOp>,
    val selectedLayerId: Long?,
    val nextId: Long
)

sealed interface DraftLayer {
    data class Plain(val layer: EditLayer) : DraftLayer {
        init { require(layer !is EditLayer.Image) { "image layers are stored as ImageSpec" } }
    }

    data class ImageSpec(val spec: ImageLayerSpec) : DraftLayer
}

data class ImageLayerSpec(
    val id: Long,
    val centerX: Float,
    val centerY: Float,
    val rotation: Float,
    val opacity: Float,
    val visible: Boolean,
    val docWidth: Float,
    val docHeight: Float?,
    val flipH: Boolean,
    val flipV: Boolean,
    val sourcePath: String,
    val crop: PipCrop,
    val fit: PipFit,
    val style: PipStyle
) {
    fun toLayer(bitmap: Bitmap) = EditLayer.Image(
        id = id, centerX = centerX, centerY = centerY, rotation = rotation, opacity = opacity,
        visible = visible, docWidth = docWidth, docHeight = docHeight, flipH = flipH, flipV = flipV,
        sourcePath = sourcePath, crop = crop, fit = fit, style = style, bitmap = bitmap
    )

    companion object {
        fun of(l: EditLayer.Image, sourcePath: String) = ImageLayerSpec(
            id = l.id, centerX = l.centerX, centerY = l.centerY, rotation = l.rotation, opacity = l.opacity,
            visible = l.visible, docWidth = l.docWidth, docHeight = l.docHeight, flipH = l.flipH, flipV = l.flipV,
            sourcePath = sourcePath, crop = l.crop, fit = l.fit, style = l.style
        )
    }
}
