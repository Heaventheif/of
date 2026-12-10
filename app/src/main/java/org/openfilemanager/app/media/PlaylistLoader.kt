package org.openfilemanager.app.media

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.core.net.toUri
import java.io.File
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers

/**
 * Loads track tags and synced lyrics for playlist entries
 * (extracted from MusicPlaybackService; behavior unchanged).
 */
class PlaylistLoader(
    private val context: Context,
    private val contentResolver: ContentResolver = context.contentResolver
) {

private suspend fun localPathOf(entry: String): String? = withContext(AppDispatchers.io) {
    runCatching {
        when {
            entry.startsWith("file:") -> entry.toUri().path
            entry.startsWith("/") -> entry
            entry.startsWith("content:") -> contentResolver
                .query(entry.toUri(), arrayOf(android.provider.MediaStore.MediaColumns.DATA), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null }
            else -> null
        }
    }.getOrNull()
}

suspend fun readTags(entry: String?): TrackTags = withContext(AppDispatchers.io) {
    if (entry == null) return@withContext TrackTags()
    val local = localPathOf(entry)
    if (local != null) readTagsFromPath(local)?.let { return@withContext it }
    val uri = entry.takeIf { it.startsWith("content:") }?.toUri() ?: return@withContext TrackTags()
    runCatching {
        MediaMetadataRetriever().use { mmr ->
            mmr.setDataSource(context, uri)
            tagsOf(mmr)
        }
    }.getOrDefault(TrackTags())
}

private fun readTagsFromPath(path: String): TrackTags? = runCatching {
    MediaMetadataRetriever().use { mmr ->
        mmr.setDataSource(path)
        tagsOf(mmr)
    }
}.getOrNull()

private fun tagsOf(mmr: MediaMetadataRetriever) = TrackTags(
    title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
    artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
    album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
    artwork = mmr.embeddedPicture
)

suspend fun readLyrics(entry: String?): List<LyricLine>? = withContext(AppDispatchers.io) {
    if (entry == null) return@withContext null
    val local = localPathOf(entry)
    if (local != null) {
        runCatching {
            val base = local.substringBeforeLast('.', local)
            val f = listOf("$base.lrc", "$base.LRC").map(::File).firstOrNull { it.isFile && it.length() in 1..512_000 }
                ?: return@runCatching null
            parseLrc(f.readText(Charsets.UTF_8))
        }.getOrNull()
    } else {
        val uri = entry.takeIf { it.startsWith("content:") }?.toUri() ?: return@withContext null
        runCatching {
            MediaMetadataRetriever().use { mmr ->
                mmr.setDataSource(context, uri)
                mmr.extractMetadata(25)?.let { parseLrc(it) }
            }
        }.getOrNull()
    }
}

private fun parseLrc(raw: String): List<LyricLine>? {
    val stamp = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
    val synced = ArrayList<LyricLine>()
    val plain = ArrayList<LyricLine>()
    for (line in raw.removePrefix("\uFEFF").lineSequence()) {
        val stamps = stamp.findAll(line).toList()
        val text = stamp.replace(line, "").trim()
        if (stamps.isEmpty()) {
            if (text.isNotEmpty() && !Regex("^\\[[a-zA-Z]+:.*]$").matches(text)) plain += LyricLine(-1L, text)
            continue
        }
        for (m in stamps) {
            val min = m.groupValues[1].toLong()
            val sec = m.groupValues[2].toLong()
            val frac = m.groupValues[3].let { if (it.isEmpty()) 0L else (it.padEnd(3, '0').take(3)).toLong() }
            synced += LyricLine(min * 60_000 + sec * 1000 + frac, text)
        }
    }
    return when {
        synced.isNotEmpty() -> synced.sortedBy { it.timeMs }
        plain.isNotEmpty() -> plain
        else -> null
    }
}

    fun decodeCover(bytes: ByteArray): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > COVER_MAX_DIM) sample *= 2
        BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample }
        )
    }.getOrNull()

    suspend fun decodeCoverOffMain(
        bytes: ByteArray,
        decode: (ByteArray) -> Bitmap? = ::decodeCover
    ): Bitmap? = withContext(AppDispatchers.compute) { decode(bytes) }

    private companion object {
        const val COVER_MAX_DIM = 512
    }
}
