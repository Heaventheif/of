package org.openfilemanager.core

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

sealed interface ZipSource {
    data class Original(val name: String, val unixMode: Int = -1) : ZipSource

    data class External(val path: Path) : ZipSource

    data object Directory : ZipSource
}

data class ZipEntryInfo(
    val name: String,
    val size: Long,
    val modifiedAt: Long,
    val source: ZipSource,
    val unixMode: Int = -1
) {
    val isDirectory: Boolean get() = name.endsWith("/")
    val baseName: String get() = name.trimEnd('/').substringAfterLast('/')

    val parent: String
        get() = name.trimEnd('/').let { if (it.contains('/')) it.substringBeforeLast('/') + "/" else "" }
}

class ZipEditException(val reason: Reason, message: String) : IOException(message) {
    enum class Reason { INVALID_NAME, EXISTS, MISSING, INTO_ITSELF, UNSUPPORTED }
}

class ZipLoad(val model: ZipModel?, val reason: String?) {
}

class ZipModel internal constructor(
    val archive: Path,
    entries: LinkedHashMap<String, ZipEntryInfo>,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    internal val charset: java.nio.charset.Charset = Charsets.UTF_8
) {
    fun charsetUsed(): java.nio.charset.Charset = charset

    private var map: LinkedHashMap<String, ZipEntryInfo> = entries
    private var byParent: HashMap<String, MutableList<ZipEntryInfo>>? = null

    @Volatile
    var dirty: Boolean = false
        private set

    companion object {
        const val DEFAULT_MAX_ENTRIES = 100_000

        private const val MAX_TREE_DEPTH = 100

        fun load(archive: Path, maxEntries: Int = DEFAULT_MAX_ENTRIES, charset: java.nio.charset.Charset = Charsets.UTF_8): ZipLoad {
            when (val verdict = ZipCentralDirectoryCheck.check(archive, maxEntries)) {
                is ZipCentralDirectoryCheck.Verdict.OverLimit ->
                    return ZipLoad(null, "too-many-entries")
                is ZipCentralDirectoryCheck.Verdict.CentralDirectoryTooLarge ->
                    return ZipLoad(null, "central-directory-too-large")
                is ZipCentralDirectoryCheck.Verdict.Inconsistent ->
                    return ZipLoad(null, "inconsistent: ${verdict.problem}")
                is ZipCentralDirectoryCheck.Verdict.Unreadable ->
                    return ZipLoad(null, "unreadable: ${verdict.reason}")
                else -> {}
            }
            org.apache.commons.compress.archivers.zip.ZipFile.builder()
                .setPath(archive)
                .setCharset(charset)
                .setUseUnicodeExtraFields(true)
                .get().use { zf ->
                val map = LinkedHashMap<String, ZipEntryInfo>()
                var count = 0
                val e = zf.entries
                while (e.hasMoreElements()) {
                    val entry = e.nextElement()
                    if (++count > maxEntries) return ZipLoad(null, "too-many-entries")
                    val name = entry.name
                    if (!isSafeName(name)) return ZipLoad(null, "unsafe-name")
                    if (entry.isUnixSymlink) return ZipLoad(null, "symlink-entry")
                    if (map.containsKey(name)) return ZipLoad(null, "duplicate-name")
                    val dir = name.endsWith("/")
                    map[name] = ZipEntryInfo(
                        name, if (dir) -1L else entry.size, entry.time.coerceAtLeast(0L),
                        if (dir) ZipSource.Directory else ZipSource.Original(name, unixModeOf(entry)),
                        unixMode = if (dir) unixModeOf(entry) else -1
                    )
                }
                if (map.keys.any { !it.endsWith("/") && map.containsKey("$it/") }) return ZipLoad(null, "file-folder-clash")
                for (name in map.keys) {
                    var depth = 0
                    for (c in name) if (c == '/') depth++
                    if (depth > MAX_TREE_DEPTH) return ZipLoad(null, "tree-too-deep")
                }
                val missing = LinkedHashMap<String, ZipEntryInfo>()
                for (info in map.values) {
                    var parent = info.parent
                    while (parent.isNotEmpty() && !map.containsKey(parent) && !missing.containsKey(parent)) {
                        missing[parent] = ZipEntryInfo(parent, -1L, info.modifiedAt, ZipSource.Directory)
                        if (map.size + missing.size > maxEntries) return ZipLoad(null, "too-many-entries")
                        parent = ZipEntryInfo(parent, -1L, 0L, ZipSource.Directory).parent
                    }
                }
                map.putAll(missing)
                if (map.keys.any { !it.endsWith("/") && map.containsKey("$it/") }) {
                    return ZipLoad(null, "file-folder-clash")
                }
                return ZipLoad(ZipModel(archive, map, maxEntries = maxEntries, charset = charset), null)
            }
        }

        internal fun entryNameProblem(name: String): NameProblem? =
            if (name.contains('\\')) NameProblem.FORBIDDEN_CHAR else NameRules.problem(name, strictFat = false)

        internal fun isSafeName(name: String): Boolean {
            val unsafe = name.isEmpty() || name.startsWith("/") || name.contains('\\') || name.contains('\u0000')
            if (unsafe || DRIVE_LETTER.containsMatchIn(name)) return false
            val parts = name.removeSuffix("/").split('/')
            // Reuse NameRules so control/BiDi characters and per-segment length
            // limits stay identical to extraction (SafeResolve).
            return parts.none {
                it.isEmpty() || it == "." || it == ".." || NameRules.problem(it, strictFat = false) != null
            }
        }

        private val DRIVE_LETTER = Regex("^[A-Za-z]:")

        internal fun unixModeOf(entry: org.apache.commons.compress.archivers.zip.ZipArchiveEntry): Int {
            val mode = (entry.externalAttributes ushr 16).toInt() and 0xFFF
            return if (mode == 0) -1 else mode
        }
    }

    @Synchronized
    fun verifyNamesEncodable(cs: java.nio.charset.Charset = charset): Boolean {
        for (name in map.keys) {
            if (!name.isEncodableIn(cs)) return false
        }
        return true
    }

    private fun String.isEncodableIn(cs: java.nio.charset.Charset): Boolean {
        val bytes = toByteArray(cs)
        return String(bytes, cs) == this
    }

    @Synchronized
    fun entries(): List<ZipEntryInfo> = map.values.toList()

    @Synchronized
    fun get(name: String): ZipEntryInfo? = map[name]

    @Synchronized
    fun children(prefix: String): List<ZipEntryInfo> {
        val index = byParent ?: buildParentIndex().also { byParent = it }
        return index[prefix]?.toList() ?: emptyList()
    }

    private fun buildParentIndex(): HashMap<String, MutableList<ZipEntryInfo>> {
        val index = HashMap<String, MutableList<ZipEntryInfo>>(map.size * 2)
        for (e in map.values) {
            index.getOrPut(e.parent) { ArrayList(4) }.add(e)
        }
        return index
    }

    @Synchronized
    fun delete(names: Collection<String>) {
        for (n in names) {
            if (n.endsWith("/")) map.keys.removeAll { it.startsWith(n) } else map.remove(n)
        }
        dirty = true
        byParent = null
    }

    @Synchronized
    fun rename(name: String, newBase: String): String {
        val info = map[name] ?: throw ZipEditException(ZipEditException.Reason.MISSING, name)
        val clean = newBase.trim()
        if (entryNameProblem(clean) != null) {
            throw ZipEditException(ZipEditException.Reason.INVALID_NAME, clean)
        }
        val newName = info.parent + clean + if (info.isDirectory) "/" else ""
        if (newName == name) return name
        if (clashes(newName)) throw ZipEditException(ZipEditException.Reason.EXISTS, newName)
        remap(name, newName)
        return newName
    }

    @Synchronized
    fun renameBatch(renames: List<Pair<String, String>>): Int {
        val moves = LinkedHashMap<String, String>()
        for ((name, newBase) in renames) {
            val info = map[name] ?: throw ZipEditException(ZipEditException.Reason.MISSING, name)
            val clean = newBase.trim()
            if (entryNameProblem(clean) != null) {
                throw ZipEditException(ZipEditException.Reason.INVALID_NAME, clean)
            }
            val newName = info.parent + clean + if (info.isDirectory) "/" else ""
            if (newName != name) moves[name] = newName
        }
        if (moves.isEmpty()) return 0
        if (moves.values.toSet().size != moves.size) {
            throw ZipEditException(ZipEditException.Reason.EXISTS, "duplicate target in batch")
        }
        fun remapKey(key: String): String {
            val exact = moves[key]
            val base = exact ?: key
            val anc = moves.keys
                .filter { from -> from.endsWith("/") && from != key && base.startsWith(from) }
                .maxByOrNull { it.length }
            return if (anc == null) base else moves.getValue(anc) + base.removePrefix(anc)
        }

        val out = LinkedHashMap<String, ZipEntryInfo>(map.size)
        for ((key, value) in map) {
            val newKey = remapKey(key)
            if (out.containsKey(newKey)) throw ZipEditException(ZipEditException.Reason.EXISTS, newKey)
            out[newKey] = if (moves.containsKey(key) || newKey != key) value.copy(name = newKey) else value
        }
        if (out.keys.any { !it.endsWith("/") && out.containsKey("$it/") }) {
            throw ZipEditException(ZipEditException.Reason.EXISTS, "file/folder clash")
        }
        map = out
        dirty = true
        byParent = null
        return moves.size
    }

    @Synchronized
    @Suppress("ThrowsCount")
    fun transfer(
        names: Collection<String>,
        destFolder: String,
        copy: Boolean,
        decide: (String) -> ConflictPolicy = { ConflictPolicy.KEEP_BOTH }
    ): List<String> {
        if (destFolder.isNotEmpty() && map[destFolder]?.isDirectory != true) {
            throw ZipEditException(ZipEditException.Reason.MISSING, destFolder)
        }
        val top = names.filter { n -> names.none { o -> o != n && o.endsWith("/") && n.startsWith(o) } }
        val result = ArrayList<String>(top.size)
        val fresh = HashSet<String>()
        // Stage mutations: a mid-batch limit must leave the model unchanged.
        val snapshot = map
        val wasDirty = dirty
        map = LinkedHashMap(snapshot)
        try {
            for (n in top) {
                val info = map[n] ?: throw ZipEditException(ZipEditException.Reason.MISSING, n)
                if (info.isDirectory && destFolder.startsWith(n)) {
                    throw ZipEditException(ZipEditException.Reason.INTO_ITSELF, n)
                }
                if (!copy && info.parent == destFolder) { result += n; continue }
                transferOne(info, destFolder, copy, decide, fresh)?.let { result += it }
            }
        } catch (t: ZipEditException) {
            map = snapshot
            dirty = wasDirty
            byParent = null
            throw t
        }
        dirty = true
        byParent = null
        return result
    }

    /** The entry in [folder] that an item called [base] would collide with. */
    @Synchronized
    fun clashAt(folder: String, base: String): ZipEntryInfo? = map["$folder$base"] ?: map["$folder$base/"]

    @Synchronized
    fun childrenOf(folder: String): List<ZipEntryInfo> = map.values.filter { it.parent == folder }

    private fun removeTree(name: String) {
        map = LinkedHashMap(map.filterKeys { it != name && !(name.endsWith("/") && it.startsWith(name)) })
        byParent = null
        dirty = true
    }

    /** Returns the name the entry ended up under, or null when it was (partly) left behind. */
    @Suppress("CyclomaticComplexMethod", "NestedBlockDepth", "ReturnCount")
    private fun transferOne(
        info: ZipEntryInfo,
        destFolder: String,
        copy: Boolean,
        decide: (String) -> ConflictPolicy,
        fresh: MutableSet<String>
    ): String? {
        val existing = clashAt(destFolder, info.baseName)
        val policy = when {
            existing == null || existing.name == info.name -> ConflictPolicy.KEEP_BOTH
            else -> decide(existing.name)
        }
        if (existing != null && existing.name != info.name) {
            when (policy) {
                ConflictPolicy.SKIP, ConflictPolicy.ASK -> return null
                ConflictPolicy.MERGE -> {
                    if (!info.isDirectory || !existing.isDirectory) return null
                    var complete = true
                    for (child in childrenOf(info.name)) {
                        if (transferOne(child, existing.name, copy, decide, fresh) == null) complete = false
                    }
                    if (!complete) return null
                    if (!copy) removeTree(info.name)
                    return existing.name
                }
                ConflictPolicy.REPLACE -> {
                    // Replacing a folder that holds the source would delete both.
                    if (existing.isDirectory && info.name.startsWith(existing.name)) return null
                    if (existing.name !in fresh) removeTree(existing.name)
                }
                ConflictPolicy.KEEP_BOTH -> Unit
            }
        }
        val target = uniqueName(destFolder, info.baseName, info.isDirectory)
        if (copy) duplicate(info.name, target) else remap(info.name, target)
        fresh += target
        return target
    }

    /**
     * Adds [path] into [folder], resolving clashes with [decisions] (see
     * [ZipConflicts]). Returns true only when everything under [path] is now in
     * the archive, so a "move" may delete the original.
     */
    @Synchronized
    fun addResolving(
        folder: String,
        path: Path,
        decisions: Map<String, ConflictPolicy>,
        fresh: MutableSet<String> = HashSet()
    ): Boolean {
        val snapshot = map
        val wasDirty = dirty
        map = LinkedHashMap(snapshot)
        try {
            return addOne(folder, path, decisions, fresh)
        } catch (t: ZipEditException) {
            map = snapshot
            dirty = wasDirty
            byParent = null
            throw t
        }
    }

    /**
     * [addResolving] for several items. Returns the paths that are fully in the
     * archive. A "replace" never removes something this same batch brought in.
     */
    @Synchronized
    fun addAll(folder: String, paths: List<Path>, decisions: Map<String, ConflictPolicy>): List<Path> {
        val fresh = HashSet<String>()
        return paths.filter { addResolving(folder, it, decisions, fresh) }
    }

    @Suppress("CyclomaticComplexMethod", "NestedBlockDepth", "ReturnCount")
    private fun addOne(
        folder: String,
        path: Path,
        decisions: Map<String, ConflictPolicy>,
        fresh: MutableSet<String>
    ): Boolean {
        val existing = clashAt(folder, path.fileName.toString())
        if (existing != null) {
            when (decisions[existing.name] ?: ConflictPolicy.KEEP_BOTH) {
                ConflictPolicy.SKIP, ConflictPolicy.ASK -> return false
                ConflictPolicy.MERGE -> {
                    val bothFolders = existing.isDirectory && Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                    if (!bothFolders) return false
                    var complete = true
                    Files.newDirectoryStream(path).use { children ->
                        for (child in children) {
                            if (Files.isSymbolicLink(child) || entryNameProblem(child.fileName.toString()) != null) {
                                complete = false
                            } else if (!addOne(existing.name, child, decisions, fresh)) {
                                complete = false
                            }
                        }
                    }
                    return complete
                }
                ConflictPolicy.REPLACE -> if (existing.name !in fresh) removeTree(existing.name)
                ConflictPolicy.KEEP_BOTH -> Unit
            }
        }
        fresh += add(folder, path)
        return true
    }

    @Synchronized
    fun mkdir(parent: String, name: String): String {
        val clean = name.trim()
        if (entryNameProblem(clean) != null) {
            throw ZipEditException(ZipEditException.Reason.INVALID_NAME, clean)
        }
        if (parent.isNotEmpty() && map[parent]?.isDirectory != true) {
            throw ZipEditException(ZipEditException.Reason.MISSING, parent)
        }
        val created = "$parent$clean/"
        if (clashes(created)) throw ZipEditException(ZipEditException.Reason.EXISTS, created)
        map[created] = ZipEntryInfo(created, -1L, System.currentTimeMillis(), ZipSource.Directory, unixMode = 0x1ED)
        dirty = true
        byParent = null
        return created
    }

    @Synchronized
    fun replaceFile(entry: String, file: Path) {
        val info = map[entry]?.takeIf { !it.isDirectory } ?: throw ZipEditException(ZipEditException.Reason.MISSING, entry)
        if (Files.isSymbolicLink(file) || !Files.isRegularFile(file)) {
            throw ZipEditException(ZipEditException.Reason.UNSUPPORTED, file.toString())
        }
        map[entry] = info.copy(
            size = Files.size(file), modifiedAt = Files.getLastModifiedTime(file).toMillis(), source = ZipSource.External(file)
        )
        dirty = true
        byParent = null
    }

    @Synchronized
    fun add(folder: String, path: Path): String {
        if (folder.isNotEmpty() && map[folder]?.isDirectory != true) throw ZipEditException(ZipEditException.Reason.MISSING, folder)
        if (Files.isSymbolicLink(path)) throw ZipEditException(ZipEditException.Reason.UNSUPPORTED, path.toString())
        val base = path.fileName.toString()
        if (entryNameProblem(base) != null) throw ZipEditException(ZipEditException.Reason.INVALID_NAME, base)
        val isDir = Files.isDirectory(path)
        val top = uniqueName(folder, base, isDir)
        if (isDir) {
            // Check the limit BEFORE mutating the map: a throw from
            // collectTree must not leave a half-added top entry behind.
            if (map.size >= maxEntries) {
                throw ZipEditException(ZipEditException.Reason.UNSUPPORTED, "too many entries")
            }
            val topEntry = ZipEntryInfo(
                top, -1L, lastModifiedOf(path), ZipSource.Directory,
                unixMode = posixModeOf(path).let { if (it > 0) it else 0x1ED }
            )
            val collected = collectTree(top, path, maxEntries - (map.size + 1))
            if (map.size + 1 + collected.size > maxEntries) {
                throw ZipEditException(ZipEditException.Reason.UNSUPPORTED, "too many entries")
            }
            map[top] = topEntry
            for (c in collected) {
                map[c.name] = if (c.isDirectory) {
                    ZipEntryInfo(c.name, -1L, c.modifiedAt, ZipSource.Directory, unixMode = c.unixMode)
                } else {
                    ZipEntryInfo(c.name, c.size, c.modifiedAt, ZipSource.External(c.path!!), unixMode = c.unixMode)
                }
            }
        } else {
            if (map.size >= maxEntries) {
                throw ZipEditException(ZipEditException.Reason.UNSUPPORTED, "too many entries")
            }
            map[top] = fileInfo(top, path)
        }
        dirty = true
        byParent = null
        return top
    }

    private class CollectedEntry(
        val name: String,
        val isDirectory: Boolean,
        val size: Long,
        val modifiedAt: Long,
        val unixMode: Int,
        val path: Path?
    )

    private fun collectTree(top: String, root: Path, limit: Int): List<CollectedEntry> {
        val out = ArrayList<CollectedEntry>()
        val stack = ArrayDeque<Pair<Path, Pair<String, Int>>>()
        stack.addLast(root to (top to 0))
        while (stack.isNotEmpty()) {
            val (dir, prefixAndDepth) = stack.removeLast()
            val (prefix, depth) = prefixAndDepth
            if (depth > MAX_TREE_DEPTH) {
                throw ZipEditException(ZipEditException.Reason.UNSUPPORTED, "tree too deep")
            }
            Files.newDirectoryStream(dir).use { stream ->
                for (child in stream) {
                    if (out.size >= limit) {
                        throw ZipEditException(ZipEditException.Reason.UNSUPPORTED, "too many entries")
                    }
                    if (Files.isSymbolicLink(child)) continue
                    if (entryNameProblem(child.fileName.toString()) != null) continue
                    val base = child.fileName.toString()
                    if (Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
                        val name = "$prefix$base/"
                        out += CollectedEntry(name, true, -1L, lastModifiedOf(child), -1, null)
                        stack.addLast(child to (name to depth + 1))
                    } else {
                        out += CollectedEntry(
                            "$prefix$base", false, runCatching { Files.size(child) }.getOrDefault(0L),
                            lastModifiedOf(child), posixModeOf(child), child
                        )
                    }
                }
            }
        }
        return out
    }

    private fun lastModifiedOf(p: Path): Long =
        runCatching { Files.getLastModifiedTime(p).toMillis() }.getOrDefault(0L)

    private fun posixModeOf(file: Path): Int = runCatching {
        val attrs = Files.readAttributes(file, java.nio.file.attribute.PosixFileAttributes::class.java)
        attrs.permissions().fold(0) { acc, p -> acc or p.toMask() }
    }.getOrDefault(-1)

    private fun fileInfo(name: String, file: Path): ZipEntryInfo {
        val mode = posixModeOf(file)
        return ZipEntryInfo(
            name, Files.size(file), Files.getLastModifiedTime(file).toMillis(),
            ZipSource.External(file), unixMode = mode
        )
    }

    private fun java.nio.file.attribute.PosixFilePermission.toMask(): Int = when (this) {
        java.nio.file.attribute.PosixFilePermission.OWNER_READ -> 256
        java.nio.file.attribute.PosixFilePermission.OWNER_WRITE -> 128
        java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE -> 64
        java.nio.file.attribute.PosixFilePermission.GROUP_READ -> 32
        java.nio.file.attribute.PosixFilePermission.GROUP_WRITE -> 16
        java.nio.file.attribute.PosixFilePermission.GROUP_EXECUTE -> 8
        java.nio.file.attribute.PosixFilePermission.OTHERS_READ -> 4
        java.nio.file.attribute.PosixFilePermission.OTHERS_WRITE -> 2
        java.nio.file.attribute.PosixFilePermission.OTHERS_EXECUTE -> 1
    }

    private fun clashes(name: String): Boolean {
        val other = if (name.endsWith("/")) name.dropLast(1) else "$name/"
        return map.containsKey(name) || map.containsKey(other)
    }

    private fun uniqueName(folder: String, base: String, isDir: Boolean): String {
        val suffix = if (isDir) "/" else ""
        val unique = NameRules.uniqueName(base, clashes = { c -> clashes("$folder$c$suffix") }, stripExtension = !isDir)
        return "$folder$unique$suffix"
    }

    private fun remap(from: String, to: String) {
        val out = LinkedHashMap<String, ZipEntryInfo>(map.size)
        for ((key, value) in map) {
            if (key == from || (from.endsWith("/") && key.startsWith(from))) {
                val renamed = to + key.removePrefix(from)
                out[renamed] = value.copy(name = renamed)
            } else {
                out[key] = value
            }
        }
        map = out
        dirty = true
        byParent = null
    }

    private fun duplicate(from: String, to: String) {
        val copies = map.values.filter { it.name == from || (from.endsWith("/") && it.name.startsWith(from)) }
            .map { it.copy(name = to + it.name.removePrefix(from)) }
        if (map.size + copies.size > maxEntries) {
            throw ZipEditException(ZipEditException.Reason.UNSUPPORTED, "too many entries")
        }
        copies.forEach { map[it.name] = it }
        dirty = true
        byParent = null
    }
}
