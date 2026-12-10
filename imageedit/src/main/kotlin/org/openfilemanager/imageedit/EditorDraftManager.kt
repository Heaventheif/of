package org.openfilemanager.imageedit

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.draft.DraftLayer
import org.openfilemanager.imageedit.draft.EditorDraft
import org.openfilemanager.imageedit.draft.EditorDraftStore
import org.openfilemanager.imageedit.draft.ImageLayerSpec
import org.openfilemanager.imageedit.model.EditLayer
import java.io.File

internal class EditorDraftManager(
    private val store: EditorDraftStore,
    private val imagePath: String,
    private val scope: CoroutineScope,
    private val state: StateFlow<EditorUiState>,
    private val events: SendChannel<EditorEvent>,
    private val snapshotOf: (EditorUiState) -> Snapshot,
    private val selectedLayerId: () -> Long?,
    private val nextId: () -> Long
) {
    private var job: Job? = null
    @Volatile private var discardedSnapshot: Snapshot? = null

    suspend fun readDraft(): EditorDraft? = store.read(imagePath)

    fun startAutosave() {
        job?.cancel()
        job = scope.launch(AppDispatchers.io) {
            runCatching { store.pruneOlderThan(DRAFT_MAX_AGE_MS) }
            state.map { it.dirty to snapshotOf(it) }.distinctUntilChanged().collectLatest { (dirty, snap) ->
                delay(DRAFT_DEBOUNCE_MS)
                if (snap == discardedSnapshot) return@collectLatest
                if (!dirty) {
                    runCatching { store.delete(imagePath) }
                        .onFailure { events.trySend(EditorEvent.Message(R.string.ie_draft_write_failed)) }
                } else {
                    val written = runCatching { store.write(buildDraft(snap)) }.getOrDefault(false)
                    if (!written) events.trySend(EditorEvent.Message(R.string.ie_draft_write_failed))
                }
            }
        }
    }

    fun buildDraft(snap: Snapshot): EditorDraft {
        val src = java.io.File(imagePath)
        return EditorDraft(
            imagePath = imagePath, imageSize = src.length(), imageModified = src.lastModified(),
            transform = snap.transform, adjust = snap.adjust,
            layers = snap.layers.mapNotNull { l ->
                if (l is EditLayer.Image) l.sourcePath?.let { DraftLayer.ImageSpec(ImageLayerSpec.of(l, it)) }
                else DraftLayer.Plain(l)
            },
            cutOps = snap.cutOps, selectedLayerId = state.value.selectedLayerId, nextId = nextId()
        )
    }

    fun discard() {
        discardedSnapshot = snapshotOf(state.value)
        scope.launch(AppDispatchers.io) { store.delete(imagePath) }
    }
}
