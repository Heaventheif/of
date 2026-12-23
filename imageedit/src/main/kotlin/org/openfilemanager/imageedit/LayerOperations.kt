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
import org.openfilemanager.imageedit.draft.DraftLayer
import org.openfilemanager.imageedit.draft.EditorDraftCodec
import org.openfilemanager.imageedit.draft.EditorDraftStore
import org.openfilemanager.imageedit.engine.ImageDecoder
import org.openfilemanager.imageedit.engine.ImageExporter
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.EditorTool
import org.openfilemanager.imageedit.model.PipMask
import org.openfilemanager.imageedit.model.PipStyle
import org.openfilemanager.imageedit.model.TextAlignment

/** Overlay cache copies older than this may be pruned when no draft references them. */
private const val OVERLAY_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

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
            val defaults = EditLayer.Text(
                id = idGen.getAndIncrement(),
                centerX = st.docW / 2f,
                centerY = st.docH / 2f,
                text = "",
                fontSizePx = (st.docW.coerceAtMost(st.docH) * 0.08f).coerceAtLeast(24f),
                color = 0xFFFFFFFF,
                alignment = TextAlignment.CENTER
            )
            val layer = ToolPrefs(app).styled(defaults, minOf(st.docW, st.docH))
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
                        bitmap = bmp,
                        style = ToolPrefs(app).pip()
                    )
                    s.copy(layers = s.layers + layer, selectedLayerId = layer.id, tool = EditorTool.IMAGE)
                }
            }
        }
    }

    private fun copyOverlaySource(context: Application, uriString: String): String? = runCatching {
        val dir = java.io.File(context.filesDir, "overlays").apply { mkdirs() }
        pruneStaleOverlays(context, dir)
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

    /**
     * Removes overlay copies older than [OVERLAY_MAX_AGE_MS] that no draft
     * references. Age alone is not safe: an old draft still restores its image
     * layer from this copy, and deleting it loses the overlay for good.
     */
    private fun pruneStaleOverlays(context: Application, dir: java.io.File) {
        val cutoff = System.currentTimeMillis() - OVERLAY_MAX_AGE_MS
        val candidates = dir.listFiles { f ->
            f.isFile && f.name.startsWith("overlay-") && f.lastModified() < cutoff
        } ?: return
        if (candidates.isEmpty()) return
        val referenced = referencedOverlayPaths(context)
        candidates.forEach { if (it.absolutePath !in referenced) runCatching { it.delete() } }
    }

    /** Overlay copies held by the open editor and by every stored draft. */
    private fun referencedOverlayPaths(context: Application): Set<String> {
        val out = HashSet<String>()
        state.value.layers.filterIsInstance<EditLayer.Image>().mapNotNullTo(out) { it.sourcePath }
        val draftDir = java.io.File(context.filesDir, EditorDraftStore.DIR_NAME)
        draftDir.listFiles { f -> f.isFile && f.name.endsWith(".draft") }?.forEach { f ->
            val draft = runCatching { EditorDraftCodec.decode(f.readText(Charsets.UTF_8)) }.getOrNull()
                ?: return@forEach
            draft.layers.filterIsInstance<DraftLayer.ImageSpec>().forEach { out.add(it.spec.sourcePath) }
        }
        return out
    }

    /**
     * Bakes the EXIF orientation into the overlay cache copy so consumers
     * can decode it without re-applying orientation. The decode is BOUNDED
     * ([ImageDecoder.decodePreview] with [ImageExporter.EXPORT_CAP] and the
     * 40 M-pixel budget): the old full-resolution decode allocated the raw
     * photo (~190 MB for 48 MP, plus a rotate copy) merely to produce a
     * cache file that every consumer decodes sampled anyway — on big
     * photos the OOM was swallowed and the whole overlay add failed.
     * The verification pass decodes BOUNDS ONLY for the same reason.
     */
    private fun bakeOverlayUpright(dst: java.io.File, orientation: Int): String? {
        val upright = ImageDecoder.decodePreview(dst.toPath(), orientation, ImageExporter.EXPORT_CAP)
        if (OverlayBaking.onDecoded(upright != null) != null || upright == null) {
            dst.delete()
            return null
        }
        try {
            if (OverlayBaking.onTransformed(!upright.isRecycled) != null) {
                dst.delete()
                return null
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
            // Verify the baked PNG is decodable — bounds only, no second
            // full-size bitmap.
            val verifyOk = runCatching {
                val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(tmp.absolutePath, opts)
                opts.outWidth > 0 && opts.outHeight > 0
            }.getOrDefault(false)
            if (OverlayBaking.onVerified(verifyOk) != null) {
                tmp.delete()
                dst.delete()
                return null
            }
            val moved = runCatching {
                java.nio.file.Files.move(
                    tmp.toPath(), dst.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
                true
            }.getOrDefault(false)
            // NOTE(REV-L4): onReplaced(deleteOk, renameOk) is called with
            // (true, moved) — after Files.move(REPLACE_EXISTING) the dst file
            // was already replaced, so there is no separate delete step. The
            // upstream review's "(moved, moved)" reading assumed a delete
            // that never existed in this flow.
            if (OverlayBaking.onReplaced(true, moved) != null) {
                if (tmp.exists()) tmp.delete()
                return null
            }
            return dst.absolutePath
        } catch (e: Exception) {
            runCatching { java.io.File(dst.absolutePath + ".upright").delete() }
            dst.delete()
            return null
        } finally {
            if (!upright.isRecycled) upright.recycle()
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
                var installed = false
                mutate(true) { s ->
                    val sel = s.selected as? EditLayer.Image ?: return@mutate s
                    installed = true
                    val newLayer = sel.copy(bitmap = bmp, sourcePath = sourcePath)
                    s.copy(layers = s.layers.map { if (it.id == sel.id) newLayer else it })
                }
                // The selected layer vanished while decoding: the bitmap was
                // never installed, so release it instead of leaking native memory.
                if (!installed) bmp.recycle()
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
