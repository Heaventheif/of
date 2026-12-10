package org.openfilemanager.app.ui.shell

import org.openfilemanager.app.media.LibraryTab

sealed interface Route {
    data object Home : Route
    data object Files : Route
    data class Media(val tab: LibraryTab) : Route
    data class Viewer(val paths: List<String>, val index: Int, val returnTo: Route) : Route
    data class Editor(val path: String, val readOnly: Boolean, val returnTo: Route, val zipEntry: String? = null) : Route
    data class ImageEditor(
        val path: String,
        val returnTo: Route,
        val resume: Boolean = false,
        val session: Long = 0L
    ) : Route
    data class Reader(val path: String, val returnTo: Route) : Route
    data class Player(val returnTo: Route) : Route
    data object Settings : Route
    data object Recent : Route

    data object RecoveryCenter : Route

    data object OperationHistory : Route
}
