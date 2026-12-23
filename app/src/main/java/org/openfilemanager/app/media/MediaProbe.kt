package org.openfilemanager.app.media
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import java.nio.file.Path

object MediaProbe {

    fun imageBounds(path: Path): Pair<Int, Int>? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path.toString(), bounds)
        if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outWidth to bounds.outHeight else null
    }.getOrNull()

    fun mediaDuration(path: Path): Long? = runCatching {
        MediaMetadataRetriever().use { mmr ->
            mmr.setDataSource(path.toString())
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        }
    }.getOrNull()

    fun embeddedArtwork(path: Path): ByteArray? = runCatching {
        MediaMetadataRetriever().use { r -> r.setDataSource(path.toString()); r.embeddedPicture }
    }.getOrNull()
}
