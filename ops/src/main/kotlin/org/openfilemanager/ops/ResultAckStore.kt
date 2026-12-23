package org.openfilemanager.ops
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.StandardCopyOption
import java.util.UUID

object AckIds {
    private val pattern = Regex("^[A-Za-z0-9-]{1,64}$")

    fun isValid(opId: String): Boolean = pattern.matches(opId)

    fun filterValid(values: Iterable<String>): List<String> = values.filter { pattern.matches(it) }
}

sealed interface AckLoadOutcome {
    data object Missing : AckLoadOutcome
    data class Loaded(val count: Int) : AckLoadOutcome
    data class Failed(val cause: IOException) : AckLoadOutcome
}

sealed interface AckSnapshot {
    data class Available(val ids: Set<String>) : AckSnapshot
    data class ReadFailure(val cause: IOException) : AckSnapshot
}

class ResultAckStore(private val file: File) {

    private val lock = Any()

    private var state: AckLoadOutcome? = null

    private val ids = LinkedHashSet<String>()

    fun loadState(): AckLoadOutcome = synchronized(lock) { ensureLoaded() }

    fun idsSnapshot(): AckSnapshot = synchronized(lock) {
        when (val outcome = ensureLoaded()) {
            is AckLoadOutcome.Failed -> AckSnapshot.ReadFailure(outcome.cause)
            else -> AckSnapshot.Available(LinkedHashSet(ids))
        }
    }

    fun ids(): Set<String> = synchronized(lock) {
        ensureLoaded()
        LinkedHashSet(ids)
    }

    fun isAcknowledged(opId: String): Boolean = synchronized(lock) {
        ensureLoaded()
        opId in ids
    }

    fun size(): Int = synchronized(lock) {
        ensureLoaded()
        ids.size
    }

    fun acknowledge(opId: String): Boolean = synchronized(lock) {
        ensureLoaded()
        if (state is AckLoadOutcome.Failed) return false
        if (!AckIds.isValid(opId)) return false
        if (opId in ids) return true
        val merged = LinkedHashSet(ids)
        merged.add(opId)
        persist(merged)
    }

    fun acknowledgeAll(newIds: Collection<String>): Boolean = synchronized(lock) {
        ensureLoaded()
        if (state is AckLoadOutcome.Failed) return false
        val merged = LinkedHashSet(ids)
        merged.addAll(AckIds.filterValid(newIds))
        if (merged.size == ids.size) return true
        persist(merged)
    }

    fun retainOnly(retainedOperationIds: Set<String>): Boolean = synchronized(lock) {
        ensureLoaded()
        if (state is AckLoadOutcome.Failed) return false
        val retained = ids.filterTo(LinkedHashSet()) { it in retainedOperationIds }
        if (retained.size == ids.size) return true
        persist(retained)
    }

    fun migrateFromSeenMarker(marker: File, terminalOpsBefore: (Long) -> List<String>): Boolean = synchronized(lock) {
        ensureLoaded()
        if (state is AckLoadOutcome.Failed) return false
        if (ids.isNotEmpty()) return false
        if (!marker.isFile) return false
        val cutoff = runCatching { marker.readText().trim().toLongOrNull() }.getOrNull() ?: return false
        val legacy = AckIds.filterValid(terminalOpsBefore(cutoff))
        if (legacy.isEmpty()) return false
        val migrated = persist(LinkedHashSet(legacy))
        // The marker is only useful for the one-time migration; keeping it
        // would re-run the migration on any future empty store.
        if (migrated) runCatching { marker.delete() }
        migrated
    }

    private fun ensureLoaded(): AckLoadOutcome {
        val current = state
        if (current is AckLoadOutcome.Loaded) return current
        return load()
    }

    private fun load(): AckLoadOutcome {
        val attributes = try {
            Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
        } catch (_: NoSuchFileException) {
            state = AckLoadOutcome.Missing
            return AckLoadOutcome.Missing
        } catch (e: IOException) {
            val failed: AckLoadOutcome = AckLoadOutcome.Failed(e)
            state = failed
            return failed
        } catch (e: SecurityException) {
            val failed: AckLoadOutcome = AckLoadOutcome.Failed(IOException("permission denied reading acknowledgement store", e))
            state = failed
            return failed
        }
        if (!attributes.isRegularFile) {
            val failed: AckLoadOutcome = AckLoadOutcome.Failed(
                IOException("acknowledgement store is not a regular file: ${file.name}")
            )
            state = failed
            return failed
        }
        return try {
            val lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)
            val parsed = LinkedHashSet<String>()
            for (raw in lines) {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) continue
                if (!AckIds.isValid(trimmed)) {
                    throw IOException("corrupt acknowledgement entry in ${file.name}")
                }
                parsed.add(trimmed)
            }
            ids.clear()
            ids.addAll(parsed)
            val loaded: AckLoadOutcome = AckLoadOutcome.Loaded(parsed.size)
            state = loaded
            loaded
        } catch (e: IOException) {
            val failed: AckLoadOutcome = AckLoadOutcome.Failed(e)
            state = failed
            failed
        } catch (e: SecurityException) {
            val failed: AckLoadOutcome = AckLoadOutcome.Failed(IOException("permission denied reading acknowledgement store", e))
            state = failed
            failed
        }
    }

    private fun persist(next: LinkedHashSet<String>): Boolean {
        val durable = LinkedHashSet(next)
        val parent = file.parentFile ?: return false
        val tmp = File(parent, ".tmp-results-acked-${UUID.randomUUID()}")
        return try {
            if (!parent.isDirectory && !parent.mkdirs()) {
                throw IOException("cannot create acknowledgement store directory: $parent")
            }
            Files.write(tmp.toPath(), durable.joinToString("\n").toByteArray(StandardCharsets.UTF_8))
            flushFile(tmp.toPath())
            try {
                Files.move(
                    tmp.toPath(), file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
                )
            } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
                throw IOException("atomic replacement is not supported for acknowledgement store", e)
            }
            flushDirectory(parent.toPath())
            ids.clear()
            ids.addAll(durable)
            state = AckLoadOutcome.Loaded(durable.size)
            cleanStaleTempFiles(parent)
            true
        } catch (e: IOException) {
            runCatching { Files.deleteIfExists(tmp.toPath()) }
            false
        } catch (e: SecurityException) {
            runCatching { Files.deleteIfExists(tmp.toPath()) }
            false
        }
    }

    private fun flushFile(path: Path) {
        java.nio.channels.FileChannel.open(path, java.nio.file.StandardOpenOption.WRITE).use { it.force(true) }
    }

    private fun flushDirectory(path: Path) {
        try {
            java.nio.channels.FileChannel.open(path, java.nio.file.StandardOpenOption.READ).use { it.force(true) }
        } catch (_: IOException) {
        }
    }

    private fun cleanStaleTempFiles(parent: File) {
        runCatching {
            parent.listFiles { f -> f.name.startsWith(".tmp-results-acked-") }?.forEach { stale ->
                if (stale.lastModified() < System.currentTimeMillis() - STALE_TMP_MS) {
                    runCatching { stale.delete() }
                }
            }
        }
    }

    private companion object {
        const val STALE_TMP_MS = 60_000L
    }
}
