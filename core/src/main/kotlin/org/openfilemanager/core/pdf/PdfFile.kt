package org.openfilemanager.core.pdf

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.zip.Inflater

private class XEntry(val type: Int, val a: Long, val b: Int)

internal class PdfFile(val buf: ByteBuffer, val budget: PdfResourceBudget = PdfResourceBudget()) {

    private val xref = HashMap<Int, XEntry>()
    private val trailer = HashMap<String, Any?>()

    private val cache = object : LinkedHashMap<Int, Any?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Any?>?): Boolean =
            size > budget.maxCachedObjects
    }
    private val objStmCache = object : LinkedHashMap<Int, Pair<List<Pair<Int, Int>>, ByteBuffer>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Pair<List<Pair<Int, Int>>, ByteBuffer>>?) = size > 4
    }
    private val loading = HashSet<Int>()

    private val decodedCache = LinkedHashMap<Long, ByteArray>(16, 0.75f, true)
    private var decodedCacheBytes = 0L
    private val decoding = HashMap<Long, CompletableFuture<ByteArray>>()

    val isEncrypted: Boolean get() = trailer["Encrypt"] != null

    init {
        val start = findStartXref()
        readXrefChain(start)
        if (trailer["Root"] == null) throw PdfFormatException("no Root in trailer")
    }

    fun resolve(v: Any?): Any? {
        var cur = v
        var hops = 0
        while (cur is PdfRef && hops++ < 32) cur = obj(cur.num)
        return if (cur is PdfRef) null else cur
    }

    @Suppress("UNCHECKED_CAST")
    fun dict(v: Any?): Map<String, Any?>? = when (val r = resolve(v)) {
        is Map<*, *> -> r as Map<String, Any?>
        is PdfStream -> r.dict
        else -> null
    }

    @Suppress("UNCHECKED_CAST")
    fun array(v: Any?): List<Any?>? = resolve(v) as? List<Any?>

    fun name(v: Any?): String? = (resolve(v) as? PdfName)?.v

    fun num(v: Any?): Double? = (resolve(v) as? Number)?.toDouble()

    fun int(v: Any?): Int? = (resolve(v) as? Number)?.toInt()

    fun root(): Map<String, Any?> = dict(trailer["Root"]) ?: throw PdfFormatException("bad Root")

    private fun findStartXref(): Int {
        val lim = buf.limit()
        val from = maxOf(0, lim - 2048)
        val key = "startxref".toByteArray(Charsets.ISO_8859_1)
        var i = lim - key.size
        while (i >= from) {
            var ok = true
            for (k in key.indices) if (buf.get(i + k) != key[k]) { ok = false; break }
            if (ok) {
                val lx = PdfLexer(buf, i + key.size)
                val off = lx.readInt()
                // A forged >2 GiB startxref must fail as a format error, not
                // wrap around through Int truncation into a readable offset.
                if (off < 0L || off >= buf.limit().toLong()) throw PdfFormatException("startxref out of range")
                return off.toInt()
            }
            i--
        }
        throw PdfFormatException("startxref not found")
    }

    private fun readXrefChain(first: Int) {
        val seen = HashSet<Int>()
        var off = first
        var hops = 0
        while (off in 0 until buf.limit() && seen.add(off)) {
            if (++hops > MAX_XREF_CHAIN) throw PdfFormatException("xref chain too long")
            val lx = PdfLexer(buf, off)
            off = if (lx.startsWith("xref")) readXrefTableBranch(lx, seen) else readXrefStreamBranch(off)
        }
    }

    /**
     * Table branch of [readXrefChain]: merges the trailer, follows a valid
     * XRefStm hybrid offset, and returns the validated Prev offset.
     */
    private fun readXrefTableBranch(lx: PdfLexer, seen: HashSet<Int>): Int {
        lx.pos += 4
        val tr = readXrefTable(lx)
        tr.forEach { (k, v) -> if (!trailer.containsKey(k)) trailer[k] = v }
        // Long-validated offsets only: a >2 GiB (or negative) entry must
        // drop out of the loop, never truncate into a fake one.
        val stmOff = (tr["XRefStm"] as? Number)?.toLong()
        if (stmOff != null && stmOff in 0 until buf.limit().toLong() && seen.add(stmOff.toInt())) {
            try { readXrefStream(stmOff.toInt()) } catch (e: PdfFormatException) {}
        }
        return clampedPrev(tr["Prev"])
    }

    /** Stream branch of [readXrefChain]: merges and returns validated Prev. */
    private fun readXrefStreamBranch(off: Int): Int {
        val d = readXrefStream(off)
        d.forEach { (k, v) -> if (!trailer.containsKey(k)) trailer[k] = v }
        return clampedPrev(d["Prev"])
    }

    /** Prev/XRefStm offset narrowed only when it lies inside the buffer. */
    private fun clampedPrev(v: Any?): Int {
        val n = (v as? Number)?.toLong() ?: -1L
        return if (n in 0 until buf.limit().toLong()) n.toInt() else -1
    }

    @Suppress("CyclomaticComplexMethod", "ThrowsCount")
    private fun readXrefTable(lx: PdfLexer): Map<String, Any?> {
        var processed = 0
        while (true) {
            lx.skipWs()
            if (lx.startsWith("trailer")) { lx.pos += 7; break }
            val firstNum = lx.readInt()
            val countLong = lx.readInt()
            if (countLong < 0 || countLong > budget.maxXrefEntries) {
                throw PdfFormatException("xref table too large")
            }
            val count = countLong.toInt()
            for (i in 0 until count) {
                if (++processed > budget.maxXrefEntries) throw PdfFormatException("xref table too large")
                val offset = lx.readInt()
                val gen = lx.readInt().toInt()
                lx.skipWs()
                if (lx.pos >= buf.limit()) throw PdfFormatException("truncated xref table")
                val kind = buf.get(lx.pos).toInt().toChar()
                lx.pos++
                val objectNum = firstNum + i.toLong()
                if (objectNum !in 0..Int.MAX_VALUE.toLong()) continue
                val num = objectNum.toInt()
                if (kind == 'n' && offset > 0) xref.putIfAbsent(num, XEntry(1, offset, gen))
                else if (kind == 'f') xref.putIfAbsent(num, XEntry(0, 0, gen))
                if (xref.size > budget.maxXrefEntries) throw PdfFormatException("xref table too large")
            }
        }
        @Suppress("UNCHECKED_CAST")
        return (PdfLexer(buf, lx.pos).readValue() as? Map<String, Any?>) ?: throw PdfFormatException("bad trailer")
    }

    @Suppress("NestedBlockDepth", "CyclomaticComplexMethod", "ThrowsCount")
    private fun readXrefStream(offset: Int): Map<String, Any?> {
        val parsed = parseIndirectAt(offset, expectNum = null) as? PdfStream ?: throw PdfFormatException("xref stream expected")
        val d = parsed.dict
        val w = (d["W"] as? List<*>)?.map { (it as? Number)?.toInt() ?: 0 } ?: throw PdfFormatException("bad W")
        if (w.size < 3) throw PdfFormatException("bad W")
        if (w.any { it < 0 || it > 8 }) throw PdfFormatException("bad W width")
        val size = (d["Size"] as? Number)?.toInt() ?: 0
        val index = (d["Index"] as? List<*>)?.map { (it as? Number)?.toInt() ?: 0 } ?: listOf(0, size)
        val data = decode(parsed)
        var p = 0
        val rowLen = w[0].toLong() + w[1] + w[2]
        if (rowLen <= 0) throw PdfFormatException("bad W")
        if (rowLen > data.size) throw PdfFormatException("xref stream shorter than one row")
        fun field(len: Int, default: Long): Long {
            if (len == 0) return default
            if (p + len > data.size) throw PdfFormatException("xref stream truncated")
            var v = 0L
            for (k in 0 until len) v = (v shl 8) or (data[p + k].toLong() and 0xff)
            p += len
            return v
        }
        var i = 0
        var processed = 0
        while (i + 1 < index.size) {
            val start = index[i]
            val cnt = index[i + 1]
            if (cnt <= 0) { i += 2; continue }
            for (k in 0 until cnt) {
                if (p + rowLen > data.size) break
                val type = field(w[0], 1).toInt()
                val f2 = field(w[1], 0)
                val f3 = field(w[2], 0).toInt()
                val objectNum = start.toLong() + k.toLong()
                if (objectNum in 0..Int.MAX_VALUE.toLong()) {
                    val num = objectNum.toInt()
                    when (type) {
                        1 -> xref.putIfAbsent(num, XEntry(1, f2, f3))
                        2 -> xref.putIfAbsent(num, XEntry(2, f2, f3))
                        0 -> xref.putIfAbsent(num, XEntry(0, 0, 0))
                    }
                }
                if (++processed > budget.maxXrefEntries || xref.size > budget.maxXrefEntries) {
                    throw PdfFormatException("xref stream too large")
                }
            }
            i += 2
        }
        return d
    }

    fun obj(num: Int): Any? {
        if (cache.containsKey(num)) return cache[num]
        val e = xref[num] ?: return null
        if (!loading.add(num)) return null
        try {
            val v: Any? = when (e.type) {
                1 -> catchParseErrors {
                    // Validate the full Long offset before narrowing: a forged
                    // >2 GiB entry offset must parse as absent, not wrap.
                    val o = e.a
                    if (o !in 0 until buf.limit().toLong()) null
                    else parseIndirectAt(o.toInt(), num)
                }
                2 -> catchParseErrors {
                    val o = e.a
                    if (o !in 0 until buf.limit().toLong()) null
                    else objectFromStream(o.toInt(), e.b, num)
                }
                else -> null
            }
            cache[num] = v
            return v
        } finally {
            loading.remove(num)
        }
    }

    private inline fun <T> catchParseErrors(block: () -> T): T? = try {
        block()
    } catch (e: PdfFormatException) {
        null
    } catch (e: java.io.IOException) {
        null
    } catch (e: IllegalStateException) {
        null
    }

    private fun parseIndirectAt(offset: Int, expectNum: Int?): Any? {
        if (offset < 0 || offset >= buf.limit()) throw PdfFormatException("bad offset")
        val lx = PdfLexer(buf, offset)
        val n = lx.readInt().toInt()
        lx.readInt()
        lx.skipWs()
        if (!lx.startsWith("obj")) throw PdfFormatException("obj expected")
        lx.pos += 3
        if (expectNum != null && n != expectNum) throw PdfFormatException("object number mismatch")
        val value = lx.readValue()
        if (value is Map<*, *>) {
            lx.skipWs()
            if (lx.startsWith("stream")) {
                lx.pos += 6
                if (lx.pos < buf.limit() && buf.get(lx.pos).toInt() == '\r'.code) lx.pos++
                if (lx.pos < buf.limit() && buf.get(lx.pos).toInt() == '\n'.code) lx.pos++
                @Suppress("UNCHECKED_CAST")
                val d = value as Map<String, Any?>
                val start = lx.pos
                var len = resolveLengthSafely(d["Length"])
                // Guard the addition against Int overflow and against lengths
                // that leave the buffer before endstreamFollows indexes it.
                val end = start.toLong() + len.toLong()
                val endInRange = len >= 0 && end >= 0 && end <= buf.limit().toLong()
                if (!endInRange || !endstreamFollows(end.toInt())) {
                    len = scanEndstream(start) - start
                }
                return PdfStream(d, start, maxOf(0, len), buf)
            }
        }
        return if (value is PdfKeyword) null else value
    }

    private fun resolveLengthSafely(v: Any?): Int {
        val r = when (v) {
            is Number -> v
            is PdfRef -> resolve(v) as? Number
            else -> null
        } ?: return -1
        return r.toLong().coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private fun endstreamFollows(at: Int): Boolean {
        if (at < 0 || at > buf.limit()) return false
        var p = at
        while (p < buf.limit() && PdfLexer.isWs(buf.get(p).toInt() and 0xff)) p++
        val key = "endstream"
        if (p + key.length > buf.limit()) return false
        for (i in key.indices) if (buf.get(p + i).toInt() != key[i].code) return false
        return true
    }

    private fun scanEndstream(from: Int): Int {
        val key = "endstream".toByteArray(Charsets.ISO_8859_1)
        var i = from
        val window = minOf(buf.limit().toLong(), from.toLong() + MAX_ENDSTREAM_SCAN_BYTES)
        val last = minOf(buf.limit() - key.size.toLong(), window).toInt()
        while (i <= last) {
            if (buf.get(i) == key[0]) {
                var ok = true
                for (k in 1 until key.size) if (buf.get(i + k) != key[k]) { ok = false; break }
                if (ok) {
                    var e = i
                    if (e > from && buf.get(e - 1).toInt() == '\n'.code) e--
                    if (e > from && buf.get(e - 1).toInt() == '\r'.code) e--
                    return e
                }
            }
            i++
        }
        if (window < buf.limit()) throw PdfFormatException("endstream not found within scan window")
        return buf.limit()
    }

    private fun objectFromStream(stmNum: Int, index: Int, wantedNum: Int): Any? {
        val entry = objStmCache[stmNum] ?: run {
            val s = obj(stmNum) as? PdfStream ?: return null
            val n = int(s.dict["N"]) ?: return null
            if (n < 0 || n > budget.maxObjectsPerStream) throw PdfFormatException("object stream N too large")
            val first = int(s.dict["First"]) ?: return null
            if (first < 0) throw PdfFormatException("object stream First negative")
            val data = decode(s)
            val bb = ByteBuffer.wrap(data)
            val lx = PdfLexer(bb, 0, allowRefs = false)
            val table = ArrayList<Pair<Int, Int>>(n)
            for (i in 0 until n) {
                val on = lx.readInt().toInt()
                val off = lx.readInt()
                if (off < 0) continue
                val absOff = first.toLong() + off
                if (absOff !in 0 until data.size.toLong()) continue
                table.add(on to absOff.toInt())
            }
            val pair = table to bb
            objStmCache[stmNum] = pair
            pair
        }
        val (table, bb) = entry
        val slot = table.getOrNull(index)?.takeIf { it.first == wantedNum } ?: table.firstOrNull { it.first == wantedNum } ?: return null
        val lx = PdfLexer(bb, slot.second)
        val v = lx.readValue()
        return if (v is PdfKeyword) null else v
    }

    fun rawBytes(s: PdfStream, maxRaw: Int = RAW_STREAM_LIMIT): ByteArray {
        val len = s.length.coerceAtLeast(0)
        if (len > maxRaw) throw PdfFormatException("raw stream too large")
        val dup = s.buf.duplicate()
        dup.position(s.start)
        val read = minOf(len, dup.remaining()).coerceAtLeast(0)
        val out = ByteArray(read)
        if (read > 0) dup.get(out, 0, read)
        return out
    }

    fun decode(s: PdfStream, maxOutput: Int = budget.maxStreamBytes): ByteArray {
        val key = s.start.toLong() shl 32 or (s.length.toLong() and 0xffffffffL)
        synchronized(this) {
            decodedCache[key]?.let { return it }
        }
        val mine = CompletableFuture<ByteArray>()
        val existing: CompletableFuture<ByteArray>?
        synchronized(this) {
            existing = decoding.putIfAbsent(key, mine)
        }
        if (existing != null) {
            // Share the first attempt's failure with current waiters instead of
            // each redoing the decode; the entry is removed afterwards, so a
            // later retry starts fresh.
            return try {
                existing.get()
            } catch (e: java.util.concurrent.ExecutionException) {
                throw (e.cause ?: e)
            }
        }
        return try {
            val data = decodeUncached(s, maxOutput)
            mine.complete(data)
            synchronized(this) {
                decodedCache[key] = data
                decodedCacheBytes += data.size
                while (decodedCacheBytes > MAX_DECODED_CACHE_BYTES && decodedCache.size > 1) {
                    val it0 = decodedCache.entries.iterator()
                    val e = it0.next()
                    decodedCacheBytes -= e.value.size
                    it0.remove()
                }
            }
            data
        } catch (t: Throwable) {
            mine.completeExceptionally(t)
            throw t
        } finally {
            synchronized(this) { decoding.remove(key, mine) }
        }
    }

    fun evictDecoded(s: PdfStream) {
        val key = s.start.toLong() shl 32 or (s.length.toLong() and 0xffffffffL)
        synchronized(this) {
            val removed = decodedCache.remove(key) ?: return
            decodedCacheBytes -= removed.size
        }
    }

    private fun decodeUncached(s: PdfStream, maxOutput: Int): ByteArray {
        var data = rawBytes(s)
        val filters = filterNames(s.dict["Filter"] ?: s.dict["F"])
        if (filters.size > budget.maxFilterChain) {
            throw PdfFormatException("filter chain too long (${filters.size} > ${budget.maxFilterChain})")
        }
        val parms = parmList(s.dict["DecodeParms"] ?: s.dict["DP"], filters.size)
        for ((i, f) in filters.withIndex()) {
            data = when (f) {
                "FlateDecode", "Fl" -> applyPredictor(inflate(data, maxOutput), parms[i], maxOutput)
                "ASCIIHexDecode", "AHx" -> asciiHex(data, maxOutput)
                "ASCII85Decode", "A85" -> ascii85(data, maxOutput)
                "LZWDecode", "LZW" -> applyPredictor(lzw(data, int(parms[i]?.get("EarlyChange")) ?: 1, maxOutput), parms[i], maxOutput)
                else -> throw PdfFormatException("unsupported filter $f")
            }
            if (data.size > maxOutput) throw PdfFormatException("stream too large")
        }
        budget.chargeDecoded(s, data.size)
        return data
    }

    private fun filterNames(v: Any?): List<String> = when (val r = resolve(v)) {
        is PdfName -> listOf(r.v)
        is List<*> -> r.mapNotNull { name(it) }
        else -> emptyList()
    }

    private fun parmList(v: Any?, n: Int): List<Map<String, Any?>?> {
        val r = resolve(v)
        val out = ArrayList<Map<String, Any?>?>(n)
        for (i in 0 until n) {
            out.add(
                when (r) {
                    is Map<*, *> -> dict(r)
                    is List<*> -> dict(r.getOrNull(i))
                    else -> null
                }
            )
        }
        return out
    }

    private fun inflate(data: ByteArray, max: Int): ByteArray {
        val inf = Inflater()
        inf.setInput(data)
        val initial = (data.size.toLong() * 3).coerceIn(32L, minOf(max.toLong(), 1L shl 20)).toInt()
        val out = ByteArrayOutputStream(initial)
        val chunk = ByteArray(16 * 1024)
        try {
            while (!inf.finished()) {
                val n = inf.inflate(chunk)
                if (n == 0) break
                out.write(chunk, 0, n)
                if (out.size() > max) throw PdfFormatException("stream too large")
            }
        } catch (e: java.util.zip.DataFormatException) {
            if (out.size() == 0) throw PdfFormatException("bad flate data")
        } finally {
            inf.end()
        }
        return out.toByteArray()
    }

    private fun asciiHex(data: ByteArray, max: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(data.size / 2 + 8, max).coerceAtLeast(32))
        var hi = -1
        for (b in data) {
            val c = b.toInt() and 0xff
            if (c == '>'.code) break
            val v = PdfLexer.hexVal(c)
            if (v < 0) continue
            if (hi < 0) hi = v else {
                out.write((hi shl 4) or v)
                hi = -1
                if (out.size() > max) throw PdfFormatException("stream too large")
            }
        }
        if (hi >= 0) {
            out.write(hi shl 4)
            if (out.size() > max) throw PdfFormatException("stream too large")
        }
        return out.toByteArray()
    }

    private fun ascii85(data: ByteArray, max: Int): ByteArray {
        val initial = minOf((data.size.toLong() / 5 + 1) * 4, max.toLong() + 64L).toInt().coerceAtLeast(32)
        val out = ByteArrayOutputStream(initial)
        val group = LongArray(5)
        var n = 0
        var i = 0
        fun checkLimit() {
            if (out.size() > max) throw PdfFormatException("stream too large")
        }
        if (data.size >= 2 && data[0] == '<'.code.toByte() && data[1] == '~'.code.toByte()) i = 2
        while (i < data.size) {
            val c = data[i++].toInt() and 0xff
            if (PdfLexer.isWs(c)) continue
            if (c == '~'.code) break
            if (c == 'z'.code && n == 0) {
                out.write(0); out.write(0); out.write(0); out.write(0)
                checkLimit()
                continue
            }
            if (c < '!'.code || c > 'u'.code) continue
            group[n++] = (c - '!'.code).toLong()
            if (n == 5) {
                var v = 0L
                for (k in 0 until 5) v = v * 85 + group[k]
                out.write(((v shr 24) and 0xff).toInt()); out.write(((v shr 16) and 0xff).toInt())
                out.write(((v shr 8) and 0xff).toInt()); out.write((v and 0xff).toInt())
                n = 0
                checkLimit()
            }
        }
        if (n > 1) {
            for (k in n until 5) group[k] = 84
            var v = 0L
            for (k in 0 until 5) v = v * 85 + group[k]
            val bytes = intArrayOf(((v shr 24) and 0xff).toInt(), ((v shr 16) and 0xff).toInt(), ((v shr 8) and 0xff).toInt(), (v and 0xff).toInt())
            for (k in 0 until n - 1) out.write(bytes[k])
            checkLimit()
        }
        return out.toByteArray()
    }

    private fun lzw(data: ByteArray, earlyChange: Int, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val table = ArrayList<ByteArray>(4096)
        fun reset() {
            table.clear()
            for (i in 0 until 256) table.add(byteArrayOf(i.toByte()))
            table.add(ByteArray(0)); table.add(ByteArray(0))
        }
        reset()
        var bits = 9
        var bitBuf = 0
        var bitCnt = 0
        var prev: ByteArray? = null
        var idx = 0
        while (true) {
            while (bitCnt < bits && idx < data.size) { bitBuf = (bitBuf shl 8) or (data[idx++].toInt() and 0xff); bitCnt += 8 }
            if (bitCnt < bits) break
            val code = (bitBuf shr (bitCnt - bits)) and ((1 shl bits) - 1)
            bitCnt -= bits
            bitBuf = bitBuf and ((1 shl bitCnt) - 1)
            if (code == 256) { reset(); bits = 9; prev = null; continue }
            if (code == 257) break
            val entry: ByteArray = if (code < table.size) table[code]
            else if (prev != null) prev + prev[0]
            else break
            out.write(entry)
            if (out.size() > max) throw PdfFormatException("stream too large")
            if (prev != null && table.size < 4096) table.add(prev + entry[0])
            prev = entry
            val t = table.size + earlyChange
            bits = when { t >= 2048 -> 12; t >= 1024 -> 11; t >= 512 -> 10; else -> 9 }
        }
        return out.toByteArray()
    }

    private fun applyPredictor(data: ByteArray, parms: Map<String, Any?>?, maxOutput: Int): ByteArray {
        val predictor = int(parms?.get("Predictor")) ?: 1
        if (predictor < 10) return data
        val columns = int(parms?.get("Columns")) ?: 1
        val colors = int(parms?.get("Colors")) ?: 1
        val bpc = int(parms?.get("BitsPerComponent")) ?: 8
        if (columns <= 0 || colors <= 0 || bpc <= 0) return data
        val bpp = maxOf(1, ((colors.toLong() * bpc + 7) / 8).toInt())
        val rowLenLong = (columns.toLong() * colors * bpc + 7) / 8
        if (rowLenLong > maxOutput) throw PdfFormatException("predictor row too large ($rowLenLong bytes)")
        val rowLen = rowLenLong.toInt()
        if (rowLen <= 0) return data
        val rows = data.size / (rowLen + 1)
        val out = ByteArray(rows * rowLen)
        var prevRow = ByteArray(rowLen)
        var cur = ByteArray(rowLen)
        for (r in 0 until rows) {
            val base = r * (rowLen + 1)
            val ft = data[base].toInt()
            System.arraycopy(data, base + 1, cur, 0, rowLen)
            when (ft) {
                1 -> for (i in bpp until rowLen) cur[i] = (cur[i] + cur[i - bpp]).toByte()
                2 -> for (i in 0 until rowLen) cur[i] = (cur[i] + prevRow[i]).toByte()
                3 -> for (i in 0 until rowLen) {
                    val left = if (i >= bpp) cur[i - bpp].toInt() and 0xff else 0
                    cur[i] = (cur[i] + ((left + (prevRow[i].toInt() and 0xff)) / 2)).toByte()
                }
                4 -> for (i in 0 until rowLen) {
                    val a = if (i >= bpp) cur[i - bpp].toInt() and 0xff else 0
                    val b = prevRow[i].toInt() and 0xff
                    val c = if (i >= bpp) prevRow[i - bpp].toInt() and 0xff else 0
                    val p = a + b - c
                    val pa = Math.abs(p - a); val pb = Math.abs(p - b); val pc = Math.abs(p - c)
                    val pred = if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
                    cur[i] = (cur[i] + pred).toByte()
                }
            }
            System.arraycopy(cur, 0, out, r * rowLen, rowLen)
            val t = prevRow; prevRow = cur; cur = t
        }
        return out
    }

    private companion object {
        const val RAW_STREAM_LIMIT = 128 shl 20
        const val MAX_XREF_CHAIN = 4096
        const val MAX_ENDSTREAM_SCAN_BYTES = 64L shl 20
        const val MAX_DECODED_CACHE_BYTES = 64L shl 20
    }
}
