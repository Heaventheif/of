package org.openfilemanager.app.ui.feature.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.openfilemanager.app.ui.common.UiEvent
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.UUID

class QueuedEvent(val id: String, val event: UiEvent)

internal class ImportantEventQueue(
    private val file: File? = null,
    private val capacity: Int = 16,
    private val onFailure: (Throwable) -> Unit = {}
) {
    private val _events = MutableStateFlow<List<QueuedEvent>>(emptyList())
    val events: StateFlow<List<QueuedEvent>> = _events.asStateFlow()
    private val processedThisSession = HashSet<String>()

    init {
        require(capacity > 0)
        synchronized(this) { reloadWindowLocked() }
    }

    fun add(event: UiEvent, onOverflow: (Int) -> Unit = {}): Boolean = synchronized(this) {
        val queued = QueuedEvent(UUID.randomUUID().toString(), event)
        val target = file
        if (target == null) {
            if (_events.value.size >= capacity) {
                onOverflow(1)
                return false
            }
            _events.value = _events.value + queued
            return true
        }
        val encoded = encode(queued) ?: run {
            if (_events.value.size >= capacity) {
                onOverflow(1)
                return false
            }
            _events.value = _events.value + queued
            return true
        }
        try {
            val parent = target.parentFile ?: throw IOException("event queue has no parent directory")
            if (!parent.isDirectory && !parent.mkdirs()) throw IOException("cannot create event queue directory")
            FileOutputStream(target, true).use { stream ->
                stream.write((encoded + "\n").toByteArray(StandardCharsets.UTF_8))
                stream.fd.sync()
            }
            if (_events.value.size < capacity) _events.value = _events.value + queued
            true
        } catch (e: IOException) {
            onFailure(e)
            false
        } catch (e: SecurityException) {
            onFailure(IOException("permission denied writing important event queue", e))
            false
        }
    }

    fun acknowledge(id: String): Boolean = synchronized(this) {
        val current = _events.value
        val queued = current.firstOrNull { it.id == id } ?: return false
        val target = file
        if (target == null || encode(queued) == null) {
            _events.value = current.filterNot { it.id == id }
            return true
        }
        if (!rewriteWithout(target, id)) {
            onFailure(IOException("could not durably acknowledge important event $id"))
            processedThisSession.add(id)
            _events.value = current.filterNot { it.id == id }
            return false
        }
        reloadWindowLocked()
        true
    }

    fun dropped(): Int = 0

    fun size(): Int = synchronized(this) { _events.value.size }

    private fun reloadWindowLocked() {
        val target = file
        if (target == null || !target.isFile) {
            _events.value = emptyList()
            return
        }
        val page = ArrayList<QueuedEvent>(capacity)
        try {
            BufferedReader(InputStreamReader(FileInputStream(target), StandardCharsets.UTF_8)).use { reader ->
                while (page.size < capacity) {
                    val line = reader.readLine() ?: break
                    val decoded = decode(line) ?: throw IOException("corrupt important event record")
                    if (decoded.id !in processedThisSession) page.add(decoded)
                }
            }
            _events.value = page
        } catch (e: IOException) {
            onFailure(e)
        } catch (e: SecurityException) {
            onFailure(IOException("permission denied reading important event queue", e))
        }
    }

    private fun rewriteWithout(target: File, id: String): Boolean {
        val parent = target.parentFile ?: return false
        val tmp = File(parent, ".${target.name}.${UUID.randomUUID()}.tmp")
        var found = false
        return try {
            FileOutputStream(tmp).use { output ->
                if (target.isFile) {
                    BufferedReader(InputStreamReader(FileInputStream(target), StandardCharsets.UTF_8)).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            val queued = decode(line) ?: throw IOException("corrupt important event record")
                            if (queued.id == id) found = true else {
                                output.write((line + "\n").toByteArray(StandardCharsets.UTF_8))
                            }
                        }
                    }
                }
                output.fd.sync()
            }
            if (!found) {
                Files.deleteIfExists(tmp.toPath())
                return false
            }
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            runCatching {
                java.nio.channels.FileChannel.open(parent.toPath(), java.nio.file.StandardOpenOption.READ).use { it.force(true) }
            }
            true
        } catch (_: Exception) {
            runCatching { Files.deleteIfExists(tmp.toPath()) }
            false
        }
    }

    private fun encode(queued: QueuedEvent): String? {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        fun b64(value: String) = encoder.encodeToString(value.toByteArray(StandardCharsets.UTF_8))
        return when (val event = queued.event) {
            is UiEvent.RenameDone -> listOf(queued.id, "R", b64(event.text)).joinToString("\t")
            is UiEvent.OpenExtracted -> listOf(queued.id, "X", b64(event.path), event.entry?.let(::b64) ?: "-").joinToString("\t")
            is UiEvent.Message -> null
        }
    }

    private fun decode(line: String): QueuedEvent? {
        val parts = line.split('\t')
        if (parts.size < 3) return null
        val decoder = Base64.getUrlDecoder()
        fun value(index: Int) = String(decoder.decode(parts[index]), StandardCharsets.UTF_8)
        return runCatching {
            when (parts[1]) {
                "R" -> QueuedEvent(parts[0], UiEvent.RenameDone(value(2)))
                "X" -> QueuedEvent(parts[0], UiEvent.OpenExtracted(value(2), parts.getOrNull(3)?.takeIf { it != "-" }?.let { value(3) }))
                else -> null
            }
        }.getOrNull()
    }
}
