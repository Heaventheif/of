package org.openfilemanager.app.platform
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.openfilemanager.core.AppDispatchers
import java.nio.file.Path
import java.nio.file.Paths

class LastOpenedRegistry(
    appContext: Context,
    private val scope: CoroutineScope
) {
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val writeQueue = Channel<String>(Channel.CONFLATED)
    @Volatile
    private var cachedEntries: List<Entry>? = null

    init {
        // Parse the registry off Main once at creation so the first recent()
        // on the UI thread does not pay for the synchronous prefs read + parse.
        scope.launch(AppDispatchers.io) {
            synchronized(this@LastOpenedRegistry) { readEntriesLocked() }
        }
        scope.launch {
            for (raw in writeQueue) {
                @android.annotation.SuppressLint("ApplySharedPref")
                val ok = prefs.edit().putString(KEY_ENTRIES, raw).commit()
                if (!ok) AppLog.e("recent", "failed to persist the recent-files registry")
            }
        }
    }

    data class Entry(val path: Path, val lastOpenedAt: Long)

    fun record(path: Path) {
        val now = System.currentTimeMillis()
        synchronized(this) {
            val entries = readEntriesLocked()
            val updated = ArrayList<Entry>(entries.size + 1)
            updated.add(Entry(path, now))
            entries.forEach { if (it.path != path) updated.add(it) }
            while (updated.size > MAX_ENTRIES) updated.removeAt(updated.lastIndex)
            writeEntriesLocked(updated)
        }
    }

    fun recent(): List<Entry> = synchronized(this) { readEntriesLocked().toList() }

    fun remove(path: Path) {
        synchronized(this) {
            val entries = readEntriesLocked()
            if (entries.none { it.path == path }) return
            writeEntriesLocked(entries.filterNot { it.path == path })
        }
    }

    fun clear() {
        synchronized(this) { writeEntriesLocked(emptyList()) }
    }

    private fun readEntriesLocked(): List<Entry> {
        cachedEntries?.let { return it }
        val raw = prefs.getString(KEY_ENTRIES, "") ?: ""
        return raw.split('\n').mapNotNull { line ->
            val sep = line.indexOf('|')
            if (sep <= 0) return@mapNotNull null
            val stamp = line.substring(0, sep).toLongOrNull() ?: return@mapNotNull null
            val encoded = line.substring(sep + 1)
            val sb = StringBuilder(encoded.length)
            var i = 0
            while (i < encoded.length) {
                val c = encoded[i]
                if (c == '\\' && i + 1 < encoded.length) {
                    when (encoded[i + 1]) {
                        'n' -> { sb.append('\n'); i += 2 }
                        '\\' -> { sb.append('\\'); i += 2 }
                        else -> { sb.append(c); i++ }
                    }
                } else {
                    sb.append(c); i++
                }
            }
            val pathText = sb.toString()
            if (pathText.isBlank()) return@mapNotNull null
            val path = runCatching { Paths.get(pathText) }.getOrNull() ?: return@mapNotNull null
            Entry(path, stamp)
        }.sortedByDescending { it.lastOpenedAt }.also { cachedEntries = it }
    }

    private fun writeEntriesLocked(entries: List<Entry>) {
        val snapshot = entries.take(MAX_ENTRIES).toList()
        cachedEntries = snapshot
        val raw = snapshot.joinToString("\n") { e ->
            "${e.lastOpenedAt}|${e.path.toString().replace("\\", "\\\\").replace("\n", "\\n")}"
        }
        writeQueue.trySend(raw)
    }

    companion object {
        const val MAX_ENTRIES = 50
        private const val PREFS_NAME = "last_opened_files"
        private const val KEY_ENTRIES = "entries"
    }
}
