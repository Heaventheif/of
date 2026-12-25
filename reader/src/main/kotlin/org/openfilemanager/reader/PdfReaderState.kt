package org.openfilemanager.reader

import androidx.annotation.StringRes
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import org.openfilemanager.core.AppDispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.core.pdf.PdfOutlineEntry

sealed interface ReaderStatus {
    data object Loading : ReaderStatus
    data object Ready : ReaderStatus
    data class Error(@StringRes val message: Int, val canOpenExternally: Boolean, val canRetry: Boolean = false) : ReaderStatus
}

class PdfSelection(val page: Int, val text: String, val hlStart: Int, val hlEnd: Int)

@Stable
class PdfReaderState(
    val file: File,
    private val store: ReaderStore,
    private val scope: CoroutineScope
) {
    var status: ReaderStatus by mutableStateOf(ReaderStatus.Loading)
        private set
    var engine: PdfEngine? = null
        private set
    var pageCount by mutableIntStateOf(0)
        private set
    var aspects by mutableStateOf(FloatArray(0))
        private set
    var prefs by mutableStateOf(ReaderPrefs())
        private set
    var zoom by mutableFloatStateOf(1f)
        private set
    var bookmarks by mutableStateOf<List<Bookmark>>(emptyList())
        private set
    var outline by mutableStateOf<List<PdfOutlineEntry>>(emptyList())
        private set

    lateinit var listState: LazyListState
        private set
    var viewportWidthPx by mutableIntStateOf(0)
    var restored by mutableStateOf(false)
        private set

    private var saved: ReadingPosition? = null
    private var docId: String = ""
    private var indexJob: Deferred<PdfTextIndex?>? = null
    private val indexRef = AtomicReference<PdfTextIndex?>(null)
    private var scanJob: Job? = null
    private var zoomJob: Job? = null
    private var scrollAnchorJob: Job? = null
    private var searchJob: Job? = null
    private var bookmarkJob: Job? = null

    /**
     * Monotonic generations of the active load and of the active search,
     * tracked independently so a new search never invalidates an in-flight
     * size scan (and vice versa). load() bumps both: it resets the document
     * and therefore any search over it. A late callback from an older
     * generation must never mutate `hits`/`scanned`/`aspects`.
     */
    private var loadGeneration = 0L
    private var searchGeneration = 0L
    private val persistCoordinator = PositionPersistCoordinator(AppDispatchers.io) { pos ->
        store.savePosition(docId, ReaderFormat.PDF, pos)
    }
    private val bookmarksCtl: ReaderBookmarkController? get() =
        if (docId.isEmpty()) null else ReaderBookmarkController(docId, ReaderFormat.PDF, store, scope)

    var resetHorizontal by mutableIntStateOf(0)
        private set

    var selection by mutableStateOf<PdfSelection?>(null)
        private set

    fun selectAt(page: Int, yFrac: Double?) {
        scope.launch {
            val s = indexJob?.await()?.pageSelection(page, yFrac)
            selection = PdfSelection(page, s?.text.orEmpty(), s?.hlStart ?: -1, s?.hlEnd ?: -1)
        }
    }

    fun clearSelection() { selection = null }

    fun pageAtViewportY(y: Float): Pair<Int, Double>? {
        val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size } ?: return null
        val h = pageHeightPx(item.index).toFloat()
        if (h <= 0f) return null
        val f = ((y - item.offset) / h).toDouble()
        return if (f in 0.0..1.0) item.index to f else null
    }

    var searchOpen by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
        private set
    var hits by mutableStateOf<List<PdfHit>>(emptyList())
        private set
    var currentHit by mutableIntStateOf(-1)
        private set
    var scanned by mutableIntStateOf(0)
        private set
    var searching by mutableStateOf(false)
        private set
    var searchOutcome by mutableStateOf<PdfSearchOutcome?>(null)
        private set
    var band by mutableStateOf<Pair<Int, DoubleArray>?>(null)
        private set

    suspend fun load() {
        scanJob?.cancel()
        indexJob?.cancel()
        indexRef.getAndSet(null)?.close()
        // Invalidate callbacks of any previous document load and search.
        loadGeneration++
        searchGeneration++
        status = ReaderStatus.Loading
        val present = withContext(AppDispatchers.io) {
            file.exists() to file.canRead()
        }
        if (!present.first) { status = ReaderStatus.Error(R.string.rd_err_missing, false); return }
        if (!present.second) { status = ReaderStatus.Error(R.string.rd_err_unreadable, true); return }
        docId = try { withContext(AppDispatchers.io) { store.docId(file) } }
            catch (e: Exception) { status = ReaderStatus.Error(R.string.rd_err_unreadable, true); return }
        when (val r = PdfEngine.open(file)) {
            PdfOpenResult.Password -> { status = ReaderStatus.Error(R.string.rd_err_password, true); return }
            PdfOpenResult.Corrupt -> { status = ReaderStatus.Error(R.string.rd_err_corrupt_pdf, true); return }
            PdfOpenResult.Empty -> { status = ReaderStatus.Error(R.string.rd_err_empty, true); return }
            PdfOpenResult.Unreadable -> { status = ReaderStatus.Error(R.string.rd_err_unreadable, true); return }
            is PdfOpenResult.Ok -> engine = r.engine
        }
        val e = engine ?: return
        prefs = store.prefsNow()
        zoom = prefs.pdfZoom
        saved = store.position(docId, ReaderFormat.PDF)
        pageCount = e.pageCount
        val start = (saved?.a ?: 0).coerceIn(0, e.pageCount - 1)
        listState = LazyListState(firstVisibleItemIndex = start)
        aspects = FloatArray(e.pageCount) { PdfEngine.DEFAULT_ASPECT }
        status = ReaderStatus.Ready

        val activeLoadGen = ++loadGeneration
        scope.launch {
            e.scanSizes { snapshot ->
                // The callback marshals to Main and re-validates the load
                // generation before mutating `aspects`. withContext - not
                // launch - so the delivery completes BEFORE the scan job can
                // finish: a fast scan must never lose its last update to the
                // job's own completion (which is what the old fire-and-forget
                // launch raced against).
                withContext(AppDispatchers.main) {
                    if (activeLoadGen != loadGeneration) return@withContext
                    val anchorPage = listState.firstVisibleItemIndex
                    val oldH = (pageHeightPx(anchorPage) + GAP_PX).coerceAtLeast(1)
                    val anchorFrac = (listState.firstVisibleItemScrollOffset.toFloat() / oldH).coerceIn(0f, 1f)
                    aspects = snapshot
                    val newH = (pageHeightPx(anchorPage) + GAP_PX).coerceAtLeast(1)
                    val drift = kotlin.math.abs(newH - oldH)
                    if (drift > 2 && !listState.isScrollInProgress) {
                        listState.scrollToItem(anchorPage, (anchorFrac * newH).roundToInt())
                    }
                }
            }
        }.also { scanJob = it }
        indexJob = scope.async(AppDispatchers.compute) {
            val idx = PdfTextIndex.open(file)
            // Only publish if this load is still the active one; a slower older
            // load must not overwrite (and leak) a newer load's indexRef.
            if (activeLoadGen != loadGeneration) {
                idx?.close()
                return@async null
            }
            indexRef.set(idx)
            try {
                if (idx != null) {
                    val visibleOutline = idx.outline().filter { it.pageIndex in 0 until e.pageCount }
                    // REV-M4b: only publish the outline when this load is
                    // still the active one; a slower older load must not
                    // overwrite a newer load's outline.
                    withContext(AppDispatchers.main) {
                        if (activeLoadGen == loadGeneration) outline = visibleOutline
                    }
                }
                idx
            } catch (t: Throwable) {
                // close() may already have taken and closed the index.
                if (indexRef.compareAndSet(idx, null)) idx?.close()
                if (t is kotlinx.coroutines.CancellationException) throw t
                null
            }
        }
        bookmarkJob = scope.launch { store.bookmarks(docId, ReaderFormat.PDF).collect { bookmarks = it } }
    }

    fun close() {
        val lastPos = currentPositionOrNull()
        persistCoordinator.close(lastPos)
        searchJob?.cancel()
        bookmarkJob?.cancel()
        scanJob?.cancel()
        zoomJob?.cancel()
        scrollAnchorJob?.cancel()
        indexJob?.cancel()
        indexRef.getAndSet(null)?.close()
        engine?.close()
        engine = null
    }

    fun aspectOf(page: Int): Float = aspects.getOrNull(page)?.takeIf { it > 0f } ?: PdfEngine.DEFAULT_ASPECT

    fun pageWidthPx(z: Float = zoom): Int = (viewportWidthPx * z).roundToInt().coerceAtLeast(1)

    fun pageHeightPx(page: Int, z: Float = zoom): Int = (pageWidthPx(z) / aspectOf(page)).roundToInt()

    suspend fun restorePosition() {
        if (restored || viewportWidthPx <= 0) return
        val p = saved
        if (p != null) {
            val page = p.a.coerceIn(0, pageCount - 1)
            listState.scrollToItem(page, (p.f * (pageHeightPx(page) + GAP_PX)).roundToInt().coerceAtLeast(0))
        }
        restored = true
    }

    fun currentPage(): Int {
        val info = listState.layoutInfo
        val vis = info.visibleItemsInfo
        if (vis.isEmpty()) return listState.firstVisibleItemIndex
        val top = info.viewportStartOffset
        val bottom = info.viewportEndOffset
        return vis.maxByOrNull { minOf(it.offset + it.size, bottom) - maxOf(it.offset, top) }?.index ?: 0
    }

    private fun currentFraction(): Float {
        val page = listState.firstVisibleItemIndex
        val h = (pageHeightPx(page) + GAP_PX).coerceAtLeast(1)
        return (listState.firstVisibleItemScrollOffset.toFloat() / h).coerceIn(0f, 1f)
    }

    private fun currentPositionOrNull(): ReadingPosition? {
        if (!restored || status != ReaderStatus.Ready || docId.isEmpty()) return null
        val page = listState.firstVisibleItemIndex
        val f = currentFraction()
        val progress = ((page + f) / pageCount.coerceAtLeast(1)).coerceIn(0f, 1f)
        return ReadingPosition(page, f, progress, System.currentTimeMillis())
    }

    fun persistPositionNow() {
        currentPositionOrNull()?.let { persistCoordinator.persist(it) }
    }

    fun scrollToPage(page: Int, fraction: Float = 0f) {
        if (pageCount == 0) return
        val p = page.coerceIn(0, pageCount - 1)
        scope.launch {
            listState.scrollToItem(p, (fraction * (pageHeightPx(p) + GAP_PX)).roundToInt().coerceAtLeast(0))
            persistPositionNow()
        }
    }

    fun applyZoom(z: Float) {
        val next = z.coerceIn(ReaderPrefs.MIN_ZOOM, ReaderPrefs.MAX_ZOOM)
        if (next == zoom) return
        val old = zoom
        val first = listState.firstVisibleItemIndex
        val offset = listState.firstVisibleItemScrollOffset
        zoom = next
        scrollAnchorJob?.cancel()
        scrollAnchorJob = scope.launch { listState.scrollToItem(first, (offset * (next / old)).roundToInt()) }
        zoomJob?.cancel()
        zoomJob = scope.launch { delay(500); store.setPdfZoom(next) }
    }

    fun zoomBy(factor: Float) = applyZoom(zoom * factor)

    fun fitWidth() = applyZoom(1f)

    fun resetZoom() { applyZoom(1f); resetHorizontal++ }

    fun toggleZoom() = if (zoom > 1.2f) resetZoom() else applyZoom(2.5f)

    fun setDark(on: Boolean) { prefs = prefs.copy(pdfDark = on); scope.launch { store.setPdfDark(on) } }

    fun bookmarkOnPage(page: Int): Bookmark? = bookmarks.firstOrNull { it.a == page }

    fun addBookmark(title: String) {
        val page = currentPage()
        val frac = if (listState.firstVisibleItemIndex == page) currentFraction() else 0f
        bookmarksCtl?.add(title, page, frac)
    }

    fun removeBookmark(b: Bookmark) { bookmarksCtl?.remove(b) }

    fun renameBookmark(b: Bookmark, title: String) { bookmarksCtl?.rename(b, title) }

    fun openSearch() { searchOpen = true }

    fun closeSearch() {
        searchOpen = false
        searchJob?.cancel()
        searchGeneration++
        query = ""; hits = emptyList(); currentHit = -1; band = null
        searching = false; searchOutcome = null; scanned = 0
    }

    fun setQueryText(q: String) {
        query = q
        searchJob?.cancel()
        hits = emptyList(); currentHit = -1; band = null; searchOutcome = null; scanned = 0
        // New search: everything from an older search generation is stale.
        val activeSearchGen = ++searchGeneration
        if (q.isBlank()) { searching = false; return }
        searching = true
        searchJob = scope.launch {
            delay(300)
            val idx = indexJob?.await()
            if (idx == null) { searching = false; searchOutcome = PdfSearchOutcome.UNREADABLE; return@launch }
            val outcome = try {
                idx.search(q) { found, done ->
                    // The callback runs on the IO dispatcher; Compose state
                    // must only be mutated on the main thread, and only while
                    // THIS search is still the active one. withContext - not
                    // launch - so a fast (e.g. one-page) search delivers its
                    // hits BEFORE the search job completes; the old
                    // fire-and-forget launch lost that race and never showed
                    // the hits.
                    withContext(AppDispatchers.main) {
                        if (activeSearchGen != searchGeneration || query != q) {
                            return@withContext
                        }
                        val first = hits.isEmpty() && found.isNotEmpty()
                        hits = found
                        scanned = done
                        if (first) {
                            currentHit = 0
                            showHit(0)
                        }
                    }
                }
            } finally {
                if (activeSearchGen == searchGeneration) searching = false
            }
            if (activeSearchGen == searchGeneration) searchOutcome = outcome
        }
    }

    fun stepHit(delta: Int) {
        if (hits.isEmpty()) return
        val next = (currentHit + delta + hits.size) % hits.size
        currentHit = next
        scope.launch { showHit(next) }
    }

    private suspend fun showHit(i: Int) {
        // REV-M4a: capture the search generation; a stale showHit (closed or
        // replaced search) must not move the band or scroll the list.
        val activeSearchGen = searchGeneration
        val h = hits.getOrNull(i) ?: return
        val idx = indexJob?.await()
        if (activeSearchGen != searchGeneration) return
        val b = idx?.band(h)
        band = b?.let { h.page to it }
        val frac = if (b != null) (b[0] - 0.08).coerceAtLeast(0.0).toFloat() else 0f
        val target = h.page.coerceIn(0, pageCount - 1)
        val offset = (frac * (pageHeightPx(target) + GAP_PX)).roundToInt()
        val distance = kotlin.math.abs(target - listState.firstVisibleItemIndex)
        if (distance <= 3) listState.animateScrollToItem(target, offset)
        else listState.scrollToItem(target, offset)
    }

    companion object {
        const val GAP_PX = 24
    }
}
