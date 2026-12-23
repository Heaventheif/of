package org.openfilemanager.core

import java.io.File

class DocFormatException(val reason: Reason) : Exception(reason.name) {
    enum class Reason { NOT_OLE, ENCRYPTED, UNSUPPORTED, TOO_LARGE, CORRUPT }
}

object DocTextExtractor {
    private const val MAX_FILE = 24L * 1024 * 1024
    private const val MAX_CHARS = 5_000_000
    private const val CP_ENTRY_BYTES = 4L
    private const val PN_ENTRY_BYTES = 8L
    private val SIGNATURE = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())

    fun extract(file: File): String {
        if (file.length() > MAX_FILE) throw DocFormatException(DocFormatException.Reason.TOO_LARGE)
        val data = try {
            file.readBytes()
        } catch (e: Exception) {
            throw DocFormatException(DocFormatException.Reason.CORRUPT)
        }
        return extract(data)
    }

    fun extract(data: ByteArray): String {
        if (data.size < 512 || !SIGNATURE.indices.all { data[it] == SIGNATURE[it] }) {
            throw DocFormatException(DocFormatException.Reason.NOT_OLE)
        }
        try {
            val cfb = Cfb(data)
            val word = cfb.stream("WordDocument") ?: throw DocFormatException(DocFormatException.Reason.UNSUPPORTED)
            return readText(cfb, word)
        } catch (e: DocFormatException) {
            throw e
        } catch (e: Exception) {
            throw DocFormatException(DocFormatException.Reason.CORRUPT)
        }
    }

    private fun readText(cfb: Cfb, w: ByteArray): String {
        if (u16(w, 0) != 0xA5EC) throw DocFormatException(DocFormatException.Reason.UNSUPPORTED)
        val flags = u16(w, 0x0A)
        if (flags and 0x0100 != 0) throw DocFormatException(DocFormatException.Reason.ENCRYPTED)
        val table = cfb.stream(if (flags and 0x0200 != 0) "1Table" else "0Table")
            ?: throw DocFormatException(DocFormatException.Reason.CORRUPT)

        var pos = 0x20
        pos += 2 + u16(w, pos) * 2
        val cslw = u16(w, pos)
        val lwStart = pos + 2
        val ccpText = u32(w, lwStart + 3 * 4)
        pos = lwStart + cslw * 4
        val cbRgFcLcb = u16(w, pos)
        if (cbRgFcLcb <= 33) throw DocFormatException(DocFormatException.Reason.UNSUPPORTED)
        val fcClx = u32(w, pos + 2 + 33 * 8)
        val lcbClx = u32(w, pos + 2 + 33 * 8 + 4)
        if (lcbClx <= 0) throw DocFormatException(DocFormatException.Reason.CORRUPT)

        var c = fcClx
        if (c < 0 || c >= table.size) throw DocFormatException(DocFormatException.Reason.CORRUPT)
        while (c + 3 <= table.size && table[c].toInt() == 0x01) {
            c += 3 + u16(table, c + 1)
            if (c < 0 || c >= table.size) throw DocFormatException(DocFormatException.Reason.CORRUPT)
        }
        if (c < 0 || c + 5 > table.size || table[c].toInt() != 0x02) {
            throw DocFormatException(DocFormatException.Reason.CORRUPT)
        }
        val lcb = u32(table, c + 1)
        val plc = c + 5
        val n = (lcb - 4) / 12
        if (n <= 0 || plc + (n + 1) * CP_ENTRY_BYTES + n * PN_ENTRY_BYTES > table.size) {
            throw DocFormatException(DocFormatException.Reason.CORRUPT)
        }

        val out = StringBuilder()
        val fields = ArrayList<Boolean>()
        for (i in 0 until n) {
            if (out.length > MAX_CHARS) break
            val cpStart = u32(table, plc + i * 4)
            val cpEnd = minOf(u32(table, plc + (i + 1) * 4), ccpText)
            if (cpStart >= ccpText || cpEnd <= cpStart) continue
            val fcRaw = u32(table, plc + (n + 1) * 4 + i * 8 + 2)
            val compressed = fcRaw and 0x40000000 != 0
            val fc = fcRaw and 0x3FFFFFFF
            val count = cpEnd - cpStart
            if (compressed) {
                val start = fc / 2
                if (start < 0 || count < 0 || start + count > w.size) {
                    throw DocFormatException(DocFormatException.Reason.CORRUPT)
                }
                val text = String(w, start, count, charset("windows-1252"))
                for (ch in text) {
                    append(out, fields, ch)
                    if (out.length > MAX_CHARS) break
                }
            } else {
                if (fc < 0 || count < 0 || fc + count * 2 > w.size) {
                    throw DocFormatException(DocFormatException.Reason.CORRUPT)
                }
                for (k in 0 until count) {
                    append(out, fields, u16(w, fc + k * 2).toChar())
                    if (out.length > MAX_CHARS) break
                }
            }
        }
        return out.toString().trim()
    }

    private fun append(out: StringBuilder, fields: ArrayList<Boolean>, ch: Char) {
        when (ch.code) {
            0x13 -> { fields.add(true); return }
            0x14 -> { if (fields.isNotEmpty()) fields[fields.size - 1] = false; return }
            0x15 -> { if (fields.isNotEmpty()) fields.removeAt(fields.size - 1); return }
        }
        if (fields.any { it }) return
        when (ch.code) {
            0x0D, 0x0B, 0x0C -> out.append('\n')
            0x07 -> if (out.isNotEmpty() && out.last() == '\t') out[out.length - 1] = '\n' else out.append('\t')
            0x09, 0x0A -> out.append(ch)
            0x1E -> out.append('-')
            in 0x00..0x1F -> Unit
            else -> out.append(ch)
        }
    }

    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
    private fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)

    private class Cfb(private val d: ByteArray) {
        private val sectorSize = 1 shl u16(d, 0x1E)
        private val miniSectorSize = 1 shl u16(d, 0x20)
        private val miniCutoff = u32(d, 0x38)
        private val fat: IntArray
        private val miniFat: IntArray
        private val dir: List<Entry>
        private var miniStream: ByteArray = ByteArray(0)

        class Entry(val name: String, val type: Int, val start: Int, val size: Int)

        init {
            if (sectorSize != 512 && sectorSize != 4096) throw DocFormatException(DocFormatException.Reason.CORRUPT)
            val numFat = u32(d, 0x2C)
            if (numFat < 0 || numFat > d.size / sectorSize) throw DocFormatException(DocFormatException.Reason.CORRUPT)
            val fatSectors = ArrayList<Int>()
            val seenFatSectors = HashSet<Int>()
            fun addFatSector(s: Int) {
                if (!seenFatSectors.add(s)) throw DocFormatException(DocFormatException.Reason.CORRUPT)
                fatSectors.add(s)
            }
            for (i in 0 until 109) {
                val s = u32(d, 0x4C + i * 4)
                // Special markers are structural, not FAT-sector indices.
                if (s >= 0 && !isSpecialSector(s) && fatSectors.size < numFat) addFatSector(s)
            }
            var difat = u32(d, 0x44)
            val seenDifat = HashSet<Int>()
            while (difat >= 0 && fatSectors.size < numFat) {
                if (!seenDifat.add(difat)) throw DocFormatException(DocFormatException.Reason.CORRUPT)
                val off = sectorOffset(difat)
                if (off < 0L || off + sectorSize.toLong() > d.size.toLong()) {
                    throw DocFormatException(DocFormatException.Reason.CORRUPT)
                }
                for (i in 0 until sectorSize / 4 - 1) {
                    val s = u32(d, off.toInt() + i * 4)
                    if (s >= 0 && fatSectors.size < numFat && !isSpecialSector(s)) addFatSector(s)
                }
                difat = u32(d, off.toInt() + sectorSize - 4)
            }
            // Special markers are negative, so the loop guard above already
            // excludes them while iterating; but a chain TERMINATOR of
            // FATSECT/DIFSECT (instead of ENDOFCHAIN/FREESECT) is corrupt.
            if (difat == FATSECT || difat == DIFSECT) throw DocFormatException(DocFormatException.Reason.CORRUPT)
            val per = sectorSize / 4
            fat = IntArray(fatSectors.size * per)
            for ((idx, s) in fatSectors.withIndex()) {
                val off = sectorOffset(s)
                if (off < 0L || off + sectorSize.toLong() > d.size.toLong()) {
                    throw DocFormatException(DocFormatException.Reason.CORRUPT)
                }
                for (i in 0 until per) fat[idx * per + i] = u32(d, off.toInt() + i * 4)
            }
            val dirBytes = readChain(u32(d, 0x30))
            val entries = ArrayList<Entry>()
            var p = 0
            while (p + 128 <= dirBytes.size) {
                val nameLen = u16(dirBytes, p + 0x40)
                val name = if (nameLen in 2..64) String(dirBytes, p, nameLen - 2, Charsets.UTF_16LE) else ""
                entries.add(Entry(name, dirBytes[p + 0x42].toInt(), u32(dirBytes, p + 0x74), u32(dirBytes, p + 0x78)))
                p += 128
            }
            dir = entries
            val root = entries.firstOrNull { it.type == 5 } ?: throw DocFormatException(DocFormatException.Reason.CORRUPT)
            miniStream = readChain(root.start).let { if (root.size in 0..it.size) it.copyOf(root.size) else it }
            val mf = readChain(u32(d, 0x3C))
            miniFat = IntArray(mf.size / 4) { u32(mf, it * 4) }
        }

        fun stream(name: String): ByteArray? {
            val e = dir.firstOrNull { it.type == 2 && it.name == name } ?: return null
            if (e.size < 0) return null
            return if (e.size < miniCutoff) readMini(e.start, e.size)
            else readChain(e.start).let { if (it.size > e.size) it.copyOf(e.size) else it }
        }

        /**
         * Overflow-safe byte offset of sector [id]: Long math, because
         * `(id + 1) * sectorSize` in Int can wrap for large ids.
         */
        private fun sectorOffset(id: Int): Long = (id.toLong() + 1L) * sectorSize.toLong()

        /** Special CFB sector markers (negative ids) that are NOT data sectors. */
        private fun isSpecialSector(id: Int): Boolean =
            id == ENDOFCHAIN || id == FREESECT || id == FATSECT || id == DIFSECT

        /**
         * Reads a FAT-terminated sector chain starting at [start], enforcing:
         * complete-range reads (a truncated trailing sector is a CORRUPT
         * rejection, never a partial write), Long offset math, special
         * markers rejected as indices, a bounded visited tracker sized to
         * the FAT, and a hard output cap of [MAX_FILE] before allocating.
         */
        private fun readChain(start: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val visited = java.util.BitSet(fat.size.coerceAtLeast(1))
            var s = start
            var written = 0L
            while (s in 0 until fat.size) {
                val off = sectorOffset(s)
                validate(!visited.get(s) && !outOfRange(off, sectorSize.toLong(), d.size.toLong()), corrupt())
                visited.set(s)
                out.write(d, off.toInt(), sectorSize)
                written += sectorSize.toLong()
                validate(written <= MAX_FILE, tooLarge())
                s = fat[s]
            }
            validate(s == ENDOFCHAIN, corrupt())
            return out.toByteArray()
        }

        /** Single throw point for per-sector guards. */
        private fun validate(ok: Boolean, e: DocFormatException) {
            if (!ok) throw e
        }

        private fun corrupt() = DocFormatException(DocFormatException.Reason.CORRUPT)

        private fun tooLarge() = DocFormatException(DocFormatException.Reason.TOO_LARGE)

        /** True when [off, off+len) does not lie inside [0, size). */
        private fun outOfRange(off: Long, len: Long, size: Long): Boolean =
            off < 0L || off > size || off + len > size

        /**
         * Reads a mini-FAT chain with the same guarantees as [readChain],
         * sized against [miniStream] and the mini-FAT instead.
         */
        private fun readMini(start: Int, size: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val visited = java.util.BitSet(miniFat.size.coerceAtLeast(1))
            var s = start
            var written = 0L
            // A mini chain pointing past the mini stream's end is a
            // truncation, not a silent stop: the caller asked for [size]
            // bytes and anything less is corrupt input.
            while (s in 0 until miniFat.size && out.size() < size) {
                val off = s.toLong() * miniSectorSize.toLong()
                val span = outOfRange(off, miniSectorSize.toLong(), miniStream.size.toLong())
                validate(!visited.get(s) && !span, corrupt())
                visited.set(s)
                out.write(miniStream, off.toInt(), miniSectorSize)
                written += miniSectorSize.toLong()
                validate(written <= MAX_FILE, tooLarge())
                s = miniFat[s]
            }
            validate(s == ENDOFCHAIN || out.size() >= size, corrupt())
            return out.toByteArray().let { if (it.size > size) it.copyOf(size) else it }
        }

        private companion object {
            const val ENDOFCHAIN = -2
            const val FREESECT = -1
            const val FATSECT = -3
            const val DIFSECT = -4
        }
    }

}
