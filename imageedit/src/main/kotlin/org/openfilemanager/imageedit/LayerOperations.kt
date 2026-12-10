package org.openfilemanager.imageedit

import android.app.Application
import androidx.core.net.toUri
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.engine.ImageDecoder
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.EditorTool
import org.openfilemanager.imageedit.model.PipMask
import org.openfilemanager.imageedit.model.PipStyle
import org.openfilemanager.imageedit.model.TextAlignment

/**
 * Layer creation/mutation operations for the image editor
 * (extracted from ImageEditorViewModel; behavior unchanged).
 * PipPreset/PipAlign remain nested in the ViewModel (public API).
 */
internal class LayerOperations(
    private val app: Application,
    private val state: MutableStateFlow<EditorUiState>,
    private val mutate: (Boolean, (EditorUiState) -> EditorUiState) -> Unit,
    private val history: ImageEditHistory<Snapshot>,
    private val idGen: AtomicLong,
    private val scope: CoroutineScope,
    private val events: SendChannel<EditorEvent>
) {

    fun addTextLayer() {
        val s = state.value
        mutate(true) { st ->
            val layer = EditLayer.Text(
                id = idGen.getAndIncrement(),
                centerX = st.docW / 2f,
                centerY = st.docH / 2f,
                text = "",
                fontSizePx = (st.docW.coerceAtMost(st.docH) * 0.08f).coerceAtLeast(24f),
                color = 0xFFFFFFFF,
                alignment = TextAlignment.CENTER
            )
            st.copy(layers = st.layers + layer, selectedLayerId = layer.id, tool = EditorTool.TEXT)
        }
    }

    fun updateSelectedText(record: Boolean = true, block: (EditLayer.Text) -> EditLayer.Text) {
        val doRecord = history.shouldRecordTextEdit(record)
        mutate(doRecord) { s ->
            val sel = s.selected as? EditLayer.Text ?: return@mutate s
            s.copy(layers = s.layers.map { if (it.id == sel.id) block(it as EditLayer.Text) else it })
        }
    }

    fun addImageLayer(uriString: String) {
        scope.launch(AppDispatchers.io) {
            val bmp = ImageDecoder.decodeOverlay(app, uriString)
            if (bmp == null) {
                events.trySend(EditorEvent.Message(R.string.ie_overlay_failed))
                return@launch
            }
            val sourcePath = copyOverlaySource(app, uriString)
            if (sourcePath == null) {
                bmp.recycle()
                events.trySend(EditorEvent.Message(R.string.ie_overlay_failed))
                return@launch
            }
            withContext(AppDispatchers.mainImmediate) {
                mutate(true) { s ->
                    val layer = EditLayer.Image(
                        id = idGen.getAndIncrement(),
                        centerX = s.docW / 2f,
                        centerY = s.docH / 2f,
                        docWidth = s.docW * 0.6f,
                        sourcePath = sourcePath,
                        bitmap = bmp
                    )
                    s.copy(layers = s.layers + layer, selectedLayerId = layer.id, tool = EditorTool.IMAGE)
                }
            }
        }
    }

    private fun copyOverlaySource(context: Application, uriString: String): String? = runCatching {
        val dir = java.io.File(context.cacheDir, "overlays").apply { mkdirs() }
        val staleBefore = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        dir.listFiles { f -> f.isFile && f.name.startsWith("overlay-") && f.lastModified() < staleBefore }
            ?.forEach { runCatching { it.delete() } }
        val uri = uriString.toUri()
        val ext = (context.contentResolver.getType(uri)?.substringAfterLast('/') ?: "jpg")
            .filter { it.isLetterOrDigit() }.take(5).ifEmpty { "jpg" }
        val dst = java.io.File(dir, "overlay-${System.nanoTime()}.$ext")
        context.contentResolver.openInputStream(uri)?.use { input ->
            java.io.FileOutputStream(dst).use { output -> input.copyTo(output) }
        } ?: return null
        val orientation = java.nio.file.Files.newInputStream(dst.toPath()).use {
            org.openfilemanager.core.ExifOrientation.read(it)
        }
        if (orientation <= 1) return dst.absolutePath
        bakeOverlayUpright(dst, orientation)
    }.getOrNull()

    private fun bakeOverlayUpright(dst: java.io.File, orientation: Int): String? {
        val raw = android.graphics.BitmapFactory.decodeFile(dst.absolutePath)
        if (OverlayBaking.onDecoded(raw != null) != null) {
            raw?.recycle()
            dst.delete()
            return null
        }
        var upright: android.graphics.Bitmap? = null
        try {
            upright = ImageDecoder.applyExifForBaking(raw, orientation)
            if (OverlayBaking.onTransformed(!upright.isRecycled) != null) {
                dst.delete()
                return null
            }
            if (upright === raw) {
                return dst.absolutePath
            }
            val tmp = java.io.File(dst.absolutePath + ".upright")
            val compressOk = runCatching {
                java.io.FileOutputStream(tmp).use { out ->
                    upright.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                }
            }.getOrDefault(false)
            if (OverlayBaking.onCompressed(compressOk, tmp.length()) != null) {
                if (tmp.exists()) tmp.delete()
                dst.delete()
                return null
            }
            if (OverlayBaking.onTempPresent(tmp.exists()) != null) {
                dst.delete()
                return null
            }
            val verifyBitmap = runCatching {
                android.graphics.BitmapFactory.decodeFile(tmp.absolutePath)
            }.getOrNull()
            if (verifyBitmap != null) verifyBitmap.recycle()
            if (OverlayBaking.onVerified(verifyBitmap != null) != null) {
                tmp.delete()
                dst.delete()
                return null
            }
            val deleteOk = dst.delete()
            val renameOk = deleteOk && tmp.renameTo(dst)
            if (OverlayBaking.onReplaced(deleteOk, renameOk) != null) {
                if (tmp.exists()) tmp.delete()
                return null
            }
            return dst.absolutePath
        } catch (e: Exception) {
            runCatching { java.io.File(dst.absolutePath + ".upright").delete() }
            dst.delete()
            return null
        } finally {
            if (upright != null && upright !== raw && !upright.isRecycled) upright.recycle()
            if (!raw.isRecycled) raw.recycle()
        }
    }

    fun deleteSelectedLayer() {
        mutate(true) { s ->
            val sel = s.selectedLayerId ?: return@mutate s
            s.copy(layers = s.layers.filterNot { it.id == sel }, selectedLayerId = null)
        }
    }

    fun reorderSelected(front: Boolean) {
        mutate(true) { s ->
            val sel = s.selected ?: return@mutate s
            val rest = s.layers.filterNot { it.id == sel.id }
            s.copy(layers = if (front) rest + sel else listOf(sel) + rest)
        }
    }

    fun setSelectedOpacity(opacity: Float) {
        mutate(false) { s ->
            val sel = s.selectedLayerId ?: return@mutate s
            s.copy(layers = s.layers.map {
                when (it) {
                    is EditLayer.Text -> if (it.id == sel) it.copy(opacity = opacity) else it
                    is EditLayer.Image -> if (it.id == sel) it.copy(opacity = opacity) else it
                    is EditLayer.Stroke -> if (it.id == sel) it.copy(opacity = opacity) else it
                    is EditLayer.Shape -> if (it.id == sel) it.copy(opacity = opacity) else it
                }
            })
        }
    }

    fun flipSelectedImage(horizontal: Boolean) {
        mutate(true) { s ->
            val sel = s.selected as? EditLayer.Image ?: return@mutate s
            s.copy(layers = s.layers.map {
                if (it.id == sel.id) {
                    val img = it as EditLayer.Image
                    if (horizontal) img.copy(flipH = !img.flipH) else img.copy(flipV = !img.flipV)
                } else it
            })
        }
    }

    fun updateSelectedImage(record: Boolean = true, block: (EditLayer.Image) -> EditLayer.Image) {
        mutate(record) { s ->
            val sel = s.selected as? EditLayer.Image ?: return@mutate s
            s.copy(layers = s.layers.map { if (it.id == sel.id) block(it as EditLayer.Image) else it })
        }
    }

    fun duplicateSelectedImage() {
        mutate(true) { s ->
            val sel = s.selected as? EditLayer.Image ?: return@mutate s
            val shift = 16f / s.previewScale.coerceAtLeast(0.01f)
            val copy = sel.copy(id = idGen.getAndIncrement(), centerX = sel.centerX + shift, centerY = sel.centerY + shift)
            s.copy(layers = s.layers + copy, selectedLayerId = copy.id)
        }
    }

    fun toggleSelectedImageVisible() {
        mutate(true) { s ->
            val sel = s.selected as? EditLayer.Image ?: return@mutate s
            s.copy(layers = s.layers.map { if (it.id == sel.id) (it as EditLayer.Image).copy(visible = !it.visible) else it })
        }
    }

    fun replaceSelectedImage(uriString: String) {
        scope.launch(AppDispatchers.io) {
            val bmp = ImageDecoder.decodeOverlay(app, uriString)
            if (bmp == null) {
                events.trySend(EditorEvent.Message(R.string.ie_overlay_failed))
                return@launch
            }
            val sourcePath = copyOverlaySource(app, uriString)
            if (sourcePath == null) {
                bmp.recycle()
                events.trySend(EditorEvent.Message(R.string.ie_overlay_failed))
                return@launch
            }
            withContext(AppDispatchers.mainImmediate) {
                mutate(true) { s ->
                    val sel = s.selected as? EditLayer.Image ?: return@mutate s
                    val newLayer = sel.copy(bitmap = bmp, sourcePath = sourcePath)
                    s.copy(layers = s.layers.map { if (it.id == sel.id) newLayer else it })
                }
            }
        }
    }

    fun applyPipPreset(preset: ImageEditorViewModel.PipPreset) {
        mutate(true) { s ->
            val sel = s.selected as? EditLayer.Image ?: return@mutate s
            val styled: EditLayer.Image = when (preset) {
                ImageEditorViewModel.PipPreset.PLAIN -> sel.copy(style = PipStyle())
                ImageEditorViewModel.PipPreset.CIRCLE -> sel.copy(
                    docHeight = sel.docWidth,
                    style = PipStyle(mask = PipMask.CIRCLE)
                )
                ImageEditorViewModel.PipPreset.CARD -> sel.copy(
                    style = PipStyle(
                        mask = PipMask.ROUNDED, cornerRadiusFrac = 0.08f,
                        shadow = true, frameWidthFrac = 0.04f, frameColor = 0xFFFFFFFF
                    )
                )
                ImageEditorViewModel.PipPreset.POLAROID -> sel.copy(
                    style = PipStyle(
                        mask = PipMask.RECT, shadow = true,
                        frameWidthFrac = 0.05f, frameColor = 0xFFFDFDF8, polaroid = true
                    )
                )
                ImageEditorViewModel.PipPreset.STICKER -> sel.copy(
                    style = PipStyle(
                        mask = PipMask.RECT, borderWidthFrac = 0.05f, borderColor = 0xFFFFFFFF,
                        shadow = true, shadowRadiusFrac = 0.04f, shadowOffsetYFrac = 0.02f
                    )
                )
            }
            s.copy(layers = s.layers.map { if (it.id == sel.id) styled else it })
        }
    }

    fun alignSelectedImage(kind: ImageEditorViewModel.PipAlign) {
        mutate(true) { s ->
            val sel = s.selected as? EditLayer.Image ?: return@mutate s
            val h = sel.frameHeightDoc
            val aligned = when (kind) {
                ImageEditorViewModel.PipAlign.CENTER_H -> sel.copy(centerX = s.docW / 2f)
                ImageEditorViewModel.PipAlign.CENTER_V -> sel.copy(centerY = s.docH / 2f)
                ImageEditorViewModel.PipAlign.FIT_WIDTH -> sel.copy(centerX = s.docW / 2f, docWidth = s.docW, docHeight = null)
                ImageEditorViewModel.PipAlign.FILL -> sel.copy(
                    centerX = s.docW / 2f, centerY = s.docH / 2f,
                    docWidth = s.docW, docHeight = s.docH
                )
            }
            s.copy(layers = s.layers.map { if (it.id == sel.id) aligned else it })
        }
    }


    fun updateSelectedShape(record: Boolean = true, block: (EditLayer.Shape) -> EditLayer.Shape) {
        mutate(record) { s ->
            val sel = s.selected as? EditLayer.Shape ?: return@mutate s
            s.copy(layers = s.layers.map { if (it.id == sel.id) block(it as EditLayer.Shape) else it })
        }
    }


}
