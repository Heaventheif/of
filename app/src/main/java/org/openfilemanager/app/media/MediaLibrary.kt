package org.openfilemanager.app.media
import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers

enum class LibraryTab { IMAGES, VIDEOS, AUDIO, DOCUMENTS, APK, NEW }

data class MediaItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val size: Long,
    val addedAt: Long,
    val modifiedAt: Long,
    val mimeType: String?,
    val bucket: String?,
    val dataPath: String?
) {
    val idKey: String get() = "media:$id"
}

object MediaPermissions {

    fun permissionString(permission: MediaPermission): String = when (permission) {
        MediaPermission.READ_MEDIA_IMAGES -> android.Manifest.permission.READ_MEDIA_IMAGES
        MediaPermission.READ_MEDIA_VIDEO -> android.Manifest.permission.READ_MEDIA_VIDEO
        MediaPermission.READ_MEDIA_AUDIO -> android.Manifest.permission.READ_MEDIA_AUDIO
        MediaPermission.READ_MEDIA_VISUAL_USER_SELECTED ->
            android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        MediaPermission.READ_EXTERNAL_STORAGE -> android.Manifest.permission.READ_EXTERNAL_STORAGE
    }

    private fun granted(context: Context, permission: String): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(
            context, permission
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    fun stateFor(context: Context, kind: MediaKind): MediaAccessState {
        val sdk = android.os.Build.VERSION.SDK_INT
        val ownPermission = when (kind) {
            MediaKind.IMAGES -> permissionString(MediaPermission.READ_MEDIA_IMAGES)
            MediaKind.VIDEOS -> permissionString(MediaPermission.READ_MEDIA_VIDEO)
            MediaKind.AUDIO -> permissionString(MediaPermission.READ_MEDIA_AUDIO)
        }
        val full = granted(
            context,
            if (sdk >= 33) ownPermission else permissionString(MediaPermission.READ_EXTERNAL_STORAGE)
        )
        val selected = sdk >= 34 && granted(
            context, permissionString(MediaPermission.READ_MEDIA_VISUAL_USER_SELECTED)
        )
        return MediaAccess.stateFor(
            kind = kind,
            sdkInt = sdk,
            fullPermissionGranted = full,
            visualUserSelectedGranted = selected,
            allFilesAccess = android.os.Environment.isExternalStorageManager()
        )
    }
}

/**
 * `_ID DESC` is the final tie-breaker so LIMIT/OFFSET pages are stable.
 * Top-level (pure, instance-free) so it is unit-testable without a Context.
 */
internal fun sortOrderFor(tab: LibraryTab, groupImagesByFolder: Boolean): String {
    val id = MediaStore.Files.FileColumns._ID
    return when {
        tab == LibraryTab.NEW -> "${MediaStore.Files.FileColumns.DATE_ADDED} DESC, $id DESC"
        tab == LibraryTab.IMAGES && groupImagesByFolder ->
            "BUCKET_DISPLAY_NAME ASC, ${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC, $id DESC"
        else -> "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC, $id DESC"
    }
}

class MediaLibrary(private val context: Context) {
    companion object {
        const val PAGE_SIZE = 200
        const val APK_MIME = "application/vnd.android.package-archive"

        private val PROJECTION = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_ADDED,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.DATA
        )

        private const val MIME = MediaStore.Files.FileColumns.MIME_TYPE
        private const val DATA = MediaStore.MediaColumns.DATA
        private val DOC_EXTENSIONS = listOf(
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp",
            "rtf", "epub", "txt", "md", "csv"
        )
        private val DOCUMENTS_SELECTION: String = buildString {
            append("(")
            append("$MIME = 'application/pdf' OR $MIME = 'application/msword' OR ")
            append("$MIME LIKE 'application/vnd.ms-excel%' OR $MIME LIKE 'application/vnd.ms-powerpoint%' OR ")
            append("$MIME LIKE 'application/vnd.ms-word%' OR ")
            append("$MIME LIKE 'application/vnd.openxmlformats-officedocument.%' OR ")
            append("$MIME LIKE 'application/vnd.oasis.opendocument.%' OR ")
            append("$MIME = 'application/rtf' OR $MIME = 'text/rtf' OR $MIME = 'application/epub+zip' OR ")
            append("$MIME = 'text/plain' OR $MIME = 'text/csv' OR $MIME = 'text/markdown' OR $MIME = 'text/x-markdown'")
            DOC_EXTENSIONS.forEach { append(" OR $DATA LIKE '%.$it'") }
            // MediaStore rows may have a NULL DATA column (scoped storage);
            // exclude only the protected subtrees, never NULL rows.
            append(") AND ($DATA IS NULL OR ($DATA NOT LIKE '%/Android/data/%' AND $DATA NOT LIKE '%/Android/obb/%'))")
        }

        private val PROJECTION_WITH_BUCKET = PROJECTION + arrayOf("bucket_display_name")
    }

    suspend fun page(tab: LibraryTab, offset: Int, groupImagesByFolder: Boolean = false): List<MediaItem> =
        withContext(AppDispatchers.io) {
            MediaAccess.kindForTab(tab)?.let { kind ->
                if (MediaPermissions.stateFor(context, kind) == MediaAccessState.DENIED) {
                    throw MediaPermissionException(kind, "media permission not granted for $kind")
                }
            }
            val resolver = context.contentResolver
            val uri = when (tab) {
                LibraryTab.IMAGES -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                LibraryTab.VIDEOS -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                LibraryTab.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                else -> MediaStore.Files.getContentUri("external")
            }
            val selection: String? = when (tab) {
                LibraryTab.IMAGES -> null
                LibraryTab.VIDEOS -> null
                LibraryTab.AUDIO -> null
                LibraryTab.DOCUMENTS -> DOCUMENTS_SELECTION
                LibraryTab.APK -> "${MediaStore.Files.FileColumns.MIME_TYPE} = '$APK_MIME'"
                LibraryTab.NEW ->
                    "${MediaStore.Files.FileColumns.MIME_TYPE} IS NOT NULL"
            }
            val sortOrder = sortOrderFor(tab, groupImagesByFolder)
            val projection = if (tab == LibraryTab.IMAGES) PROJECTION_WITH_BUCKET else PROJECTION
            val args = Bundle().apply {
                putInt(ContentResolver.QUERY_ARG_LIMIT, PAGE_SIZE)
                putInt(ContentResolver.QUERY_ARG_OFFSET, offset)
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sortOrder)
            }
            val items = ArrayList<MediaItem>(PAGE_SIZE)
            val cursor = resolver.query(uri, projection, args, null)
                ?: throw java.io.IOException("media query returned no cursor for $tab")
            cursor.use { c -> read(c, uri, items, tab == LibraryTab.IMAGES) }
            items
        }

    private fun read(c: Cursor, baseUri: Uri, out: ArrayList<MediaItem>, withBucket: Boolean) {
        val colId = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
        val colMime = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
        val colName = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
        val colSize = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
        val colAdded = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_ADDED)
        val colModified = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
        val colData = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
        val colBucket = if (withBucket) c.getColumnIndexOrThrow("bucket_display_name") else -1
        while (c.moveToNext()) {
            val id = c.getLong(colId)
            out += MediaItem(
                id = id,
                uri = android.content.ContentUris.withAppendedId(baseUri, id),
                name = c.getString(colName) ?: "",
                size = c.getLong(colSize),
                addedAt = c.getLong(colAdded) * 1000,
                modifiedAt = c.getLong(colModified) * 1000,
                mimeType = c.getString(colMime),
                bucket = if (colBucket >= 0) c.getString(colBucket) else null,
                dataPath = c.getString(colData)
            )
        }
    }

    fun scanFiles(paths: List<String>) {
        if (paths.isEmpty()) return
        MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null)
    }

    fun observeChanges(onChange: () -> Unit): () -> Unit {
        val handler = Handler(Looper.getMainLooper())
        val observer = object : android.database.ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                handler.removeCallbacks(pending)
                handler.postDelayed(pending, 300)
            }
            private val pending = Runnable { onChange() }
        }
        val resolver = context.contentResolver
        resolver.registerContentObserver(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer
        )
        resolver.registerContentObserver(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer
        )
        resolver.registerContentObserver(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer
        )
        resolver.registerContentObserver(
            MediaStore.Files.getContentUri("external"), false, observer
        )
        return {
            resolver.unregisterContentObserver(observer)
            handler.removeCallbacksAndMessages(null)
        }
    }
}
