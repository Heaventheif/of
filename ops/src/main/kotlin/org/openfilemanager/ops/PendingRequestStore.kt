package org.openfilemanager.ops
import java.nio.file.Paths
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID

data class StoredOpRequest(
    val kind: String,
    val paths: List<String>,
    val target: String?,
    val extra: String? = null,
    val selected: List<String>? = null
)

data class StoredPlaylist(val kind: String, val items: List<String>, val index: Int)

class RecoveryScan(
    val recovered: List<Pair<String, StoredOpRequest>>,
    val discarded: List<String>,
    val suspects: List<String>
)

object PendingRequestStore {
    const val KIND_COPY = "COPY"
    const val KIND_MOVE = "MOVE"
    const val KIND_DELETE = "DELETE"

    const val KIND_VIEWER_IMAGES = "VIEWER_IMAGES"

    const val KIND_PLAYER_URIS = "PLAYER_URIS"

    const val KIND_COMPRESS = "COMPRESS"

    const val KIND_EXTRACT = "EXTRACT"

    private const val DIR_NAME = "pending-ops"

    private const val ACTIVE_DIR = "active-ops"

    private const val PENDING_BACKUP_DIR = "pending-backup"
    private const val MAX_STORED_ITEMS = 100_000
    private const val MAX_STORED_FILE_BYTES = 64L * 1024 * 1024
    private val SAFE_TOKEN = Regex("^[A-Za-z0-9-]{1,64}$")

    private fun validToken(value: String): Boolean = SAFE_TOKEN.matches(value)

    private fun modifiedUtfBytes(value: String): Long {
        var bytes = 0L
        for (ch in value) {
            bytes += when (ch.code) {
                in 0x0001..0x007F -> 1L
                in 0x0000..0x07FF -> 2L
                else -> 3L
            }
            if (bytes > 65_535L) throw IllegalArgumentException("stored string exceeds writeUTF limit")
        }
        return bytes + 2L
    }

    private fun requirePayloadWithinLimit(strings: Iterable<String>, fixedBytes: Long) {
        var total = fixedBytes
        for (value in strings) {
            total += modifiedUtfBytes(value)
            require(total <= MAX_STORED_FILE_BYTES) { "stored request exceeds size limit" }
        }
    }

    private fun atomicPrivateWrite(destination: File, write: (DataOutputStream) -> Unit) {
        val parent = destination.parentFile ?: throw java.io.IOException("missing private store parent")
        if (!parent.isDirectory && !parent.mkdirs()) throw java.io.IOException("cannot create private store directory")
        val temp = File(parent, ".tmp-${destination.name}-${UUID.randomUUID()}")
        try {
            FileOutputStream(temp).use { raw ->
                val out = DataOutputStream(BufferedOutputStream(raw))
                write(out)
                out.flush()
                raw.fd.sync()
            }
            try {
                java.nio.file.Files.move(
                    temp.toPath(), destination.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                java.nio.file.Files.move(
                    temp.toPath(), destination.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
            }
            runCatching {
                java.nio.channels.FileChannel.open(parent.toPath(), java.nio.file.StandardOpenOption.READ).use { it.force(true) }
            }
        } catch (t: Throwable) {
            runCatching { temp.delete() }
            throw t
        }
    }

    fun write(
        root: File,
        kind: String,
        paths: List<String>,
        target: String?,
        extra: String? = null,
        selected: List<String>? = null
    ): String {
        require(paths.size in 1..MAX_STORED_ITEMS) { "invalid stored request item count" }
        require(selected == null || selected.size <= MAX_STORED_ITEMS) { "too many selected archive entries" }
        requirePayloadWithinLimit(
            sequenceOf(kind).plus(paths.asSequence()).plus(sequenceOf(target ?: "", extra ?: ""))
                .plus(selected.orEmpty().asSequence()).asIterable(),
            fixedBytes = 8L
        )
        val dir = File(root, DIR_NAME)
        val token = UUID.randomUUID().toString()
        atomicPrivateWrite(File(dir, token)) { out ->
            out.writeUTF(kind)
            out.writeInt(paths.size)
            for (path in paths) out.writeUTF(path)
            out.writeUTF(target ?: "")
            out.writeUTF(extra ?: "")
            if (selected == null) {
                out.writeInt(-1)
            } else {
                out.writeInt(selected.size)
                for (name in selected) out.writeUTF(name)
            }
        }
        return token
    }

    fun writeViewerPlaylist(root: File, kind: String, items: List<String>, index: Int): String {
        require(kind == KIND_VIEWER_IMAGES || kind == KIND_PLAYER_URIS) { "unsupported playlist kind" }
        require(items.isNotEmpty() && items.size <= MAX_STORED_ITEMS && index in items.indices) { "invalid playlist bounds" }
        requirePayloadWithinLimit(sequenceOf(kind).plus(items.asSequence()).asIterable(), fixedBytes = 8L)
        val dir = File(root, DIR_NAME)
        val token = UUID.randomUUID().toString()
        atomicPrivateWrite(File(dir, token)) { out ->
            out.writeUTF(kind)
            out.writeInt(items.size)
            for (item in items) out.writeUTF(item)
            out.writeInt(index)
        }
        return token
    }

    fun consumeViewerPlaylist(root: File, token: String): StoredPlaylist? {
        val playlist = peekViewerPlaylist(root, token)
        deleteViewerPlaylist(root, token)
        return playlist
    }

    fun peekViewerPlaylist(root: File, token: String): StoredPlaylist? {
        if (!validToken(token)) return null
        val file = File(File(root, DIR_NAME), token)
        if (!file.isFile || file.length() > MAX_STORED_FILE_BYTES) return null
        val playlist = runCatching {
            DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
                val kind = input.readUTF()
                if (kind != KIND_VIEWER_IMAGES && kind != KIND_PLAYER_URIS) return null
                val count = input.readInt()
                if (count !in 1..MAX_STORED_ITEMS) return null
                val items = ArrayList<String>(count)
                repeat(count) { items += input.readUTF() }
                val index = input.readInt()
                if (index !in items.indices || input.read() != -1) return null
                StoredPlaylist(kind, items, index)
            }
        }.getOrNull()
        return playlist
    }

    fun deleteViewerPlaylist(root: File, token: String) {
        if (!validToken(token)) return
        runCatching { File(File(root, DIR_NAME), token).delete() }
    }

    fun consume(root: File, token: String): StoredOpRequest? {
        if (!validToken(token)) return null
        val file = File(File(root, DIR_NAME), token)
        if (!file.isFile) return null
        if (file.length() > MAX_STORED_FILE_BYTES) {
            file.delete()
            return null
        }
        val request = readStored(file)
        file.delete()
        return request
    }

    private fun readStored(file: File): StoredOpRequest? {
        if (!file.isFile || file.length() > MAX_STORED_FILE_BYTES) return null
        return runCatching {
            DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
                val kind = input.readUTF()
                val count = input.readInt()
                if (count !in 1..MAX_STORED_ITEMS) return null
                val paths = ArrayList<String>(count)
                repeat(count) { paths += input.readUTF() }
                val target = input.readUTF().ifEmpty { null }
                val extra = input.readUTF().ifEmpty { null }
                val selectedCount = input.readInt()
                val selected = when {
                    selectedCount == -1 -> null
                    selectedCount in 0..MAX_STORED_ITEMS -> ArrayList<String>(selectedCount).apply {
                        repeat(selectedCount) { add(input.readUTF()) }
                    }
                    else -> return null
                }
                if (input.read() != -1) return null
                StoredOpRequest(kind, paths, target, extra, selected)
            }
        }.getOrNull()?.let(::normalizedOrNull)
    }

    /**
     * Moves a fresh pending-ops/ token into pending-backup/ keyed by [opId]
     * WITHOUT reading it. The service calls this atomically at enqueue time,
     * BEFORE buffering the intent, so a service instance that dies with the
     * intent still queued leaves a recoverable (or cleanly discardable)
     * record instead of a stranded pending-ops/ token. Best-effort and
     * blocking (file IO): callers on Main must invoke it off the main
     * thread; on any failure the token stays in pending-ops/ and the decode
     * path's [holdAndRead] retries the move, preserving the old behavior.
     */
    fun hold(root: File, token: String, opId: String) {
        if (!validToken(token) || !validToken(opId)) return
        val src = File(File(root, DIR_NAME), token)
        if (!src.isFile) return
        val dstDir = File(root, PENDING_BACKUP_DIR)
        if (!dstDir.isDirectory && !dstDir.mkdirs()) return
        val dst = File(dstDir, opId)
        if (dst.isFile) {
            // This opId already holds a request; the held copy is authoritative.
            runCatching { src.delete() }
            return
        }
        runCatching {
            try {
                java.nio.file.Files.move(src.toPath(), dst.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                java.nio.file.Files.move(src.toPath(), dst.toPath())
            }
        }
    }

    fun holdAndRead(root: File, token: String, opId: String): StoredOpRequest? {
        if (!validToken(token) || !validToken(opId)) return null
        val src = File(File(root, DIR_NAME), token)
        val dst = File(File(root, PENDING_BACKUP_DIR), opId)
        if (src.isFile) {
            if (src.length() > MAX_STORED_FILE_BYTES) {
                src.delete()
                return null
            }
            val dstDir = dst.parentFile ?: return null
            if (!dstDir.isDirectory && !dstDir.mkdirs()) return null
            val moved = runCatching {
                try {
                    java.nio.file.Files.move(src.toPath(), dst.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                    java.nio.file.Files.move(src.toPath(), dst.toPath())
                }
                true
            }.getOrDefault(false)
            if (!moved && !dst.isFile) return readStored(src)
        }
        return readStored(dst)
    }

    private fun normalizedOrNull(request: StoredOpRequest): StoredOpRequest? {
        if (request.kind !in setOf(KIND_COPY, KIND_MOVE, KIND_DELETE, KIND_COMPRESS, KIND_EXTRACT)) return null
        if (request.paths.isEmpty() || request.paths.size > MAX_STORED_ITEMS) return null
        if (request.selected != null && request.selected.size > MAX_STORED_ITEMS) return null
        if (request.kind != KIND_DELETE && request.target.isNullOrBlank()) return null
        if (request.kind == KIND_DELETE && request.target != null) return null
        if (request.kind == KIND_COMPRESS && request.extra.isNullOrBlank()) return null
        fun norm(raw: String): String? = runCatching {
            val path = Paths.get(raw)
            if (!path.isAbsolute) null else path.normalize().toString()
        }.getOrNull()
        val paths = request.paths.map { norm(it) ?: return null }
        val target = request.target?.let { norm(it) ?: return null }
        return request.copy(paths = paths, target = target)
    }

    fun remove(root: File, token: String) {
        if (!validToken(token)) return
        runCatching { File(File(root, DIR_NAME), token).delete() }
    }

    fun purgeOlderThan(root: File, maxAgeMs: Long): Int {
        val dir = File(root, DIR_NAME)
        if (!dir.exists()) return 0
        if (!dir.isDirectory) return 1
        val deadline = System.currentTimeMillis() - maxAgeMs
        var failures = 0
        try {
            java.nio.file.Files.newDirectoryStream(dir.toPath()).use { stream ->
                for (path in stream) {
                    val file = path.toFile()
                    if (file.isFile && file.lastModified() < deadline) {
                        if (!file.delete()) failures++
                    }
                }
            }
        } catch (_: java.io.IOException) {
            return 1
        }
        return failures
    }

    fun markActive(root: File, opId: String) {
        require(validToken(opId)) { "invalid operation id" }
        val dir = File(root, ACTIVE_DIR)
        atomicPrivateWrite(File(dir, opId)) { out -> out.writeUTF(System.currentTimeMillis().toString()) }
    }

    fun recoverActive(
        root: File,
        journal: org.openfilemanager.core.OpJournal,
        staleMs: Long
    ): RecoveryScan {
        val activeDir = File(root, ACTIVE_DIR)
        val backupDir = File(root, PENDING_BACKUP_DIR)
        val deadline = System.currentTimeMillis() - staleMs
        val recovered = ArrayList<Pair<String, StoredOpRequest>>()
        val discarded = ArrayList<String>()
        val suspects = ArrayList<String>()
        val markerNames = listNames(activeDir)
        val backupNames = listNames(backupDir)
        val candidates = LinkedHashSet<String>().apply { addAll(markerNames); addAll(backupNames) }
        for (name in candidates) {
            val opId = name
            if (!validToken(opId)) {
                runCatching { File(activeDir, name).delete() }
                runCatching { File(File(root, PENDING_BACKUP_DIR), name).delete() }
                discarded += name
                continue
            }
            val marker = File(activeDir, opId)
            val backup = File(File(root, PENDING_BACKUP_DIR), opId)
            val newest = maxOf(
                if (marker.isFile) marker.lastModified() else Long.MIN_VALUE,
                if (backup.isFile) backup.lastModified() else Long.MIN_VALUE
            )
            if (newest == Long.MIN_VALUE) continue
            if (newest < deadline) {
                runCatching { marker.delete() }
                removePending(root, opId)
                discarded += opId
                continue
            }
            val record = try {
                journal.op(opId)
            } catch (e: java.io.IOException) {
                suspects += opId
                continue
            }
            val state = record?.state
            when (state) {
                org.openfilemanager.core.OpState.FINISHED,
                org.openfilemanager.core.OpState.FAILED,
                org.openfilemanager.core.OpState.CANCELLED,
                org.openfilemanager.core.OpState.RUNNING,
                org.openfilemanager.core.OpState.INTERRUPTED -> {
                    runCatching { marker.delete() }
                    removePending(root, opId)
                }
                null -> {
                    val pending = peek(root, opId)
                    if (pending == null) {
                        runCatching { marker.delete() }
                        removePending(root, opId)
                        discarded += opId
                    } else {
                        recovered += opId to pending
                    }
                }
            }
        }
        return RecoveryScan(recovered, discarded, suspects)
    }

    private fun listNames(dir: File): Set<String> = try {
        java.nio.file.Files.newDirectoryStream(dir.toPath()).use { stream ->
            stream.map { it.fileName.toString() }.toSet()
        }
    } catch (_: java.nio.file.NoSuchFileException) {
        emptySet()
    }

    private fun peek(root: File, opId: String): StoredOpRequest? {
        if (!validToken(opId)) return null
        return readStored(File(File(root, PENDING_BACKUP_DIR), opId))
    }

    fun clearActive(root: File, opId: String) {
        if (!validToken(opId)) return
        runCatching { File(File(root, ACTIVE_DIR), opId).delete() }
    }

    fun removePending(root: File, opId: String) {
        if (!validToken(opId)) return
        runCatching { File(File(root, PENDING_BACKUP_DIR), opId).delete() }
    }
}
