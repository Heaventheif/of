package org.openfilemanager.app.ui.feature.browser

import org.openfilemanager.app.archive.ArchiveRejections
import org.openfilemanager.app.platform.ListingResult
import org.openfilemanager.app.R
import org.openfilemanager.app.ui.common.BrowserUiState
import org.openfilemanager.app.ui.common.Location
import java.io.File
import org.openfilemanager.app.ui.common.FileItem

internal sealed interface ListOutcome {
    data class Ok(val items: List<org.openfilemanager.app.ui.common.FileItem>, val truncated: Boolean) : ListOutcome
    data class Failure(val failure: ListFailure) : ListOutcome
}

internal sealed interface ListFailure {
    data object PermissionDenied : ListFailure
    data object StorageUnavailable : ListFailure
    data object InvalidLocation : ListFailure
    data class Io(val cause: java.io.IOException?) : ListFailure
    data class Archive(val reason: ArchiveRejections.Reason?, val cause: Exception?) : ListFailure
}

internal object BrowserListOutcomes {

    fun failureOf(result: ListingResult): ListFailure? = when (result) {
        is ListingResult.Ok -> null
        ListingResult.InvalidLocation -> ListFailure.InvalidLocation
        ListingResult.PermissionDenied -> ListFailure.PermissionDenied
        ListingResult.StorageUnavailable -> ListFailure.StorageUnavailable
        is ListingResult.IoError -> ListFailure.Io(result.cause)
    }

    fun messageResOf(failure: ListFailure): Int = when (failure) {
        ListFailure.PermissionDenied -> R.string.ui_err_permission_denied
        ListFailure.StorageUnavailable -> R.string.ui_err_storage_unavailable
        ListFailure.InvalidLocation -> R.string.ui_err_invalid_location
        is ListFailure.Io -> R.string.ui_err_read_folder
        is ListFailure.Archive ->
            failure.reason?.let(ArchiveRejections::messageRes) ?: R.string.ui_err_read_folder
    }

    fun applyFailure(state: BrowserUiState, snapshotLocation: Location): BrowserUiState =
        if (state.location == snapshotLocation) {
            state.copy(items = emptyList(), loading = false)
        } else {
            state
        }

    fun applySuccess(
        state: BrowserUiState,
        snapshotLocation: Location,
        items: List<org.openfilemanager.app.ui.common.FileItem>,
        truncated: Boolean
    ): BrowserUiState =
        if (state.location == snapshotLocation) {
            state.copy(
                items = items,
                loading = false,
                dirTruncated = snapshotLocation is Location.Dir && truncated,
                archiveTruncated = snapshotLocation is Location.Archive && truncated
            )
        } else {
            state
        }
}

internal object BrowserRestorePolicy {
    fun shouldApplyRestoredLocation(currentDir: File, defaultRoot: File, userNavigated: Boolean): Boolean =
        !userNavigated && currentDir == defaultRoot
}
