package org.openfilemanager.app.ui.feature.browser

import org.openfilemanager.app.ui.common.BulkRenameContext
import org.openfilemanager.app.ui.common.FileItem
import org.openfilemanager.app.ui.common.Location
import org.openfilemanager.app.ui.common.UiEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.app.platform.AppLog
import org.openfilemanager.app.R
import org.openfilemanager.app.usecase.RenameCoordinator
import org.openfilemanager.core.BatchRename
import org.openfilemanager.core.BatchRenameSpec
import org.openfilemanager.core.PathRedactor
import org.openfilemanager.core.RenameInput
import org.openfilemanager.core.RenameOutcome
import org.openfilemanager.core.RenameStep
import org.openfilemanager.core.ZipModel
import org.openfilemanager.ops.OpsCenter
import java.io.File
import java.nio.file.Path

class BulkRenameController(
    private val scope: CoroutineScope,
    private val renameCoordinator: RenameCoordinator,
    private val host: BrowserHost,
    private val opsCenter: OpsCenter
) {
    private var lastBulkRename: List<RenameStep>? = null

    fun canUndo(): Boolean = lastBulkRename != null

    /**
     * Runs a journaled rename under the single-operation lock (M13): a
     * rename that interleaves with a queued copy/move/delete on the same
     * files breaks both, and an interrupted rename must stay recoverable
     * through its journal record.
     */
    suspend fun renameJournaled(dir: Path, renames: List<Pair<String, String>>): RenameOutcome =
        opsCenter.withOpLock { renameCoordinator.execute(dir, renames) }

    suspend fun bulkRenameContext(items: List<FileItem>, location: Location, zipModel: ZipModel?): BulkRenameContext? = withContext(AppDispatchers.io) {
        if (items.size < 2) return@withContext null
        when (location) {
            is Location.Dir -> {
                if (!allInside(items, location.dir)) {
                    host.sayErr(host.str(R.string.ui_bulk_same_folder))
                    return@withContext null
                }
                // Streaming names (no materialized toList() of the whole
                // directory); closed reliably by use{}. One live set built
                // from the stream — no duplicate array pass.
                val existing = try {
                    java.nio.file.Files.newDirectoryStream(location.dir.toPath()).use { s ->
                        val names = HashSet<String>(256)
                        for (p in s) names.add(p.fileName.toString())
                        names.toList()
                    }
                } catch (e: java.io.IOException) {
                    return@withContext null
                }
                BulkRenameContext(items.map { RenameInput(it.name, it.isDir) }, existing, strictFat = true)
            }
            is Location.Archive -> {
                val model = zipModel ?: return@withContext null
                BulkRenameContext(
                    items.map { RenameInput(it.name, it.isDir) },
                    model.children(location.inner).map { it.baseName }, strictFat = false
                )
            }
        }
    }

    fun bulkRename(items: List<FileItem>, spec: BatchRenameSpec, location: Location, zipModel: ZipModel?) {
        if (items.size < 2) return
        if (location is Location.Archive) {
            bulkRenameArchive(items, spec, location, zipModel); return
        }
        val dir = (location as? Location.Dir)?.dir ?: return
        // Names are resolved against `dir`: a search hit from a subfolder would
        // otherwise rename an unrelated file with the same name.
        if (!allInside(items, dir)) {
            host.sayErr(host.str(R.string.ui_bulk_same_folder))
            return
        }
        scope.launch {
            val attempt = withContext(AppDispatchers.io) {
                runCatching {
                    // Streaming names instead of dir.list()?.toList(); the
                    // plan() consumer builds one HashSet either way.
                    val existingNames = try {
                        java.nio.file.Files.newDirectoryStream(dir.toPath()).use { s ->
                            val names = HashSet<String>(256)
                            for (p in s) names.add(p.fileName.toString())
                            names
                        }
                    } catch (e: java.io.IOException) {
                        return@runCatching null
                    }
                    val plan = BatchRename.plan(items.map { RenameInput(it.name, it.isDir) }, spec, existingNames)
                    if (!plan.canApply) return@runCatching null
                    val outcome = renameJournaled(dir.toPath(), plan.renames())
                    when (outcome) {
                        is RenameOutcome.Success -> {
                            AppLog.i("rename", "bulk rename ${outcome.steps.size} in ${PathRedactor.token(dir.path)}")
                            outcome.steps
                        }
                        is RenameOutcome.Failure -> {
                            AppLog.e("rename", "bulk rename failed in ${PathRedactor.token(dir.path)} (rolledBack=${outcome.rolledBack})", outcome.cause)
                            emptyList<RenameStep>()
                        }
                    }
                }
            }
            val result = attempt.getOrNull()
            when {
                attempt.isFailure -> host.sayErr(host.str(R.string.ui_bulk_failed, items.size))
                result == null -> host.sayErr(host.str(R.string.ui_bulk_blocked))
                result.isEmpty() -> host.sayErr(host.str(R.string.ui_bulk_failed, items.size))
                else -> {
                    lastBulkRename = result
                    host.emit(UiEvent.RenameDone(host.str(R.string.ui_renamed_n, result.size, items.size)))
                }
            }
            host.clearSelection()
            host.reloadListing()
        }
    }

    private fun allInside(items: List<FileItem>, dir: File): Boolean =
        items.all { item -> item.path?.let { File(it).parentFile } == dir }

    private fun bulkRenameArchive(items: List<FileItem>, spec: BatchRenameSpec, loc: Location.Archive, model: ZipModel?) {
        if (model == null) { host.sayErr(host.str(R.string.ui_err_readonly_archive)); return }
        scope.launch {
            val done = withContext(AppDispatchers.io) {
                runCatching {
                    val plan = BatchRename.plan(
                        items.map { RenameInput(it.name, it.isDir) }, spec,
                        model.children(loc.inner).map { it.baseName }, strictFat = false
                    )
                    if (!plan.canApply) return@runCatching -1
                    val entryOf = items.associate { it.name to it.entry }
                    val resolved = plan.renames().map { (old, new) -> (entryOf[old] ?: return@runCatching -1) to new }
                    model.renameBatch(resolved)
                }
            }
            val n = done.getOrNull()
            when {
                n == null -> {
                    val err = done.exceptionOrNull() ?: IllegalStateException()
                    val reason = (err as? org.openfilemanager.core.ZipEditException)?.let { ze ->
                        host.str(when (ze.reason) {
                            org.openfilemanager.core.ZipEditException.Reason.EXISTS -> R.string.ui_err_exists
                            org.openfilemanager.core.ZipEditException.Reason.INVALID_NAME -> R.string.ui_err_bad_name
                            org.openfilemanager.core.ZipEditException.Reason.INTO_ITSELF -> R.string.ui_err_into_itself
                            else -> R.string.ui_err_edit
                        })
                    } ?: err.message ?: err.javaClass.simpleName
                    host.sayErr(reason)
                }
                n < 0 -> host.sayErr(host.str(R.string.ui_bulk_blocked))
                else -> host.say(host.str(R.string.ui_renamed_n, n, items.size))
            }
            host.clearSelection()
            host.reloadListing()
        }
    }

    fun undoBulkRename() {
        val steps = lastBulkRename ?: return
        lastBulkRename = null
        scope.launch {
            val ok = withContext(AppDispatchers.io) {
                opsCenter.withOpLock { renameCoordinator.executeUndo(steps) } is RenameOutcome.Success
            }
            // Keep the undo available for a retry when it failed.
            if (!ok && lastBulkRename == null) lastBulkRename = steps
            host.sayResult(ok, if (ok) R.string.ui_undone else R.string.ui_err_rename)
            host.reloadListing()
        }
    }
}
