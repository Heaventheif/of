package org.openfilemanager.core

import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.io.OutputStreamWriter
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.util.UUID

enum class OpKind { COPY, MOVE, DELETE, RENAME, EXTRACT, COMPRESS }

enum class OpState { RUNNING, FINISHED, FAILED, CANCELLED, INTERRUPTED }

enum class ItemState { PENDING, RUNNING, DONE, FAILED, SKIPPED }

enum class OpItemKind { FILE, DIR_CREATE, TREE_MOVE, TREE_DELETE }

data class OpRecord(
    val id: String,
    val kind: OpKind,
    val state: OpState,
    val sources: List<String>,
    val targetDir: String,
    val createdAt: Long,
    val finishedAt: Long = 0,
    val ok: Int = 0,
    val failed: Int = 0,
    val skipped: Int = 0,
    val totalBytes: Long = 0,
    val message: String = "",
    val conflictPolicy: String = ""
) {
}

data class OpItemRecord(
    val opId: String,
    val index: Int,
    val itemKind: OpItemKind,
    val state: ItemState,
    val src: String,
    val dst: String,
    val extra: String = "",
    val extra2: String = "",
    val size: Long = 0,
    val error: String = "",
    val group: Int = 0
)

interface OpJournal {
    fun startOp(record: OpRecord, items: List<OpItemRecord>)
    fun addItems(opId: String, items: List<OpItemRecord>)
    fun updateItem(
        opId: String,
        index: Int,
        state: ItemState,
        extra: String = "",
        error: String = "",
        dst: String = ""
    )
    fun finishOp(opId: String, state: OpState, ok: Int, failed: Int, skipped: Int, message: String = "")
    fun ops(): List<OpRecord>
    fun op(id: String): OpRecord?
    fun items(opId: String): List<OpItemRecord>

    /**
     * True when any item of the operation references [path] (or a directory
     * containing it). Default loads items; [FileOpJournal] overrides it with
     * a streaming scan so callers can cheaply refuse writes to in-flight files.
     */
    fun touches(opId: String, path: String): Boolean =
        items(opId).any {
            // Empty src/dst (e.g. TREE_DELETE items) must never match every path.
            (it.src.isNotEmpty() && (it.src == path || path.startsWith(it.src + "/"))) ||
                (it.dst.isNotEmpty() && (it.dst == path || path.startsWith(it.dst + "/")))
        }

    /**
     * Like [touches] but also true when an item's src/dst lies INSIDE [path]
     * (i.e. [path] is an ancestor directory of in-flight work). Used to refuse
     * deleting or renaming a parent folder of a file an operation is using.
     */
    fun overlaps(opId: String, path: String): Boolean {
        if (path.isEmpty()) return false
        val ancestorPrefix = path.trimEnd('/') + "/"
        return items(opId).any {
            (it.src.isNotEmpty() &&
                (it.src == path || path.startsWith(it.src + "/") || it.src.startsWith(ancestorPrefix))) ||
                (it.dst.isNotEmpty() &&
                    (it.dst == path || path.startsWith(it.dst + "/") || it.dst.startsWith(ancestorPrefix)))
        }
    }
    fun remove(opId: String)
    fun prune(keep: Int = 20, protectIds: Set<String> = emptySet())
}

internal object Tsv {
    fun encode(value: String): String {
        val sb = StringBuilder(value.length)
        for (c in value) when {
            c == '\\' -> sb.append("\\\\")
            c == '\t' -> sb.append("\\t")
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c.code < 0x20 || c.code == 0x7F ->
                sb.append("\\u").append(String.format("%04x", c.code))
            else -> sb.append(c)
        }
        return sb.toString()
    }

    fun decode(value: String): String {
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                when (value[i + 1]) {
                    '\\' -> out.append('\\')
                    't' -> out.append('\t')
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    'u' -> if (i + 5 < value.length) {
                        val hex = value.substring(i + 2, i + 6)
                        val code = hex.toIntOrNull(16)
                        if (code != null) {
                            out.append(code.toChar())
                            i += 6
                            continue
                        } else {
                            out.append(c).append(value[i + 1])
                        }
                    } else {
                        out.append(c).append(value[i + 1])
                    }
                    else -> out.append(c).append(value[i + 1])
                }
                i += 2
            } else {
                out.append(c); i++
            }
        }
        return out.toString()
    }
}

class FileOpJournal(
    private val dir: Path,
    /** Receives "durability not guaranteed" reports when an fsync fails. */
    private val onDurabilityWarning: ((String) -> Unit)? = null
) : OpJournal {
    private val lock = Any()

    private val fsyncWarning = AtomicIO.FsyncWarning { what, error ->
        onDurabilityWarning?.invoke(
            "journal $what: fsync failed (${error.javaClass.simpleName}) — durability not guaranteed"
        )
    }

    private val itemIndex = HashMap<String, HashMap<Int, OpItemRecord>>()
    private val opStateCache = HashMap<String, OpState>()

    private val appendBuf = StringBuilder()
    private var dirtyBytes = 0

    init {
        Files.createDirectories(dir)
    }

    private fun file(opId: String): Path {
        require(opId.isNotEmpty() && opId.all { it.isLetterOrDigit() || it == '-' }) { "bad op id" }
        return dir.resolve("op-$opId.log")
    }

    override fun startOp(record: OpRecord, items: List<OpItemRecord>): Unit = synchronized(lock) {
        val f = file(record.id)
        require(record.state == OpState.RUNNING) { "new operation must start in RUNNING state" }
        require(items.all { it.opId == record.id }) { "operation item id does not match record id" }
        require(items.map { it.index }.toSet().size == items.size) { "duplicate operation item index" }
        if (Files.exists(f)) throw java.nio.file.FileAlreadyExistsException(f.toString())

        val tmp = dir.resolve(".fm-journal-${UUID.randomUUID()}.tmp")
        try {
            java.nio.channels.FileChannel.open(
                tmp, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE
            ).use { channel ->
                val out = OutputStreamWriter(Channels.newOutputStream(channel), StandardCharsets.UTF_8)
                val head = listOf(
                    "V1", Tsv.encode(record.id), record.kind.name, OpState.RUNNING.name,
                    record.createdAt.toString(), Tsv.encode(record.targetDir), Tsv.encode(record.sources.joinToString("\u0001")),
                    record.totalBytes.toString(), record.conflictPolicy
                ).joinToString("\t")
                out.write(head); out.write('\n'.code)
                items.forEach { out.write(itemLine(it)); out.write('\n'.code) }
                out.flush()
                channel.force(true)
            }
            Files.move(tmp, f)
            AtomicIO.fsyncDirectory(dir, fsyncWarning)
        } catch (t: Throwable) {
            runCatching { Files.deleteIfExists(tmp) }
            throw t
        }
        itemIndex[record.id] = HashMap<Int, OpItemRecord>(items.size * 2).apply {
            items.forEach { put(it.index, it) }
        }
        opStateCache[record.id] = OpState.RUNNING
    }

    override fun addItems(opId: String, items: List<OpItemRecord>): Unit = synchronized(lock) {
        if (items.isEmpty()) return
        val f = file(opId)
        if (!Files.exists(f)) throw IOException("operation journal does not exist: $opId")
        require(items.all { it.opId == opId }) { "operation item id does not match journal id" }
        require(items.map { it.index }.toSet().size == items.size) { "duplicate item index in append" }
        val state = opStateOf(opId, f)
        require(state == OpState.RUNNING || state == OpState.INTERRUPTED) { "cannot append items to a finished operation" }
        val idx = itemIndex.getOrPut(opId) { loadItems(opId, f) }
        require(items.none { it.index in idx }) { "operation item index already exists" }

        appendDurably(f, items.joinToString("") { itemLine(it) + "\n" })
        items.forEach { idx[it.index] = it }
    }

    private fun opStateOf(opId: String, f: Path): OpState {
        opStateCache[opId]?.let { return it }
        val state = scanRecord(f)?.state ?: OpState.RUNNING
        opStateCache[opId] = state
        return state
    }

    private fun loadItems(opId: String, f: Path): HashMap<Int, OpItemRecord> {
        val parsed = parse(f).second.associateByTo(HashMap()) { it.index }
        return if (parsed.isEmpty()) HashMap() else parsed
    }

    private fun appendDurably(f: Path, text: String, force: Boolean = true) {
        if (f != appendTarget) flushPending()
        appendTarget = f
        appendBuf.append(text)
        dirtyBytes += text.length
        if (force || dirtyBytes >= BATCH_BYTES || System.currentTimeMillis() - lastSync >= BATCH_MS) {
            flushPending(fsync = force)
        }
    }

    private fun flushPending(fsync: Boolean = false) {
        val f = appendTarget ?: return
        if (appendBuf.isEmpty()) return
        try {
            FileChannel.open(
                f, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND
            ).use { ch ->
                var payload = appendBuf.toString()
                val needsEol = ch.size() > 0 && verifiedEolTarget != f &&
                    lastByteOf(f) != '\n'.code.toByte()
                if (needsEol) {
                    payload = "\n" + payload
                }
                verifiedEolTarget = f
                val buf = java.nio.ByteBuffer.wrap(payload.toByteArray(StandardCharsets.UTF_8))
                while (buf.hasRemaining()) ch.write(buf)
                if (fsync) ch.force(false)
            }
        } finally {
            // REV-M3a: clear the buffer even when the write failed, otherwise
            // one IOException poisons every later append (including those of
            // other opIds) for the rest of the process lifetime. The failed
            // lines are lost either way; losing ONLY them is strictly better.
            appendBuf.setLength(0)
            dirtyBytes = 0
            lastSync = System.currentTimeMillis()
        }
    }

    private fun lastByteOf(f: Path): Byte {
        FileChannel.open(f, StandardOpenOption.READ).use { ch ->
            val last = java.nio.ByteBuffer.allocate(1)
            ch.read(last, ch.size() - 1)
            return last.get(0)
        }
    }

    private var appendTarget: Path? = null
    private var verifiedEolTarget: Path? = null
    private var lastSync = System.currentTimeMillis()

    private companion object {
        const val BATCH_BYTES = 64 * 1024
        const val BATCH_MS = 200L
    }

    @Volatile
    var corruptLineCount: Int = 0
        private set

    private fun itemLine(it: OpItemRecord): String = listOf(
        "I", it.index.toString(), it.group.toString(), it.itemKind.name, it.state.name,
        Tsv.encode(it.src), Tsv.encode(it.dst), Tsv.encode(it.extra), Tsv.encode(it.extra2),
        it.size.toString(), Tsv.encode(it.error)
    ).joinToString("\t")

    override fun updateItem(opId: String, index: Int, state: ItemState, extra: String, error: String, dst: String): Unit = synchronized(lock) {
        val f = file(opId)
        if (!Files.exists(f)) {
            itemIndex.remove(opId)
            opStateCache.remove(opId)
            return
        }
        val opState = opStateOf(opId, f)
        if (opState != OpState.RUNNING && opState != OpState.INTERRUPTED) {
            return
        }
        val idx = itemIndex.getOrPut(opId) { loadItems(opId, f) }
        val current = idx[index] ?: return
        val updated = current.copy(
            state = state,
            dst = dst.ifEmpty { current.dst },
            extra = extra.ifEmpty { current.extra },
            error = error.ifEmpty { current.error }
        )
        val terminal = state == ItemState.DONE || state == ItemState.FAILED || state == ItemState.SKIPPED
        appendDurably(f, itemLine(updated) + "\n", force = terminal)
        // RUNNING marks a physical move in progress; it must reach the OS before the
        // move so crash recovery can detect an already-completed move.
        if (state == ItemState.RUNNING) flushPending()
        idx[index] = updated
    }

    override fun finishOp(opId: String, state: OpState, ok: Int, failed: Int, skipped: Int, message: String): Unit = synchronized(lock) {
        val f = file(opId)
        if (!Files.exists(f)) return
        // Terminal states are final: a late duplicate, or an INTERRUPTED
        // rewrite after the op already FINISHED/FAILED/CANCELLED, is skipped
        // (an orchestrator catch block repeating a completed op must never
        // rewrite its outcome). Only a non-terminal provisional state
        // (INTERRUPTED) may be re-finalized once as CANCELLED/FAILED.
        // REV-M3b: cold opStateCache (process restart) must load the on-disk
        // state first, or the guard cannot see the terminal F line and appends
        // a duplicate.
        val prior = opStateOf(opId, f)
        if (prior == state || isFinalTerminal(prior)) return
        val line = listOf("F", state.name, System.currentTimeMillis().toString(), ok.toString(), failed.toString(), skipped.toString(), Tsv.encode(message)).joinToString("\t")
        appendDurably(f, line + "\n")
        itemIndex.remove(opId)
        opStateCache[opId] = state
    }

    private fun isFinalTerminal(state: OpState): Boolean =
        state == OpState.FINISHED || state == OpState.FAILED || state == OpState.CANCELLED

    override fun ops(): List<OpRecord> = synchronized(lock) {
        if (!Files.isDirectory(dir)) return emptyList()
        Files.newDirectoryStream(dir, "op-*.log").use { stream ->
            stream.mapNotNull { f -> runCatching { scanRecord(f) }.getOrNull() }
                .sortedByDescending { it.createdAt }
        }
    }

    override fun op(id: String): OpRecord? = synchronized(lock) {
        val f = file(id)
        if (Files.exists(f)) scanRecord(f) else null
    }

    /**
     * Header-only record read for listing and single-op lookups: reads the
     * file line by line but parses only `V1`/`F` lines and never decodes
     * item lines, so a 100k-item journal costs a linear scan instead of a
     * full parse under the lock. Item data stays available via [items] and
     * [parse] (which the itemIndex cache reuses). On-disk format unchanged:
     * old journals load exactly as before.
     */
    private fun scanRecord(f: Path): OpRecord? {
        flushPending()
        if (!Files.exists(f)) return null
        var record: OpRecord? = null
        Files.newBufferedReader(f, StandardCharsets.UTF_8).use { reader ->
            while (true) {
                val raw = reader.readLine() ?: break
                val parsed = when {
                    raw.startsWith("V1\t") -> scanHeader(raw)
                    raw.startsWith("F\t") -> scanTerminal(record, raw)
                    else -> record
                }
                if (parsed != null) record = parsed
            }
        }
        return record
    }

    private fun scanHeader(raw: String): OpRecord? = runCatching {
        val cols = raw.split('\t')
        OpRecord(
            id = Tsv.decode(cols[1]),
            kind = OpKind.valueOf(cols[2]),
            state = OpState.valueOf(cols[3]),
            sources = Tsv.decode(cols.getOrElse(6) { "" }).split('\u0001').filter { it.isNotEmpty() },
            targetDir = Tsv.decode(cols.getOrElse(5) { "" }),
            createdAt = cols.getOrElse(4) { "0" }.toLong(),
            totalBytes = cols.getOrElse(7) { "0" }.toLongOrNull() ?: 0,
            conflictPolicy = cols.getOrElse(8) { "" }
        )
    }.getOrNull()

    private fun scanTerminal(record: OpRecord?, raw: String): OpRecord? = runCatching {
        val cols = raw.split('\t')
        record?.copy(
            state = OpState.valueOf(cols[1]),
            finishedAt = cols.getOrElse(2) { "0" }.toLongOrNull() ?: 0,
            ok = cols.getOrElse(3) { "0" }.toIntOrNull() ?: 0,
            failed = cols.getOrElse(4) { "0" }.toIntOrNull() ?: 0,
            skipped = cols.getOrElse(5) { "0" }.toIntOrNull() ?: 0,
            message = Tsv.decode(cols.getOrElse(6) { "" })
        )
    }.getOrNull()

    override fun items(opId: String): List<OpItemRecord> = synchronized(lock) {
        val f = file(opId)
        if (!Files.exists(f)) return emptyList()
        val idx = itemIndex.getOrPut(opId) { loadItems(opId, f) }
        idx.keys.sorted().map { idx.getValue(it) }
    }

    override fun touches(opId: String, path: String): Boolean = synchronized(lock) { scanTouches(opId, path) }

    override fun overlaps(opId: String, path: String): Boolean = synchronized(lock) {
        if (path.isEmpty()) return@synchronized false
        val f = file(opId)
        if (!Files.exists(f)) return@synchronized false
        val dirPrefix = path.trimEnd('/') + "/"
        anyItemLine(f) { cols ->
            itemLineTouches(cols, path) ||
                Tsv.decode(cols[5]).let { it.isNotEmpty() && it.startsWith(dirPrefix) } ||
                Tsv.decode(cols[6]).let { it.isNotEmpty() && it.startsWith(dirPrefix) }
        }
    }

    private fun scanTouches(opId: String, path: String): Boolean {
        val f = file(opId)
        if (!Files.exists(f)) return false
        return anyItemLineTouches(f, path)
    }

    private fun anyItemLineTouches(f: Path, path: String): Boolean =
        anyItemLine(f) { cols -> itemLineTouches(cols, path) }

    private fun anyItemLine(f: Path, match: (List<String>) -> Boolean): Boolean {
        flushPending()
        Files.newBufferedReader(f, StandardCharsets.UTF_8).use { reader ->
            while (true) {
                val raw = reader.readLine() ?: return false
                if (!raw.startsWith("I\t")) continue
                val cols = raw.split('\t')
                if (cols.size >= 8 && match(cols)) return true
            }
        }
    }

    private fun itemLineTouches(cols: List<String>, path: String): Boolean {
        if (cols.size < 8) return false
        val src = Tsv.decode(cols[5])
        val dst = Tsv.decode(cols[6])
        return (src.isNotEmpty() && (path == src || path.startsWith(src + "/"))) ||
            (dst.isNotEmpty() && (path == dst || path.startsWith(dst + "/")))
    }

    override fun remove(opId: String): Unit = synchronized(lock) {
        flushPending()
        itemIndex.remove(opId)
        opStateCache.remove(opId)
        Files.deleteIfExists(file(opId))
    }

    override fun prune(keep: Int, protectIds: Set<String>): Unit = synchronized(lock) {
        val finished = ops()
            .filter { it.state != OpState.RUNNING && it.state != OpState.INTERRUPTED }
            .sortedByDescending { if (it.finishedAt != 0L) it.finishedAt else it.createdAt }
        finished.drop(keep).filterNot { it.id in protectIds }.forEach { remove(it.id) }
    }

    private fun parse(f: Path): Pair<OpRecord?, List<OpItemRecord>> {
        flushPending()
        if (!Files.exists(f)) return null to emptyList()
        var record: OpRecord? = null
        val items = HashMap<Int, OpItemRecord>()
        var opId = ""
        Files.newBufferedReader(f, StandardCharsets.UTF_8).useLines { lines ->
            for (raw in lines) {
                if (raw.isEmpty()) continue
                val cols = raw.split('\t')
                try {
                    when (cols.getOrNull(0)) {
                        "V1" -> {
                            opId = Tsv.decode(cols[1])
                            record = OpRecord(
                                id = opId,
                                kind = OpKind.valueOf(cols[2]),
                                state = OpState.valueOf(cols[3]),
                                sources = Tsv.decode(cols.getOrElse(6) { "" }).split('\u0001').filter { it.isNotEmpty() },
                                targetDir = Tsv.decode(cols.getOrElse(5) { "" }),
                                createdAt = cols.getOrElse(4) { "0" }.toLong(),
                                totalBytes = cols.getOrElse(7) { "0" }.toLongOrNull() ?: 0,
                                conflictPolicy = cols.getOrElse(8) { "" }
                            )
                        }
                        "I" -> {
                            val idx = cols[1].toInt()
                            val state = try {
                                ItemState.valueOf(cols[4])
                            } catch (e: IllegalArgumentException) {
                                throw IOException("corrupt item state: ${cols[4]}")
                            }
                            items[idx] = OpItemRecord(
                                opId = opId,
                                index = idx,
                                group = cols.getOrElse(2) { "0" }.toIntOrNull() ?: 0,
                                itemKind = opItemKindOf(cols[3]),
                                state = state,
                                src = Tsv.decode(cols.getOrElse(5) { "" }),
                                dst = Tsv.decode(cols.getOrElse(6) { "" }),
                                extra = Tsv.decode(cols.getOrElse(7) { "" }),
                                extra2 = Tsv.decode(cols.getOrElse(8) { "" }),
                                size = cols.getOrElse(9) { "0" }.toLongOrNull() ?: 0,
                                error = Tsv.decode(cols.getOrElse(10) { "" })
                            )
                        }
                        "F" -> {
                            record = record?.copy(
                                state = OpState.valueOf(cols[1]),
                                finishedAt = cols.getOrElse(2) { "0" }.toLongOrNull() ?: 0,
                                ok = cols.getOrElse(3) { "0" }.toIntOrNull() ?: 0,
                                failed = cols.getOrElse(4) { "0" }.toIntOrNull() ?: 0,
                                skipped = cols.getOrElse(5) { "0" }.toIntOrNull() ?: 0,
                                message = Tsv.decode(cols.getOrElse(6) { "" })
                            )
                        }
                    }
                } catch (e: Exception) {
                    corruptLineCount++
                }
            }
        }
        return record to items.keys.sorted().map { items.getValue(it) }
    }

    private fun opItemKindOf(name: String): OpItemKind =
        runCatching { OpItemKind.valueOf(name) }.getOrDefault(OpItemKind.FILE)
}

class JournalRenameAdapter(
    private val journal: OpJournal,
    private val opId: String,
    private val steps: List<RenameStep>
) : RenameJournal {

    // Steps are fixed at construction; index them once instead of scanning per record().
    private val stepIndex: Map<Pair<Path, Path>, Int> =
        steps.mapIndexed { i, s -> (s.from to s.to) to i }.toMap()

    fun begin() {
        journal.startOp(
            OpRecord(opId, OpKind.RENAME, OpState.RUNNING, emptyList(), "", System.currentTimeMillis()),
            steps.mapIndexed { i, s ->
                OpItemRecord(
                    opId = opId, index = i, group = i,
                    itemKind = OpItemKind.FILE, state = ItemState.PENDING,
                    src = s.from.toString(), dst = s.to.toString(), extra = s.temp.toString()
                )
            }
        )
    }

    override fun record(phase: RenamePhase, step: RenameStep) {
        val index = stepIndex[step.from to step.to] ?: return
        when (phase) {
            RenamePhase.TO_TEMP -> journal.updateItem(opId, index, ItemState.RUNNING)
            RenamePhase.TO_FINAL -> journal.updateItem(opId, index, ItemState.DONE)
        }
    }
}
