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

    private const val EXPORT_CAP = 8192

    data class ExportResult(val ok: Boolean, val path: String?, val error: Int?)

    private fun renderDocument(
        fonts: EditorFonts,
        src: Path,
        transform: ImageTransform,
        layers: List<EditLayer>,
        cutOps: List<CutOp>,
        format: ExportFormat,
        adjust: Adjust,
        scale: Float
    ): Bitmap? {
        val bounds = ImageDecoder.readBounds(src) ?: return null
        val (base, _) = ImageDecoder.decodeForExport(src, bounds.exifOrientation, EXPORT_CAP) ?: return null
        var cutBase: Bitmap = base
        var prepared: List<EditLayer> = emptyList()
        try {
            val docScale = base.width.toFloat() / bounds.width
            cutBase = if (cutOps.isEmpty()) base else CutEngine.apply(base, cutOps, bounds.width.toFloat())
            prepared = prepareLayersForExport(layers, docScale * scale.coerceIn(0.05f, 1f))
            return ImageRenderer.render(
                cutBase, transform, prepared, docScale * scale.coerceIn(0.05f, 1f),
                opaqueBackground = format == ExportFormat.JPEG, adjust = adjust, fonts = fonts
            )
        } finally {
            val liveBitmaps = layers.mapNotNull { (it as? EditLayer.Image)?.bitmap }
            for (tmp in prepared) {
                val t = tmp as? EditLayer.Image ?: continue
                if (t.bitmap !in liveBitmaps && !t.bitmap.isRecycled) t.bitmap.recycle()
            }
            if (cutBase !== base) cutBase.recycle()
            base.recycle()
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
                while (opts.outWidth / (sample * 2) >= targetW) sample *= 2
                val decoded = android.graphics.BitmapFactory.decodeFile(
                    path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                ) ?: return@map img
                img.copy(bitmap = decoded)
            }.getOrDefault(img)
        }
    }

    fun uniqueName(dir: Path, baseName: String, extension: String): Path {
        val safe = sanitizeBaseName(baseName)
        var candidate = dir.resolve("$safe.$extension")
        var i = 1
        while (Files.exists(candidate)) {
            candidate = dir.resolve("$safe ($i).$extension")
            i++
        }
        require(targetInsideDir(candidate, dir)) { "export target escapes parent directory" }
        return candidate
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

    suspend fun saveAsCopy(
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
        scale: Float = 1f
    ): ExportResult = withContext(AppDispatchers.io) {
        try {
            val src = Paths.get(originalPath)
            val rendered = renderDocument(fonts, src, transform, layers, cutOps, format, adjust, scale)
                ?: return@withContext ExportResult(false, null, null)
            try {
                val target = uniqueName(src.parent ?: Paths.get("."), baseName, format.extension)
                val ok = writeBitmap(rendered, target, format, quality)
                if (!ok) return@withContext ExportResult(false, null, null)
                scanFiles(listOf(target.toString()))
                ExportResult(true, target.toString(), null)
            } finally {
                rendered.recycle()
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            ExportResult(false, null, null)
        }
    }

    suspend fun replaceOriginal(
        scanFiles: (List<String>) -> Unit,
        fonts: EditorFonts,
        originalPath: String,
        transform: ImageTransform,
        layers: List<EditLayer>,
        cutOps: List<CutOp>,
        quality: Int,
        adjust: Adjust = Adjust()
    ): ExportResult = withContext(AppDispatchers.io) {
        try {
            val src = Paths.get(originalPath)
            val ext = src.fileName?.toString()?.substringAfterLast('.')?.lowercase() ?: ""
            val format = when (ext) {
                "jpg", "jpeg" -> ExportFormat.JPEG
                "png" -> ExportFormat.PNG
                "webp" -> ExportFormat.WEBP
                else -> return@withContext ExportResult(false, null, null)
            }
            val rendered = renderDocument(fonts, src, transform, layers, cutOps, format, adjust, 1f)
                ?: return@withContext ExportResult(false, null, null)
            try {
                val ok = writeBitmap(rendered, src, format, quality)
                if (!ok) return@withContext ExportResult(false, null, null)
                scanFiles(listOf(src.toString()))
                ExportResult(true, src.toString(), null)
            } finally {
                rendered.recycle()
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            ExportResult(false, null, null)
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
