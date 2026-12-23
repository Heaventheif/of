package org.openfilemanager.app.platform

import androidx.core.net.toUri
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import org.openfilemanager.app.R
import org.openfilemanager.ui.components.show

object PlatformMessages {
    @Volatile
    var show: (String) -> Unit = { }
}

private const val APK_MIME = "application/vnd.android.package-archive"

private fun uriFor(ctx: Context, path: String): Uri =
    FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", File(path))

fun mimeOf(path: String): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(File(path).extension.lowercase()) ?: "*/*"

private fun launchOrTell(
    ctx: Context,
    intent: Intent,
    noAppMessage: String = ctx.getString(R.string.ui_err_no_app),
    failedMessage: String = ctx.getString(R.string.ui_err_open_failed)
): Boolean = try {
    ctx.startActivity(intent)
    true
} catch (e: ActivityNotFoundException) {
    PlatformMessages.show(noAppMessage)
    false
} catch (e: Exception) {
    PlatformMessages.show(failedMessage)
    false
}

fun shareFiles(ctx: Context, paths: List<String>) = shareLocations(ctx, paths)

/**
 * Shares locations that may be local paths or content URIs. Provider URIs are
 * forwarded with a read grant; local files go through FileProvider.
 */
fun shareLocations(ctx: Context, locations: List<String>) {
    if (locations.isEmpty()) return
    val uris = ArrayList<Uri>(locations.size)
    for (location in locations) {
        val u = runCatching {
            val file = FileLocations.fileOf(location)
            if (file != null) uriFor(ctx, file.absolutePath) else FileLocations.androidUri(location)
        }.getOrNull()
        if (u == null) {
            PlatformMessages.show(ctx.getString(R.string.ui_err_open_failed))
            return
        }
        uris.add(u)
    }
    val firstName = FileLocations.displayName(locations[0])
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            .putExtra(Intent.EXTRA_TITLE, firstName)
            .setType(FileLocations.cachedMime(locations[0]) ?: "*/*")
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).setType("*/*")
    }
    intent.clipData = ClipData.newUri(ctx.contentResolver, firstName, uris[0]).also { clip ->
        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
    }
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    launchOrTell(ctx, Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/**
 * Opens a location with an external app: FileProvider for local paths, the
 * original URI (plus its read grant) for provider-backed files.
 */
fun openLocationWithSystem(ctx: Context, location: String, mime: String? = null): Boolean {
    val file = FileLocations.fileOf(location)
    return if (file != null) {
        openWithSystem(ctx, file.absolutePath, mime)
    } else {
        openUriWithSystem(ctx, FileLocations.androidUri(location), mime ?: FileLocations.cachedMime(location))
    }
}

/**
 * Opens [path] with an external app. Recording into the last-opened registry
 * is NOT done here: every caller records the open explicitly at its own
 * handler so the registry is written exactly once per user-visible open.
 */
fun openWithSystem(ctx: Context, path: String, mime: String? = null): Boolean {
    val uri = runCatching { uriFor(ctx, path) }.getOrNull()
    if (uri == null) {
        PlatformMessages.show(ctx.getString(R.string.ui_err_open_failed))
        return false
    }
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime ?: mimeOf(path))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return launchOrTell(ctx, Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

fun openUriWithSystem(ctx: Context, uri: Uri, mime: String?): Boolean {
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime ?: "*/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    // ClipData makes URI permission propagation reliable across Android
    // versions and chooser targets, including providers that require grants.
    intent.clipData = ClipData.newUri(ctx.contentResolver, "shared file", uri)
    return launchOrTell(ctx, intent)
}

/**
 * Starts the platform install flow for an APK.
 *
 * Contract of the return value:
 * - `true`  - the flow is fully handled: the system installer was launched,
 *   or a failure was already surfaced to the user via [PlatformMessages]
 *   (no further caller hint is needed).
 * - `false` - the user must first grant the "install unknown apps"
 *   permission; the corresponding settings screen was opened. Callers
 *   should hint that installs must be enabled and the file retried.
 */
fun installApk(ctx: Context, path: String): Boolean {
    if (!ctx.packageManager.canRequestPackageInstalls()) {
        val opened = launchOrTell(
            ctx,
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${ctx.packageName}".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            failedMessage = ctx.getString(R.string.ui_err_install_failed)
        )
        // The user is on the permission screen: ask for the grant via the caller's hint.
        return !opened
    }
    val uri = runCatching { uriFor(ctx, path) }.getOrNull()
    if (uri == null) {
        PlatformMessages.show(ctx.getString(R.string.ui_err_install_failed))
        return true // Failure already surfaced; no permission hint needed.
    }
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, APK_MIME)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    launchOrTell(
        ctx, intent,
        noAppMessage = ctx.getString(R.string.ui_err_no_app),
        failedMessage = ctx.getString(R.string.ui_err_install_failed)
    )
    // launchOrTell reports launch failures itself; nothing more for the caller to do.
    return true
}
