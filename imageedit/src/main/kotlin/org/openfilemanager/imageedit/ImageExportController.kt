package org.openfilemanager.imageedit

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.imageedit.engine.ImageExporter
import org.openfilemanager.imageedit.model.CutOp
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.ExportFormat
import org.openfilemanager.core.imageedit.Adjust
import org.openfilemanager.core.imageedit.ImageTransform

class ImageExportController(
    private val scope: CoroutineScope,
    private val getState: () -> EditorUiState,
    private val setSaving: (Boolean) -> Unit,
    private val emit: (EditorEvent) -> Unit,
    private val dispatcher: CoroutineDispatcher = AppDispatchers.io,
    private val saveFailedRes: Int,
    private val replaceFailedRes: Int,
    private val saveAsCopyOp: suspend (
        snapshot: ExportSnapshot, baseName: String, format: ExportFormat, quality: Int, scale: Float
    ) -> ImageExporter.ExportResult,
    private val replaceOriginalOp: suspend (
        snapshot: ExportSnapshot, quality: Int
    ) -> ImageExporter.ExportResult,
) {

    data class ExportSnapshot(
        val transform: ImageTransform,
        val adjust: Adjust,
        val layers: List<EditLayer>,
        val cutOps: List<CutOp>
    )

    private fun snapshotOf(s: EditorUiState) =
        ExportSnapshot(transform = s.transform, adjust = s.adjust, layers = s.layers, cutOps = s.cutOps)

    fun saveCopy(baseName: String, format: ExportFormat, quality: Int, scale: Float = 1f) {
        if (getState().saving) return
        val snapshot = snapshotOf(getState())
        setSaving(true)
        scope.launch {
            try {
                val result = withContext(dispatcher) {
                    saveAsCopyOp(snapshot, baseName, format, quality, scale)
                }
                if (result.ok) emit(EditorEvent.Saved(result.path ?: ""))
                else emit(EditorEvent.Failed(saveFailedRes))
            } catch (e: kotlinx.coroutines.CancellationException) {
                setSaving(false)
                throw e
            } catch (e: Exception) {
                emit(EditorEvent.Failed(saveFailedRes))
            } finally {
                setSaving(false)
            }
        }
    }

    fun replaceOriginal(quality: Int) {
        if (getState().saving) return
        val snapshot = snapshotOf(getState())
        setSaving(true)
        scope.launch {
            try {
                val result = withContext(dispatcher) {
                    replaceOriginalOp(snapshot, quality)
                }
                if (result.ok) emit(EditorEvent.Saved(result.path ?: ""))
                else emit(EditorEvent.Failed(replaceFailedRes))
            } catch (e: kotlinx.coroutines.CancellationException) {
                setSaving(false)
                throw e
            } catch (e: Exception) {
                emit(EditorEvent.Failed(replaceFailedRes))
            } finally {
                setSaving(false)
            }
        }
    }
}
