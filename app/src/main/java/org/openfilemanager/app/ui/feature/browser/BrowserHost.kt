package org.openfilemanager.app.ui.feature.browser

import org.openfilemanager.app.ui.common.BrowserUiState
import org.openfilemanager.app.ui.common.Location
import org.openfilemanager.app.ui.common.UiEvent

interface BrowserHost {
    fun appContext(): android.content.Context

    fun updateState(transform: (BrowserUiState) -> BrowserUiState)
    fun emit(event: UiEvent)
    fun emitImportant(event: UiEvent)

    fun say(text: String)
    fun sayErr(text: String)
    fun sayInfo(text: String)
    fun sayResult(ok: Boolean, resId: Int)
    fun str(resId: Int, vararg args: Any): String

    fun reloadListing()
    fun navigateTo(location: Location, force: Boolean)
    fun clearSelection()
}
