package org.openfilemanager.app.editor

import org.openfilemanager.core.AppDispatchers
import java.io.File
import java.io.InputStream
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.file.Path
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.openfilemanager.core.AtomicIO
import org.openfilemanager.core.DraftStore
import org.openfilemanager.core.TextFile

internal enum class ReadFailure { TooLarge, ReadError }

internal enum class SaveOutcome { Saved, Encoding, TooLarge, Changed, Error }

internal enum class FontNote { Imported, Error }

/** Single immutable editor UI state, updated only through TextEditorState transitions. */
internal data class TextEditorUiState(
    val loading: Boolean = true,
    val saving: Boolean = false,
    val failed: ReadFailure? = null,
    val text: String = "",
    val dirty: Boolean = false,
    val searching: Boolean = false,
    val query: String = "",
    val matches: List<Int> = emptyList(),
    val cur: Int = 0,
    val navTick: Int = 0,
    val searchNav: Boolean = false,
    val importedFonts: List<String> = emptyList(),
    val fontNote: FontNote? = null
)

/** Pure search-match math (extracted from TextEditorState). */
internal object EditorSearchMath {

    fun computeMatches(text: String, query: String, maxMatches: Int): List<Int> {
        if (query.isEmpty()) return emptyList()
        val out = ArrayList<Int>()
        var i = text.indexOf(query, 0, ignoreCase = true)
        while (i >= 0 && out.size < maxMatches) {
            out.add(i)
            i = text.indexOf(query, i + query.length, ignoreCase = true)
        }
        return out
    }

    fun coerce(current: Int, matches: List<Int>): Int =
        if (matches.isEmpty()) 0 else current.coerceIn(0, matches.size - 1)

    fun matchScrollTarget(top: Float, viewportH: Int, leadMinPx: Int, leadMaxPx: Int): Int =
        (top - (viewportH / 3).coerceIn(leadMinPx, leadMaxPx)).toInt().coerceAtLeast(0)

    fun isFarJump(target: Int, currentScroll: Int, farJumpPx: Int): Boolean =
        kotlin.math.abs(target - currentScroll) > farJumpPx
}

internal class LoadResult(val textToOpen: String, val restoredDraft: Boolean, val error: ReadFailure?)

internal class TextEditorState(
    readOnly: Boolean,
    private val drafts: DraftStore,
    fontsDir: File,
    private val io: CoroutineDispatcher = AppDispatchers.io,
    nowNs: () -> Long = System::nanoTime,
    private val readFileBytes: (String) -> ByteArray = { File(it).readBytes() },
    private val atomicWrite: (Path, ByteArray) -> Unit = { target, bytes ->
        AtomicIO.atomicWrite(target) { it.write(bytes) }
    },
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
) {

    private val fontManager = EditorFontManager(fontsDir, io, nowNs)

    var readOnly: Boolean = readOnly
        set(value) {
            field = value
            computeDirty()
        }

    private val _uiState = MutableStateFlow(TextEditorUiState())
    val uiState: StateFlow<TextEditorUiState> = _uiState.asStateFlow()

    private fun updateUi(transform: (TextEditorUiState) -> TextEditorUiState) {
        _uiState.update(transform)
    }

    private var original = ""
    private var hash = ByteArray(0)
    private var fileCharset: Charset = Charsets.UTF_8
    private var fileBom = ByteArray(0)
    private var current = 0

    private fun computeDirty() {
        updateUi { it.copy(dirty = !readOnly && it.text != original) }
    }

    private class Loaded(
        val text: String = "", val hash: ByteArray = ByteArray(0), val error: ReadFailure? = null,
        val charset: Charset = Charsets.UTF_8, val bom: ByteArray = ByteArray(0)
    )

    suspend fun load(path: String): LoadResult {
        val r: Loaded = withContext(io) {
            runCatching {
                val file = File(path)
                if (!file.isFile || file.length() > MAX_BYTES) Loaded(error = ReadFailure.TooLarge)
                else {
                    val bytes = readFileBytes(path)
                    val decoded = TextFile.decode(bytes)
                    Loaded(decoded.text, MessageDigest.getInstance("SHA-256").digest(bytes), null, decoded.charset, decoded.bom)
                }
            }.getOrElse { Loaded(error = ReadFailure.ReadError) }
        }
        if (r.error == null) {
            original = r.text; hash = r.hash; fileCharset = r.charset; fileBom = r.bom
            val draft = if (readOnly) null else withContext(io) { runCatching { drafts.load(path) }.getOrNull() }
            val restored = draft?.takeIf { it != r.text }
            setText(restored ?: r.text)
            updateUi { it.copy(loading = false) }
            return LoadResult(textToOpen = restored ?: r.text, restoredDraft = restored != null, error = null)
        } else {
            updateUi { it.copy(failed = r.error, loading = false) }
            return LoadResult(textToOpen = "", restoredDraft = false, error = r.error)
        }
    }

    fun onEditText(newText: String) {
        if (newText == _uiState.value.text) return
        setText(newText)
    }

    private fun setText(newText: String) {
        updateUi { it.copy(text = newText) }
        recomputeMatches()
        computeDirty()
    }

    fun toggleSearch() {
        val next = !_uiState.value.searching
        updateUi { it.copy(searching = next) }
        if (!next) onQueryChanged("")
    }

    fun onQueryChanged(q: String) {
        if (q == _uiState.value.query) return
        updateUi { it.copy(query = q) }
        recomputeMatches()
        if (q.isNotEmpty()) updateUi { it.copy(navTick = it.navTick + 1) }
    }

    private var matchGeneration = 0L
    @Volatile
    private var matchWorkerOrNull: java.util.concurrent.ExecutorService? = null
    private val matchWorker: java.util.concurrent.ExecutorService
        get() = matchWorkerOrNull ?: synchronized(this) {
            matchWorkerOrNull ?: java.util.concurrent.Executors
                .newSingleThreadExecutor { r ->
                    Thread(r, "editor-match").apply { isDaemon = true }
                }.also { matchWorkerOrNull = it }
        }

    fun dispose() {
        matchWorkerOrNull?.let {
            matchWorkerOrNull = null
            it.shutdownNow()
        }
    }

    private fun recomputeMatches() {
        val gen = ++matchGeneration
        val snapshot = _uiState.value
        val textNow = snapshot.text
        val queryNow = snapshot.query
        if (queryNow.isEmpty()) {
            updateUi { it.copy(matches = emptyList(), cur = 0, searchNav = false) }
            return
        }
        try {
            matchWorker.execute {
                val found = EditorSearchMath.computeMatches(textNow, queryNow, MAX_MATCHES)
                if (gen != matchGeneration) return@execute
                updateUi { it.copy(matches = found, cur = EditorSearchMath.coerce(current, found), searchNav = queryNow.isNotEmpty()) }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            val found = EditorSearchMath.computeMatches(textNow, queryNow, MAX_MATCHES)
            if (gen == matchGeneration) {
                updateUi { it.copy(matches = found, cur = EditorSearchMath.coerce(current, found), searchNav = queryNow.isNotEmpty()) }
            }
        }
    }

    fun step(delta: Int) {
        val ms = _uiState.value.matches
        if (ms.isEmpty()) return
        current = (EditorSearchMath.coerce(current, ms) + delta + ms.size) % ms.size
        val next = current
        updateUi { it.copy(searchNav = true, cur = next, navTick = it.navTick + 1) }
    }

    fun clearSearchNav() {
        updateUi { it.copy(searchNav = false) }
    }

    fun matchScrollTarget(top: Float, viewportH: Int): Int =
        EditorSearchMath.matchScrollTarget(top, viewportH, MATCH_LEAD_MIN_PX, MATCH_LEAD_MAX_PX)

    fun isFarJump(target: Int, currentScroll: Int): Boolean =
        EditorSearchMath.isFarJump(target, currentScroll, FAR_JUMP_PX)

    fun shouldAutosaveDraft(): Boolean = !_uiState.value.loading && !readOnly && _uiState.value.dirty

    suspend fun autosaveDraft(path: String) {
        delayFn(DRAFT_AUTOSAVE_DELAY_MS)
        withContext(io) { runCatching { drafts.save(path, _uiState.value.text) } }
    }

    suspend fun clearDraft(path: String) {
        withContext(io) { runCatching { drafts.remove(path) } }
    }

    fun pruneDrafts() {
        runCatching { drafts.prune(DRAFT_MAX_AGE_MILLIS) }
    }

    suspend fun save(path: String): SaveOutcome {
        val snapshot = _uiState.value.text
        val bytes: ByteArray? = withContext(io) {
            try {
                TextFile.encode(snapshot, fileCharset, fileBom)
            } catch (_: CharacterCodingException) {
                null
            }
        }
        if (bytes == null) return SaveOutcome.Encoding
        if (bytes.size > MAX_BYTES) return SaveOutcome.TooLarge
        updateUi { it.copy(saving = true) }
        try {
            return withContext(io) {
                runCatching {
                    val now = MessageDigest.getInstance("SHA-256").digest(readFileBytes(path))
                    if (!now.contentEquals(hash)) return@runCatching SaveOutcome.Changed
                    atomicWrite(File(path).toPath(), bytes)
                    runCatching { drafts.remove(path) }
                    hash = MessageDigest.getInstance("SHA-256").digest(bytes)
                    original = snapshot
                    computeDirty()
                    SaveOutcome.Saved
                }.getOrDefault(SaveOutcome.Error)
            }
        } finally {
            updateUi { it.copy(saving = false) }
        }
    }

    fun refreshImportedFonts() {
        updateUi { it.copy(importedFonts = fontManager.listImportedFonts()) }
    }

    fun onFontPickRequested() {
        updateUi { it.copy(fontNote = null) }
    }

    fun onFontImported() {
        val fonts = fontManager.listImportedFonts()
        updateUi { it.copy(importedFonts = fonts, fontNote = FontNote.Imported) }
    }

    fun onFontImportFailed() {
        updateUi { it.copy(fontNote = FontNote.Error) }
    }

    fun deleteImportedFont(name: String) {
        fontManager.deleteImportedFont(name)
        refreshImportedFonts()
    }

    suspend fun importFont(
        display: String?,
        openStream: (() -> InputStream?)?,
        canLoad: (File) -> Boolean
    ): String? = fontManager.importFont(display, openStream, canLoad)

    internal fun sanitize(display: String): String? = fontManager.sanitize(display)

    companion object {
        const val MAX_BYTES = 2 * 1024 * 1024

        const val MAX_MATCHES = 5000

        const val DRAFT_MAX_AGE_MILLIS = 30L * 24 * 60 * 60 * 1000

        const val DRAFT_AUTOSAVE_DELAY_MS = 1500L

        const val MAX_FONT_BYTES = 20L * 1024 * 1024

        const val MATCH_LEAD_MIN_PX = 48
        const val MATCH_LEAD_MAX_PX = 240

        const val FAR_JUMP_PX = 2000
    }
}
