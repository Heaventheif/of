package org.openfilemanager.imageedit

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.imageedit.engine.ImageExporter
import org.openfilemanager.imageedit.model.CutOp
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.ExportFormat
import org.openfilemanager.core.imageedit.Adjust
import org.openfilemanager.core.imageedit.ImageTransform

@Suppress("LongParameterList")
class ImageExportController(
    private val scope: CoroutineScope,
    private val getState: () -> EditorUiState,
    private val setSaving: (Boolean) -> Unit,
    private val emit: (EditorEvent) -> Unit,
    private val dispatcher: CoroutineDispatcher = AppDispatchers.io,
    private val saveFailedRes: Int,
    private val replaceFailedRes: Int,
    private val saveAsCopyOp: suspend (
        snapshot: ExportSnapshot, baseName: String, format: ExportFormat, quality: Int,
        scale: Float, backgroundColor: Long?
    ) -> ImageExporter.ExportResult,
    private val replaceOriginalOp: suspend (
        snapshot: ExportSnapshot, quality: Int, backgroundColor: Long?
    ) -> ImageExporter.ExportResult,
) {

    data class ExportSnapshot(
        val transform: ImageTransform,
        val adjust: Adjust,
        val layers: List<EditLayer>,
        val cutOps: List<CutOp>
    )

    /** The running export, so ViewModel.onCleared can cancel it. */
    private var job: Job? = null

    private fun snapshotOf(s: EditorUiState) =
        ExportSnapshot(transform = s.transform, adjust = s.adjust, layers = s.layers, cutOps = s.cutOps)

    fun saveCopy(
        baseName: String,
        format: ExportFormat,
        quality: Int,
        scale: Float = 1f,
        backgroundColor: Long? = null
    ) {
        if (getState().saving) return
        val snapshot = snapshotOf(getState())
        setSaving(true)
        job = scope.launch {
            try {
                val result = withContext(dispatcher) {
                    saveAsCopyOp(snapshot, baseName, format, quality, scale, backgroundColor)
                }
                if (result.ok) emit(EditorEvent.Saved(result.path ?: ""))
                else emit(EditorEvent.Failed(saveFailedRes))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                emit(EditorEvent.Failed(saveFailedRes))
            } finally {
                setSaving(false)
                job = null
            }
        }
    }

    fun replaceOriginal(quality: Int, backgroundColor: Long? = null) {
        if (getState().saving) return
        val snapshot = snapshotOf(getState())
        setSaving(true)
        job = scope.launch {
            try {
                val result = withContext(dispatcher) {
                    replaceOriginalOp(snapshot, quality, backgroundColor)
                }
                if (result.ok) emit(EditorEvent.Saved(result.path ?: "", replace = true))
                else emit(EditorEvent.Failed(replaceFailedRes))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                emit(EditorEvent.Failed(replaceFailedRes))
            } finally {
                setSaving(false)
                job = null
            }
        }
    }

    /**
     * Stops a running export. The ViewModel calls this before it tears down,
     * so no coroutine keeps writing to a file after the editor is gone.
     * ImageExporter writes through AtomicIO (temp file + rename), so an
     * interrupted export leaves no half-written target behind.
     */
    fun cancel(onComplete: (() -> Unit)? = null) {
        val current = job
        job = null
        if (current == null || current.isCompleted) {
            if (getState().saving) setSaving(false)
            onComplete?.invoke()
        } else {
            current.invokeOnCompletion { onComplete?.invoke() }
            current.cancel()
            if (getState().saving) setSaving(false)
        }
    }
}
