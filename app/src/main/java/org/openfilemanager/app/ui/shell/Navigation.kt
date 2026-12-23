package org.openfilemanager.app.ui.shell

import org.openfilemanager.imageedit.draft.EditorDraftStore
import androidx.lifecycle.AndroidViewModel
import android.app.Application
import org.openfilemanager.app.platform.FileLocations
import org.openfilemanager.app.platform.openLocationWithSystem
import org.openfilemanager.app.ui.feature.browser.BrowserViewModel
import android.content.Context
import androidx.compose.material.icons.outlined.Home
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.reader.ReaderRouting
import org.openfilemanager.core.FileKind
import org.openfilemanager.core.FileKinds
import org.openfilemanager.app.media.MusicPlaybackLauncher

/** A large import waiting for the user's confirmation. */
data class PendingIncomingImport(val uris: List<String>, val megabytes: Long)

class NavViewModel(
    app: Application,
    private val savedState: SavedStateHandle,
    private val lastOpened: org.openfilemanager.app.platform.LastOpenedRegistry
) : AndroidViewModel(app) {
    private val drafts = EditorDraftStore(File(app.filesDir, EditorDraftStore.DIR_NAME))

    private var currentRoute: Route by mutableStateOf(Route.Home)

    /**
     * Large-import confirmation waiting for the user. Held in the ViewModel
     * (and mirrored into SavedStateHandle) so it survives rotation.
     */
    var incomingImport: PendingIncomingImport? by mutableStateOf(
        savedState.get<ArrayList<String>>(KEY_INCOMING_URIS)?.takeIf { it.isNotEmpty() }?.let { uris ->
            PendingIncomingImport(uris.toList(), savedState.get<Long>(KEY_INCOMING_MB) ?: 0L)
        }
    )

    fun requestIncomingConfirmation(uris: List<String>, megabytes: Long) {
        savedState[KEY_INCOMING_URIS] = ArrayList(uris)
        savedState[KEY_INCOMING_MB] = megabytes
        incomingImport = PendingIncomingImport(uris, megabytes)
    }

    fun clearIncomingConfirmation() {
        savedState.remove<ArrayList<String>>(KEY_INCOMING_URIS)
        savedState.remove<Long>(KEY_INCOMING_MB)
        incomingImport = null
    }

    init {
        // Process-death restoration: whenever a route was saved, restore it.
        // (Fresh launches have no saved route.) The disk checks run on IO, but
        // the Compose-backed currentRoute is only mutated on the main
        // dispatcher; mutating it from a background dispatcher is not safe and
        // previously also depended on the picking flag, which skipped the
        // restore entirely for normal process-death cases.
        if (savedState.get<String>(KEY_ROUTE) != null) {
            viewModelScope.launch {
                val restored = withContext(AppDispatchers.io) { restoreRoute() }
                withContext(AppDispatchers.main) {
                    if (currentRoute == Route.Home && restored != Route.Home) currentRoute = restored
                }
            }
        }
    }

    var route: Route
        get() = currentRoute
        set(value) {
            currentRoute = value
            savedState[KEY_ROUTE] = RouteCodec.encode(value)
        }

    private var currentPick: Boolean? by mutableStateOf(
        savedState.get<Int>(KEY_PICK)?.let { if (it < 0) null else it == 1 }
    )

    var pickMultiple: Boolean?
        get() = currentPick
        set(value) {
            currentPick = value
            savedState[KEY_PICK] = when (value) { null -> -1; false -> 0; true -> 1 }
        }

    private fun restoreRoute(): Route =
        savedState.get<String>(KEY_ROUTE)
            ?.let { RouteCodec.decode(it) }
            ?.restorable(
                exists = { FileLocations.exists(getApplication(), it) },
                hasDraft = drafts::exists
            )
            ?: Route.Home

    private companion object {
        const val KEY_ROUTE = "nav_route"
        const val KEY_PICK = "nav_pick"
        const val KEY_INCOMING_URIS = "nav_incoming_uris"
        const val KEY_INCOMING_MB = "nav_incoming_mb"
    }

    fun openFile(
        ctx: Context,
        path: String,
        readOnly: Boolean,
        returnTo: Route,
        displayName: String? = null,
        mimeType: String? = null
    ) {
        val name = displayName ?: FileLocations.displayName(path)
        FileLocations.fileOf(path)?.let { lastOpened.record(it.toPath()) }
        if (ReaderRouting.isBuiltInReader(name, mimeType)) { route = Route.Reader(path, returnTo); return }
        when (FileKinds.of(name, mimeType)) {
            FileKind.IMAGE -> route = Route.Viewer(listOf(path), 0, returnTo)
            FileKind.TEXT, FileKind.CODE -> route = Route.Editor(path, readOnly, returnTo)
            FileKind.AUDIO -> {
                if (MusicPlaybackLauncher.start(ctx, listOf(path), 0))
                    route = Route.Player(returnTo)
            }
            else -> openLocationWithSystem(ctx, path, FileLocations.cachedMime(path))
        }
    }

    /** Opens a received URI in the in-app viewer/player without staging it. */
    fun openIncomingUri(ctx: Context, location: String, displayName: String, mimeType: String?) {
        FileLocations.remember(location, displayName, mimeType)
        openFile(ctx, location, readOnly = false, returnTo = Route.Home, displayName = displayName, mimeType = mimeType)
    }

    /** Pages a batch of received image URIs without copying them. */
    fun openIncomingImages(locations: List<String>) {
        if (locations.isEmpty()) return
        route = Route.Viewer(locations, 0, Route.Home)
    }

    /** Queues a batch of received audio URIs without copying them. */
    fun openIncomingAudio(ctx: Context, locations: List<String>) {
        if (MusicPlaybackLauncher.start(ctx, locations, 0)) route = Route.Player(Route.Home)
    }

    fun openIncoming(ctx: Context, files: List<File>, browser: BrowserViewModel) {
        val one = files.singleOrNull()
        when {
            one == null -> { browser.openDir(files.first().parentFile ?: browser.root); route = Route.Files }
            FileKinds.isExtractableArchive(one.name) -> { browser.openArchive(one); route = Route.Files }
            else -> openFile(ctx, one.absolutePath, readOnly = false, returnTo = Route.Home)
        }
    }
}
