@file:Suppress("MagicNumber")

package org.openfilemanager.imageedit.engine

import android.graphics.Bitmap
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.imageedit.model.CutOp
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.ExportFormat
import org.openfilemanager.core.imageedit.Adjust
import org.openfilemanager.core.imageedit.ImageTransform
import org.openfilemanager.core.AtomicIO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

object ImageExporter {

    /**
     * Largest dimension any consumer decodes image data at (the export base
     * and per-layer export decodes). The overlay EXIF bake in
     * LayerOperations uses the same cap: baking at full resolution would
     * allocate the raw photo (~190 MB for 48 MP) when every reader of the
     * baked file samples to ≤ this anyway.
     */
    internal const val EXPORT_CAP = 8192

    data class ExportResult(val ok: Boolean, val path: String?)

    @Suppress("LongParameterList", "ReturnCount", "CyclomaticComplexMethod")
    private fun renderDocument(
        fonts: EditorFonts,
        src: Path,
        transform: ImageTransform,
        layers: List<EditLayer>,
        cutOps: List<CutOp>,
        format: ExportFormat,
        adjust: Adjust,
        scale: Float,
        backgroundColor: Long?
    ): Bitmap? {
        val bounds = ImageDecoder.readBounds(src) ?: return null
        val (base, _) = ImageDecoder.decodeForExport(src, bounds.exifOrientation, EXPORT_CAP) ?: return null
        var cutBase: Bitmap = base
        var baseRecycled = false
        var prepared: List<EditLayer> = emptyList()
        try {
            val docScale = base.width.toFloat() / bounds.width
            if (cutOps.isNotEmpty()) {
                val cut = CutEngine.apply(base, cutOps, bounds.width.toFloat())
                if (cut !== base) {
                    // The pre-cut bitmap is dead once the cut exists (M12):
                    // recycle it immediately so base, cutBase and the render
                    // result never all coexist (~3x cap-sized bitmaps).
                    base.recycle()
                    baseRecycled = true
                }
                cutBase = cut
            }
            prepared = prepareLayersForExport(layers, docScale * scale.coerceIn(0.05f, 1f))
            // JPEG and lossy WebP store no alpha: fill with the chosen colour
            // instead of black so cut areas do not turn into black holes.
            val exportBg = when (format) {
                ExportFormat.JPEG -> backgroundColor ?: 0xFFFFFFFF
                else -> backgroundColor // null keeps transparency
            }
            return ImageRenderer.render(
                cutBase, transform, prepared, docScale * scale.coerceIn(0.05f, 1f),
                adjust = adjust, fonts = fonts,
                backgroundColor = exportBg
            )
        } finally {
            val liveBitmaps = layers.mapNotNull { (it as? EditLayer.Image)?.bitmap }
            for (tmp in prepared) {
                val t = tmp as? EditLayer.Image ?: continue
                if (t.bitmap !in liveBitmaps && !t.bitmap.isRecycled) t.bitmap.recycle()
            }
            if (cutBase !== base) cutBase.recycle()
            if (!baseRecycled) base.recycle()
        }
    }

    private fun prepareLayersForExport(layers: List<EditLayer>, docScale: Float): List<EditLayer> {
        return layers.map { layer ->
            val img = layer as? EditLayer.Image ?: return@map layer
            val path = img.sourcePath ?: return@map img
            val src = Paths.get(path)
            if (!Files.isReadable(src)) return@map img
            val targetW = (img.docWidth * docScale).toInt().coerceIn(256, EXPORT_CAP)
            runCatching {
                val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(path, opts)
                if (opts.outWidth <= 0) return@map img
                var sample = 1
                while (
                    opts.outWidth / (sample * 2) >= targetW ||
                    (opts.outWidth / sample).toLong() * (opts.outHeight / sample) > ImageDecoder.MAX_PIXELS
                ) {
                    if (opts.outWidth / (sample * 2) < 1 || opts.outHeight / (sample * 2) < 1) break
                    sample *= 2
                }
                val decoded = android.graphics.BitmapFactory.decodeFile(
                    path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                ) ?: return@map img
                img.copy(bitmap = decoded)
            }.getOrDefault(img)
        }
    }

    fun uniqueName(dir: Path, baseName: String, extension: String): Path {
        val safe = sanitizeBaseName(baseName)
        val candidate = org.openfilemanager.core.NameRules.uniqueName("$safe.$extension") { name ->
            Files.exists(dir.resolve(name))
        }
        val target = dir.resolve(candidate)
        require(targetInsideDir(target, dir)) { "export target escapes parent directory" }
        return target
    }

    private fun targetInsideDir(target: Path, dir: Path): Boolean {
        val t = target.normalize()
        val d = dir.normalize()
        return t == d || t.startsWith(d)
    }

    fun sanitizeBaseName(raw: String): String {
        val forbidden = setOf('\\', '/', ':', '*', '?', '"', '<', '>', '|')
        var name = raw.filterNot { it in forbidden || it.code < 0x20 || it.code == 0x7f }
        name = name.replace("..", ".")
        name = name.trim('.', ' ')
        if (name.length > 80) name = name.take(80).trim('.', ' ')
        if (name.isEmpty() || name == "." ) return "image"
        return name
    }

    fun defaultCopyName(originalPath: String): String {
        val file = Paths.get(originalPath).fileName?.toString() ?: "image"
        val dot = file.lastIndexOf('.')
        val base = if (dot > 0) file.substring(0, dot) else file
        return "${base}_edited"
    }

    suspend     @Suppress("LongParameterList")
    fun saveAsCopy(
        scanFiles: (List<String>) -> Unit,
        fonts: EditorFonts,
        originalPath: String,
        transform: ImageTransform,
        layers: List<EditLayer>,
        cutOps: List<CutOp>,
        baseName: String,
        format: ExportFormat,
        quality: Int,
        adjust: Adjust = Adjust(),
        scale: Float = 1f,
        backgroundColor: Long? = null
    ): ExportResult = withContext(AppDispatchers.io) {
        try {
            val src = Paths.get(originalPath)
            val rendered = renderDocument(fonts, src, transform, layers, cutOps, format, adjust, scale, backgroundColor)
                ?: return@withContext ExportResult(false, null)
            try {
                val target = uniqueName(src.parent ?: Paths.get("."), baseName, format.extension)
                val ok = writeBitmap(rendered, target, format, quality)
                if (!ok) return@withContext ExportResult(false, null)
                scanFiles(listOf(target.toString()))
                ExportResult(true, target.toString())
            } finally {
                rendered.recycle()
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            ExportResult(false, null)
        }
    }

    suspend     @Suppress("LongParameterList")
    fun replaceOriginal(
        scanFiles: (List<String>) -> Unit,
        fonts: EditorFonts,
        originalPath: String,
        transform: ImageTransform,
        layers: List<EditLayer>,
        cutOps: List<CutOp>,
        quality: Int,
        adjust: Adjust = Adjust(),
        backgroundColor: Long? = null
    ): ExportResult = withContext(AppDispatchers.io) {
        try {
            val src = Paths.get(originalPath)
            val ext = src.fileName?.toString()?.substringAfterLast('.')?.lowercase() ?: ""
            val format = when (ext) {
                "jpg", "jpeg" -> ExportFormat.JPEG
                "png" -> ExportFormat.PNG
                "webp" -> ExportFormat.WEBP
                else -> return@withContext ExportResult(false, null)
            }
            val rendered = renderDocument(fonts, src, transform, layers, cutOps, format, adjust, 1f, backgroundColor)
                ?: return@withContext ExportResult(false, null)
            try {
                val ok = writeBitmap(rendered, src, format, quality)
                if (!ok) return@withContext ExportResult(false, null)
                scanFiles(listOf(src.toString()))
                ExportResult(true, src.toString())
            } finally {
                rendered.recycle()
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            ExportResult(false, null)
        }
    }

    private fun writeBitmap(bitmap: Bitmap, target: Path, format: ExportFormat, quality: Int): Boolean {
        try {
            AtomicIO.atomicWrite(target) { out ->
                if (!bitmap.compress(format.compressFormat, quality.coerceIn(10, 100), out)) {
                    throw java.io.IOException("compress failed")
                }
                out.flush()
            }
            return true
        } catch (e: Exception) {
            return false
        }
    }
}
