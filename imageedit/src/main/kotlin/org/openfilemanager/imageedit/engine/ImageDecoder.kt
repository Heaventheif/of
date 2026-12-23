package org.openfilemanager.imageedit.engine

import androidx.core.net.toUri
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import org.openfilemanager.core.ExifOrientation
import java.nio.file.Path

object ImageDecoder {

    internal const val MAX_PIXELS = 40_000_000

    data class Bounds(val width: Int, val height: Int, val exifOrientation: Int)

    fun readBounds(path: Path): Bounds? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path.toString(), opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        val orientation = runCatching { ExifOrientation.read(path) }.getOrDefault(1)
        val swap = orientation in 5..8
        val w = if (swap) opts.outHeight else opts.outWidth
        val h = if (swap) opts.outWidth else opts.outHeight
        return Bounds(w, h, orientation)
    }

    private fun sampleSizeFor(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        while ((width / sample) > maxDim || (height / sample) > maxDim ||
            (width / sample).toLong() * (height / sample) > MAX_PIXELS
        ) {
            if (width / (sample * 2) < 1 || height / (sample * 2) < 1) break
            sample *= 2
        }
        return sample
    }

    fun decodePreview(path: Path, exifOrientation: Int, maxDim: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path.toString(), opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        val sample = sampleSizeFor(opts.outWidth, opts.outHeight, maxDim)
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = BitmapFactory.decodeFile(path.toString(), decodeOpts) ?: return null
        val oriented = applyExif(raw, exifOrientation)
        return if (oriented !== raw) { raw.recycle(); oriented } else raw
    }

    fun decodeForExport(path: Path, exifOrientation: Int, capDim: Int): Pair<Bitmap, Float>? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path.toString(), opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        val sample = sampleSizeFor(opts.outWidth, opts.outHeight, capDim)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeFile(path.toString(), decodeOpts) ?: return null
        val oriented = applyExif(raw, exifOrientation)
        if (oriented !== raw) raw.recycle()
        return Pair(oriented, 1f / sample)
    }

    fun decodeOverlay(context: Context, uriString: String, maxDim: Int = 2048): Bitmap? {
        return runCatching {
            val resolver = context.contentResolver
            val uri = uriString.toUri()
            val bounds = resolver.openInputStream(uri)?.use { stream ->
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeStream(stream, null, opts)
                opts
            } ?: return null
            if (bounds.outWidth <= 0) return null
            val sample = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxDim)
            val decoded = resolver.openInputStream(uri)?.use { s2 ->
                BitmapFactory.decodeStream(
                    s2, null, BitmapFactory.Options().apply { inSampleSize = sample }
                )
            } ?: return null
            val orientation = resolver.openInputStream(uri)?.use { ExifOrientation.read(it) } ?: 1
            val oriented = applyExif(decoded, orientation)
            if (oriented !== decoded) decoded.recycle()
            oriented
        }.recoverCatching { e ->
            if (e is OutOfMemoryError) null else throw e
        }.getOrNull()
    }

    private fun applyExif(bitmap: Bitmap, orientation: Int): Bitmap =
        applyExifForBaking(bitmap, orientation)

    fun applyExifForBaking(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            2 -> matrix.setScale(-1f, 1f)
            3 -> matrix.setRotate(180f)
            4 -> { matrix.setRotate(180f); matrix.postScale(-1f, 1f) }
            5 -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            6 -> matrix.setRotate(90f)
            7 -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
            8 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

}
