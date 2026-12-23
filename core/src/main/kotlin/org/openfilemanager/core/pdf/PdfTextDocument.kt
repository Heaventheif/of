package org.openfilemanager.core.pdf

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

data class PdfOutlineEntry(val title: String, val level: Int, val pageIndex: Int)

data class PdfTextRun(val start: Int, val x: Double, val y: Double, val size: Double)

class PdfPageText(val text: String, val runs: List<PdfTextRun>, val box: DoubleArray, val rotate: Int, val skippedUnmapped: Boolean) {
    fun lineRange(yFrac: Double): IntArray? {
        if (rotate != 0 || runs.isEmpty()) return null
        val h = box[3] - box[1]
        if (h <= 0.0) return null
        val ty = box[3] - yFrac * h
        var best = runs[0]
        var bd = Math.abs(best.y + best.size * 0.3 - ty)
        for (r in runs) {
            val d = Math.abs(r.y + r.size * 0.3 - ty)
            if (d < bd) { best = r; bd = d }
        }
        val tol = Math.max(1.0, best.size * 0.5)
        var first = -1
        var last = -1
        for ((i, r) in runs.withIndex()) {
            if (Math.abs(r.y - best.y) <= tol) { if (first < 0) first = i; last = i }
        }
        if (first < 0) return null
        val start = runs[first].start.coerceIn(0, text.length)
        val nl = text.indexOf('\n', runs[last].start.coerceIn(0, text.length))
        return intArrayOf(start, if (nl < 0) text.length else nl)
    }

    fun lineBand(offset: Int): DoubleArray? {
        if (rotate != 0 || runs.isEmpty()) return null
        var lo = 0
        var hi = runs.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (runs[mid].start <= offset) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        if (found < 0) return null
        val r = runs[found]
        val h = box[3] - box[1]
        if (h <= 0.0) return null
        val top = (box[3] - (r.y + r.size * 0.95)) / h
        val height = r.size * 1.25 / h
        return doubleArrayOf(top.coerceIn(0.0, 1.0), height.coerceIn(0.0, 1.0))
    }
}

class PdfTextDocument private constructor(
    private val file: PdfFile,
    private val raf: RandomAccessFile?
) : Closeable {

    private class PageNode(
        val ref: Int,
        val dict: Map<String, Any?>,
        val resources: Any?,
        val mediaBox: Any?,
        val cropBox: Any?,
        val rotate: Any?
    )

    private val pages: List<PageNode> by lazy { collectPages() }
    private val pageIndexByRef: Map<Int, Int> by lazy { pages.withIndex().associate { it.value.ref to it.index } }
    private val fontCache = object : LinkedHashMap<Int, PdfFont>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, PdfFont>?): Boolean = size > 64
    }

    private val contentCache = object : LinkedHashMap<Int, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ByteArray>?): Boolean {
            var total = 0L
            for (v in values) total += v.size
            return total > MAX_CACHED_CONTENT_BYTES || size > 64
        }
    }
    private val inlineFontCache = object : LinkedHashMap<Map<String, Any?>, PdfFont>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<Map<String, Any?>, PdfFont>?
        ): Boolean = size > 64
    }

    @get:Synchronized
    val pageCount: Int get() = pages.size

    @Synchronized
    fun outline(): List<PdfOutlineEntry> {
        val outlines = file.dict(file.root()["Outlines"]) ?: return emptyList()
        val out = ArrayList<PdfOutlineEntry>()
        val seen = HashSet<Int>()
        walkOutline(outlines["First"], 0, out, seen)
        return out
    }

    @Synchronized
    fun pageText(index: Int): PdfPageText {
        val node = pages.getOrNull(index) ?: throw IndexOutOfBoundsException("page $index")
        val interp = PdfContentInterpreter(this)
        val contents = contentCache.getOrPut(index) { contentBytes(node) }
        interp.run(contents, node.resources, 0, doubleArrayOf(1.0, 0.0, 0.0, 1.0, 0.0, 0.0))
        val box = pageBox(node)
        return PdfPageText(interp.text(), interp.runs, box, ((file.int(node.rotate) ?: 0) % 360 + 360) % 360, interp.skippedUnmapped)
    }

    override fun close() {
        runCatching { raf?.close() }
    }

    private fun collectPages(): List<PageNode> {
        val result = ArrayList<PageNode>()
        val seen = HashSet<Int>()
        fun visit(ref: Any?, res: Any?, mb: Any?, cb: Any?, rot: Any?, depth: Int) {
            if (depth > 64 || result.size >= MAX_PAGES) return
            val num = (ref as? PdfRef)?.num
            if (num != null && !seen.add(num)) return
            val d = file.dict(ref) ?: return
            val r = d["Resources"] ?: res
            val m = d["MediaBox"] ?: mb
            val c = d["CropBox"] ?: cb
            val ro = d["Rotate"] ?: rot
            val kids = file.array(d["Kids"])
            if (kids != null && file.name(d["Type"]) != "Page") {
                for (k in kids) visit(k, r, m, c, ro, depth + 1)
            } else {
                result.add(PageNode(num ?: -1 - result.size, d, r, m, c, ro))
            }
        }
        visit(file.root()["Pages"], null, null, null, null, 0)
        return result
    }

    private fun pageBox(n: PageNode): DoubleArray {
        val arr = file.array(n.cropBox) ?: file.array(n.mediaBox)
        val v = arr?.mapNotNull { file.num(it) }
        if (v != null && v.size == 4) {
            return doubleArrayOf(minOf(v[0], v[2]), minOf(v[1], v[3]), maxOf(v[0], v[2]), maxOf(v[1], v[3]))
        }
        return doubleArrayOf(0.0, 0.0, 612.0, 792.0)
    }

    private fun contentBytes(n: PageNode): ByteArray {
        val c = file.resolve(n.dict["Contents"])
        val out = java.io.ByteArrayOutputStream()
        val folded = ArrayList<PdfStream>()
        fun add(v: Any?) {
            val s = file.resolve(v) as? PdfStream ?: return
            try {
                val decoded = file.decode(s)
                val combined = out.size().toLong() + decoded.size.toLong()
                if (combined > file.budget.maxPageContentBytes) {
                    throw PdfBudgetException("page content too large ($combined bytes)")
                }
                out.write(decoded); out.write('\n'.code)
                folded.add(s)
            } catch (e: PdfBudgetException) {
                throw e
            } catch (_: Exception) {
            }
        }
        if (c is List<*>) c.forEach { add(it) } else add(c)
        folded.forEach { file.evictDecoded(it) }
        return out.toByteArray()
    }

    private fun walkOutline(first: Any?, level: Int, out: MutableList<PdfOutlineEntry>, seen: MutableSet<Int>) {
        if (level > 24) return
        var cur = first
        while (cur != null && out.size < MAX_OUTLINE) {
            val num = (cur as? PdfRef)?.num
            if (num != null && !seen.add(num)) return
            val item = file.dict(cur) ?: return
            val title = textString(file.resolve(item["Title"]))?.trim().orEmpty()
            if (title.isNotEmpty()) out.add(PdfOutlineEntry(title, level, destinationPage(item)))
            if (item["First"] != null) walkOutline(item["First"], level + 1, out, seen)
            cur = item["Next"]
        }
    }

    private fun destinationPage(item: Map<String, Any?>): Int {
        var dest = item["Dest"]
        if (dest == null) {
            val action = file.dict(item["A"])
            if (action != null && file.name(action["S"]) == "GoTo") dest = action["D"]
        }
        return pageOfDest(dest, 0)
    }

    private fun pageOfDest(dest: Any?, depth: Int): Int {
        if (depth > 4) return -1
        return when (val d = file.resolve(dest)) {
            is List<*> -> when (val first = d.firstOrNull()) {
                is PdfRef -> pageIndexByRef[first.num] ?: -1
                is Number -> first.toInt().takeIf { it in 0 until pages.size } ?: -1
                else -> -1
            }
            is PdfName -> pageOfDest(namedDests[d.v], depth + 1)
            is PdfString -> pageOfDest(namedDests[String(d.bytes, Charsets.ISO_8859_1)], depth + 1)
            is Map<*, *> -> pageOfDest(d["D"], depth + 1)
            else -> -1
        }
    }

    private val namedDests: Map<String, Any?> by lazy {
        val map = HashMap<String, Any?>()
        val root = file.root()
        file.dict(root["Dests"])?.forEach { (k, v) -> map[k] = v }
        val names = file.dict(file.dict(root["Names"])?.get("Dests"))
        if (names != null) {
            val seen = HashSet<Int>()
            fun walk(node: Map<String, Any?>, depth: Int) {
                if (depth > 16 || map.size > MAX_NAMED) return
                file.array(node["Names"])?.let { arr ->
                    var i = 0
                    while (i + 1 < arr.size) {
                        val k = file.resolve(arr[i]) as? PdfString
                        if (k != null) map[String(k.bytes, Charsets.ISO_8859_1)] = arr[i + 1]
                        i += 2
                    }
                }
                file.array(node["Kids"])?.forEach { kid ->
                    val n = (kid as? PdfRef)?.num
                    if (n == null || seen.add(n)) file.dict(kid)?.let { walk(it, depth + 1) }
                }
            }
            walk(names, 0)
        }
        map
    }

    internal fun fontsOf(resources: Any?): Map<String, Any?> =
        file.dict(file.dict(resources)?.get("Font")) ?: emptyMap()

    internal fun fontFor(entry: Any?): PdfFont {
        val num = (entry as? PdfRef)?.num
        if (num != null) fontCache[num]?.let { return it }
        val d = file.dict(entry) ?: return PdfFont.UNMAPPED
        val f = if (num == null) inlineFontCache.getOrPut(d) { PdfFontLoader(file).load(d) } else PdfFontLoader(file).load(d)
        if (num != null) fontCache[num] = f
        return f
    }

    internal fun xobject(resources: Any?, name: String): PdfStream? =
        file.resolve(file.dict(file.dict(resources)?.get("XObject"))?.get(name)) as? PdfStream

    internal fun decodeStream(s: PdfStream): ByteArray = file.decode(s)
    internal fun dictOf(v: Any?): Map<String, Any?>? = file.dict(v)
    internal fun numbers(v: Any?): List<Double>? = file.array(v)?.mapNotNull { file.num(it) }

    companion object {
        private const val MAX_PAGES = 100_000
        private const val MAX_OUTLINE = 5_000
        private const val MAX_CACHED_CONTENT_BYTES = 64L shl 20
        private const val MAX_NAMED = 100_000

        /**
         * Opens a PDF from disk. The file is memory-mapped, so external
         * truncation or replacement while it is open can raise a native
         * SIGBUS when the mapped pages are touched; the file must stay stable
         * for the document's lifetime.
         */
        fun open(file: File): PdfTextDocument = open(file, PdfResourceBudget())

        internal fun open(file: File, budget: PdfResourceBudget): PdfTextDocument {
            val raf = RandomAccessFile(file, "r")
            try {
                if (raf.length() > Int.MAX_VALUE) throw PdfFormatException("file too large")
                val map = raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length())
                return build(map, raf, budget)
            } catch (t: Throwable) {
                runCatching { raf.close() }
                throw t
            }
        }

        fun open(bytes: ByteArray): PdfTextDocument = open(bytes, PdfResourceBudget())

        internal fun open(bytes: ByteArray, budget: PdfResourceBudget): PdfTextDocument = build(ByteBuffer.wrap(bytes), null, budget)

        private fun build(buf: ByteBuffer, raf: RandomAccessFile?, budget: PdfResourceBudget = PdfResourceBudget()): PdfTextDocument {
            val f = PdfFile(buf, budget)
            if (f.isEncrypted) throw PdfEncryptedException()
            return PdfTextDocument(f, raf)
        }

        private val PDF_DOC_HIGH = IntArray(0x80) { idx -> if (idx + 0x80 >= 0xA1) idx + 0x80 else 0xFFFD }
            .also { t ->
                val m = mapOf(
                    0x80 to 0x2022, 0x81 to 0x2020, 0x82 to 0x2021, 0x83 to 0x2026,
                    0x84 to 0x2014, 0x85 to 0x2013, 0x86 to 0x0192, 0x87 to 0x2044,
                    0x88 to 0x2039, 0x89 to 0x203A, 0x8A to 0x2212, 0x8B to 0x2030,
                    0x8C to 0x201E, 0x8D to 0x201C, 0x8E to 0x201D, 0x8F to 0x2018,
                    0x90 to 0x2019, 0x91 to 0x201A, 0x92 to 0x2122, 0x93 to 0xFB01,
                    0x94 to 0xFB02, 0x95 to 0x0141, 0x96 to 0x0152, 0x97 to 0x0160,
                    0x98 to 0x0178, 0x99 to 0x017D, 0x9A to 0x0131, 0x9B to 0x0142,
                    0x9C to 0x0153, 0x9D to 0x0161, 0x9E to 0x017E, 0x9F to 0xFFFD,
                    0xA0 to 0x20AC, 0xAD to 0xFFFD
                )
                for ((k, v) in m) t[k - 0x80] = v
            }

        internal fun decodeTextString(b: ByteArray): String {
            if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16BE)
            if (b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16LE)
            if (b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()) return String(b, 3, b.size - 3, Charsets.UTF_8)
            val sb = StringBuilder(b.size)
            for (x in b) {
                val c = x.toInt() and 0xff
                sb.append(if (c < 0x80) c.toChar() else PDF_DOC_HIGH[c - 0x80].toChar())
            }
            return sb.toString()
        }
    }

    private fun textString(v: Any?): String? = when (v) {
        is PdfString -> decodeTextString(v.bytes)
        is PdfName -> v.v
        else -> null
    }
}
