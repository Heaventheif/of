package org.openfilemanager.app.platform
import android.database.Cursor
import android.database.MatrixCursor
import android.media.MediaScannerConnection
import android.os.Handler
import android.os.Looper
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException
import org.openfilemanager.core.NameRules
import org.openfilemanager.app.R
import org.openfilemanager.app.appContainer

/**
 * True inside an `Android/data` or `Android/obb` directory that sits
 * DIRECTLY under one of [rootPaths] (and anywhere below it). Matching is
 * case-insensitive, like the on-device file systems that expose these
 * folders; user folders named the same way deeper in the tree are not
 * protected. Pure function of path strings, unit-testable.
 */
internal fun isProtectedAndroidDir(path: String, rootPaths: Collection<String>): Boolean {
    val lower = path.lowercase(java.util.Locale.ROOT)
    return rootPaths.any { r ->
        val base = r.lowercase(java.util.Locale.ROOT) + "/android"
        PROTECTED_ANDROID_LEAVES.any { leaf ->
            val target = base + leaf
            lower == target || lower.startsWith(target + "/")
        }
    }
}

private val PROTECTED_ANDROID_LEAVES = arrayOf("/data", "/obb")

/**
 * Pure mapping (unit-testable without Android) of the paths a create must
 * guard: the parent folder AND the exact target being created — a pending
 * operation may hold that very path as its destination.
 */
internal fun createGuardTargets(parent: File, safe: String): List<File> =
    listOf(parent, File(parent, safe))

/** Pure, unit-testable decision used by the provider's write guard. */
internal object ActiveOpGuard {
    /**
     * True (= refuse the mutation) when [activeOps] is null (ops center could
     * not be reached), when it or [conflicts] throws, or when any path overlaps
     * an active operation. Fail-closed on purpose: an unverifiable state must
     * not be treated as "no conflict".
     */
    fun blocks(
        activeOps: (() -> Set<String>)?,
        conflicts: (opId: String, path: String) -> Boolean,
        paths: List<String>
    ): Boolean {
        if (activeOps == null) return true
        return try {
            val ids = activeOps()
            ids.any { id -> paths.any { conflicts(id, it) } }
        } catch (e: Exception) {
            true
        }
    }
}

/**
 * True when [candidate] is a protected directory itself (root/Android,
 * root/Android/data, root/Android/obb) or an ancestor of one, so deleting or
 * renaming it would take protected content with it. Case-insensitive.
 */
internal fun touchesProtectedPath(candidate: String, rootPaths: Collection<String>): Boolean {
    val p = candidate.lowercase(java.util.Locale.ROOT)
    if (p.isEmpty()) return false
    return rootPaths.any { r ->
        val base = r.lowercase(java.util.Locale.ROOT) + "/android"
        PROTECTED_ANDROID_DIRS.any { t ->
            val target = if (t.isEmpty()) base else base + t
            target == p || target.startsWith(p + "/")
        }
    }
}

private val PROTECTED_ANDROID_DIRS = arrayOf("", "/data", "/obb")

/**
 * Deletes a whole tree WITHOUT following symlinks, using an iterative
 * post-order traversal — no recursion, so a deep tree cannot overflow the
 * stack (the old recursive deleteTreeNoFollow could). The protected rule is
 * re-checked for EVERY visited node: a case-variant or newly created
 * Android/data directory inside the deleted tree can never be removed even
 * when the top-level check passed (TOCTOU-hardening).
 *
 * Contracts kept from the previous implementation:
 * - Symlinks are deleted as links; targets are never touched or traversed.
 * - A vanished root or node is a no-op (returns true).
 * - A node that cannot be deleted (or a directory that cannot be read)
 *   makes the whole deletion return false — never a silent success.
 *
 * Children are read through a bounded DirectoryStream snapshot (closed on
 * success, failure and iterator errors; a DirectoryIteratorException — a
 * RuntimeException the old code let escape to the binder thread — is now
 * caught and reported as an honest failure). All traversal state is local
 * to the call, so concurrent deletions of different trees cannot interfere.
 * Top-level and Android-free so it is unit-testable on the JVM.
 */
internal fun deleteTreeIterative(
    node: java.nio.file.Path,
    protectedRoots: List<String>,
    maxChildren: Int
): Boolean {
    if (isProtectedAndroidDir(node.toString(), protectedRoots) ||
        touchesProtectedPath(node.toString(), protectedRoots)
    ) return false
    if (!java.nio.file.Files.exists(node, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return true
    val nofollow = java.nio.file.LinkOption.NOFOLLOW_LINKS
    // Directories whose children are already on the stack (per call).
    val expanded = HashSet<String>()
    // Post-order work list, bounded by depth times fan-out retained —
    // never by total entry count.
    val pending = ArrayDeque<java.nio.file.Path>()
    pending.addLast(node)
    while (pending.isNotEmpty()) {
        val current = pending.last()
        val pathString = current.toString()
        // Protected rule re-checked right before this node's deletion.
        if (isProtectedAndroidDir(pathString, protectedRoots) ||
            touchesProtectedPath(pathString, protectedRoots)
        ) return false
        if (!java.nio.file.Files.isDirectory(current, nofollow)) {
            // File or symlink: delete the link itself, never its target.
            pending.removeLast()
            if (!deleteExistingNoFollow(current)) return false
            continue
        }
        if (!expanded.add(pathString)) {
            // Revisit: the earlier batch was deleted by now. Take the next
            // bounded batch; only when the directory is finally empty do we
            // delete it (a single snapshot smaller than the child count must
            // not turn into a DirectoryNotEmptyException failure).
            val next = childrenSnapshotForDelete(current, maxChildren) ?: return false
            if (next.isEmpty()) {
                // TOCTOU: between the isDirectory check above and here the
                // entry may have been replaced by a symlink. deleteIfExists
                // is no-follow at heart: it deletes the LINK, never the new
                // target's content — the race cannot widen the blast radius.
                pending.removeLast()
                if (!deleteExistingNoFollow(current)) return false
                // This directory will never be revisited; drop its marker so
                // the expanded set stays bounded by LIVE directories, not by
                // every directory ever visited.
                expanded.remove(pathString)
                continue
            }
            for (child in next) pending.addLast(child)
            continue
        }
        // First visit to a directory: push one bounded batch of children.
        val children = childrenSnapshotForDelete(current, maxChildren) ?: return false
        for (child in children) pending.addLast(child)
    }
    return true
}

/** Bounded, stream-closed children snapshot; null = honest failure. */
private fun childrenSnapshotForDelete(dir: java.nio.file.Path, maxChildren: Int): List<java.nio.file.Path>? {
    return try {
        java.nio.file.Files.newDirectoryStream(dir).use { stream ->
            val out = ArrayList<java.nio.file.Path>(64)
            for (p in stream) {
                out.add(p)
                if (out.size >= maxChildren) break // bounded, same cap as listing
            }
            out
        }
    } catch (e: java.nio.file.DirectoryIteratorException) {
        null
    } catch (e: java.io.IOException) {
        null
    }
}

private fun deleteExistingNoFollow(node: java.nio.file.Path): Boolean {
    return try {
        // NOFOLLOW: a symlink is deleted as a link, never its target.
        java.nio.file.Files.deleteIfExists(node)
    } catch (e: java.io.IOException) {
        false
    }
}

/**
 * Pure decision (unit-testable without Android): is [name] acceptable as
 * the LEAF of a document id? An empty leaf, "." and ".." would otherwise
 * pass the startsWith root check (e.g. "<root>/.." canonicalizes back into
 * the root's parent and escapes the exposed roots), so they are rejected
 * here before any resolution. Also rejects names the filesystem cannot
 * carry safely (control chars, path separators, 255+ UTF-8 bytes).
 */
internal fun isValidDocIdLeaf(name: String): Boolean =
    name.isNotEmpty() && name != "." && name != ".." && NameRules.isValid(name, strictFat = false)

/**
 * Pure create-parent guard: [parent] must be a real directory reached without
 * following a symbolic leaf, and must not lie in a protected Android/data or
 * Android/obb subtree. A symlinked parent could otherwise redirect a create
 * outside the exposed roots or into a protected directory.
 */
internal fun createParentAllowed(parent: File, rootPaths: Collection<String>): Boolean {
    val path = parent.toPath()
    return !java.nio.file.Files.isSymbolicLink(path) &&
        java.nio.file.Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS) &&
        !touchesProtectedPath(parent.path, rootPaths) &&
        !isProtectedAndroidDir(parent.path, rootPaths)
}

/**
 * Pure parser for the children-listing URI shape produced by
 * DocumentsContract.buildChildDocumentsUri: document/<parentId>/children.
 * Returns the parent document id, or null for any other shape.
 */
internal fun parseChildrenUriPath(segments: List<String>): String? = when {
    segments.size == 3 && segments[0] == "document" && segments[2] == "children" -> segments[1]
    // SAF tree child-listing shape: tree/<treeId>/document/<parentId>/children
    segments.size == 5 && segments[0] == "tree" && segments[2] == "document" &&
        segments[4] == "children" -> segments[3]
    else -> null
}

/**
 * True when [f] stays inside an exposed root WITHOUT following a symbolic
 * leaf: the parent chain is canonicalized (a link in the middle of the path
 * is resolved, like the OS does for lookups), but the leaf itself is never
 * followed. On top of the prefix check, a RESOLVABLE symlink leaf whose
 * canonical target lies outside the exposed roots is not visible content —
 * an in-root link pointing at, say, /data must not be listed, opened or
 * renamed through the provider. A broken link (unresolvable target) stays
 * visible. Android-free and top-level so it is unit-testable on the JVM.
 */
internal fun leafVisibleInsideRoots(
    f: File,
    rootFiles: List<File>,
    canonicalParentOf: (File) -> String? = { p -> runCatching { p.canonicalPath }.getOrNull() }
): Boolean {
    // Fail closed: an unresolvable parent path must never fall back to the raw
    // path, which could pass the prefix check with ".." segments.
    val parent = f.parentFile
    val canonicalParent = parent?.let(canonicalParentOf)
    if (parent == null || canonicalParent == null) return false
    val leafPath = "$canonicalParent/${f.name}"
    val prefixOk = rootFiles.any { r -> leafPath == r.path || leafPath.startsWith(r.path + "/") }
    if (!prefixOk) return false
    // Follow a resolvable symlink leaf: a link pointing outside the exposed
    // roots must not be listed/opened/renamed through the provider.
    if (java.nio.file.Files.isSymbolicLink(f.toPath())) {
        val target = runCatching { f.canonicalFile }.getOrNull() ?: return true // broken link stays visible
        val tp = target.path
        if (!rootFiles.any { r -> tp == r.path || tp.startsWith(r.path + "/") }) return false
    }
    return true
}

/**
 * True for directories that must not be grantable as a whole-storage tree via
 * ACTION_OPEN_DOCUMENT_TREE: the storage roots themselves, plus `Download` and
 * `Android` directly under a root — everything an app could use to reach all
 * user files in one grant. Pure function of canonical path strings so it is
 * unit-testable; matching is case-insensitive like the on-device file systems
 * that expose these folders.
 */
internal fun blocksTreeGrant(dirCanonicalPath: String, rootCanonicalPaths: Set<String>): Boolean {
    if (dirCanonicalPath in rootCanonicalPaths) return true
    val name = dirCanonicalPath.substringAfterLast('/')
    val parent = dirCanonicalPath.substringBeforeLast('/', "")
    return parent in rootCanonicalPaths &&
        (name.equals("Download", ignoreCase = true) || name.equals("Android", ignoreCase = true))
}

/**
 * Bounded unique-name create: finds the first free "name (n)" variant via
 * [NameRules.uniqueName] (which also enforces the 255-byte UTF-8 budget)
 * instead of the old UNBOUNDED suffix loop. The injectable [exists]/[create]
 * lambdas keep the operation unit-testable and race-tolerant: if another
 * writer creates the chosen name between the probe and the create, we retry
 * with a fresh candidate, at most [maxAttempts] times. Top-level,
 * Android-free, unit-testable on the JVM.
 */
internal fun createUniqueIn(
    parent: File,
    safe: String,
    isDir: Boolean,
    exists: (File) -> Boolean = File::exists,
    create: (File, Boolean) -> Boolean = { t, d -> if (d) t.mkdir() else t.createNewFile() },
    maxAttempts: Int = 256
): File {
    repeat(maxAttempts) {
        val candidate = NameRules.uniqueName(safe) { name -> exists(File(parent, name)) }
        val target = File(parent, candidate)
        if (create(target, isDir)) return target
        if (!exists(target)) throw FileNotFoundException("Create failed")
    }
    throw FileNotFoundException("Create failed")
}

class OfmDocumentsProvider : DocumentsProvider() {

    private val repo by lazy { context!!.appContainer.storage }

    /** Labels captured whenever [cachedRoots] loads; keyed by canonical root path. */
    private val rootLabels = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Canonical roots are expensive (StorageManager IPC + canonicalization per
     * root) and fileFor() is called for every document access, so cache them
     * and invalidate when storage volumes change.
     */
    private val cachedRoots = StorageRootsCache {
        repo.roots().map { r ->
            val dir = r.path.toFile().canonicalFile
            rootLabels[dir.path] = r.label
            dir
        }
    }

    private fun roots(): List<File> = cachedRoots.get()

    /** Canonical root paths for [blocksTreeGrant]; cached with [roots]. */
    private fun rootPaths(): Set<String> =
        runCatching { roots().map { it.path }.toSet() }.getOrDefault(emptySet())

    private var volumeCallback: android.os.storage.StorageManager.StorageVolumeCallback? = null

    override fun onCreate(): Boolean {
        val ctx = context ?: return true
        // Storage volume events (mount state changes, removal) invalidate the
        // cached roots. ACTION_MEDIA_* broadcasts are deprecated and do not
        // cover adopted/virtual volumes; StorageVolumeCallback (API 30+,
        // our minSdk) is the supported signal.
        runCatching {
            val sm = ctx.getSystemService(android.os.storage.StorageManager::class.java)
            // Unregister a stale registration first so a re-created provider
            // instance can never leak callbacks.
            volumeCallback?.let { old -> runCatching { sm.unregisterStorageVolumeCallback(old) } }
            // The only callback method is onStateChanged: volume mount-state
            // changes and removals both surface through it.
            val cb = object : android.os.storage.StorageManager.StorageVolumeCallback() {
                override fun onStateChanged(volume: android.os.storage.StorageVolume) {
                    cachedRoots.invalidate()
                }
            }
            sm.registerStorageVolumeCallback(ctx.mainExecutor, cb)
            volumeCallback = cb
        }
        return true
    }

    override fun shutdown() {
        // The system calls this when the provider goes away: release the
        // storage volume callback so nothing leaks.
        volumeCallback?.let { cb ->
            context?.getSystemService(android.os.storage.StorageManager::class.java)
                ?.let { sm -> runCatching { sm.unregisterStorageVolumeCallback(cb) } }
        }
        volumeCallback = null
    }

    /**
     * P0 (round 3): a document ID is the CANONICAL PARENT path plus the
     * entry's own RAW name — the entry itself is never canonicalized.
     *
     * Why: `f.canonicalPath` (the old ID) RESOLVES a symbolic link to its
     * target, so a symlink and its target shared ONE document identity.
     * Consequences of the old scheme, all confirmed in code:
     *  - fileFor(symlinkId) returned the TARGET file; deleting "the link"
     *    via SAF actually deleted the target's real file (data loss).
     *  - a link pointing outside the exposed roots kept a valid in-root
     *    identity, then canonicalized out of the roots at resolution time.
     *
     * The new scheme keeps a symlink's identity its own: the parent chain is
     * canonical (so the ID is stable across the process), the leaf name is
     * raw (so link and target are distinct IDs). fileFor() then validates the
     * REAL parent directory (no-follow on the leaf) and never follows the
     * leaf into its target.
     */
    private fun fileFor(docId: String): File {
        val f = File(docId)
        // A fabricated id whose leaf is empty, "." or ".." would resolve
        // canonically OUTSIDE the roots yet still pass the startsWith check
        // below ("<root>/.." -> the root's parent, which starts with "<root>").
        if (!isValidDocIdLeaf(f.name)) throw FileNotFoundException("Bad document id")
        val parent = f.parentFile ?: throw FileNotFoundException("Bad document id")
        val realParent: File
        try {
            // Canonicalize the PARENT only; the leaf must stay raw so a
            // symlink never becomes its target here.
            realParent = parent.canonicalFile
        } catch (e: java.io.IOException) {
            throw FileNotFoundException("Bad document id")
        }
        if (!realParent.isDirectory) throw FileNotFoundException("Not available")
        val roots = roots()
        val rootPaths = roots.map { it.path }
        val entry = File(realParent, f.name)
        val entryPath = entry.path
        val inside = roots.any { r -> entryPath == r.path || entryPath.startsWith(r.path + File.separator) }
        if (!inside || isProtectedAndroidDir(entryPath, rootPaths)) throw FileNotFoundException("Not available")
        return entry
    }

    /** Identity under the scheme documented on [fileFor]. */
    private fun idOf(f: File): String = File(f.parentFile!!.canonicalFile, f.name).path

    private fun authority(): String = context!!.packageName + ".documents"

    private fun notifyChildren(parent: File?) {
        val ctx = context ?: return
        val dir = parent ?: return
        runCatching {
            ctx.contentResolver.notifyChange(
                DocumentsContract.buildChildDocumentsUri(authority(), idOf(dir)),
                null
            )
        }
    }

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: ROOT_COLUMNS)
        val ctx = context ?: return c
        // Cached (invalidated on volume changes): queryRoots is called by
        // the system repeatedly and must not redo the StorageManager IPC +
        // canonicalization every time.
        val rootDirs = runCatching { roots() }.getOrDefault(emptyList())
        rootDirs.forEach { dir ->
            c.newRow().apply {
                val label = rootLabels[dir.path] ?: dir.name
                add(Root.COLUMN_ROOT_ID, idOf(dir))
                add(Root.COLUMN_DOCUMENT_ID, idOf(dir))
                add(Root.COLUMN_TITLE, ctx.getString(R.string.app_name) + " — " + label)
                add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
                add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD)
                add(Root.COLUMN_AVAILABLE_BYTES, dir.usableSpace)
            }
        }
        return c
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: DOC_COLUMNS).also { addRow(it, fileFor(documentId), rootPaths()) }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?
    ): Cursor = listChildren(parentDocumentId, projection, signal = null)

    /**
     * Bounded, cancellation-aware children listing shared by the typed
     * DocumentsProvider entry point and the signal-carrying [query] override:
     * capped like the app UI, checked against the protected rule, and skipping
     * children whose canonical path escapes the exposed roots (symlinks).
     *
     * Note on cancellation: the modern Bundle-args query is final in
     * DocumentsProvider and never forwards its CancellationSignal to the
     * typed methods, so from [queryChildDocuments] the signal is by platform
     * construction unavailable (null) — the loop checks it whenever a caller
     * reaches us through [query] with one.
     */
    private fun listChildren(
        parentDocumentId: String,
        projection: Array<out String>?,
        signal: CancellationSignal?
    ): Cursor {
        val parent = fileFor(parentDocumentId)
        val c = MatrixCursor(projection ?: DOC_COLUMNS)
        val rootFiles = roots()
        val rootPaths = rootFiles.map { it.path }
        // The set is shared by every addRow below: blocksTreeGrant used to
        // rebuild it per row (M9).
        val rootPathSet = rootPaths.toSet()
        var added = 0
        var examined = 0
        // Stream the directory instead of File.listFiles(): the latter builds
        // the whole array before MAX_CHILD_ROWS could apply.
        try {
            java.nio.file.Files.newDirectoryStream(parent.toPath()).use { stream ->
                for (p in stream) {
                    if (added >= MAX_CHILD_ROWS) break
                    // The cap bounds WORK, not just returned rows: once
                    // MAX_CHILD_ROWS entries have been examined in total
                    // (kept or filtered), stop scanning instead of iterating
                    // an unbounded run of excluded entries.
                    if (++examined > MAX_CHILD_ROWS) break
                    if (examined % CANCEL_CHECK_EVERY == 0) signal?.throwIfCanceled()
                    val child = p.toFile()
                    if (isProtectedAndroidDir(child.path, rootPaths) || !insideRoots(child, rootFiles)) continue
                    addRow(c, child, rootPathSet)
                    added++
                }
            }
        } catch (e: java.nio.file.DirectoryIteratorException) {
            throw FileNotFoundException("Cannot list folder")
        } catch (e: java.io.IOException) {
            throw FileNotFoundException("Cannot list folder")
        }
        context?.let {
            c.setNotificationUri(
                it.contentResolver,
                DocumentsContract.buildChildDocumentsUri(authority(), parentDocumentId)
            )
        }
        return c
    }

    /**
     * True when [f] stays inside an exposed root WITHOUT following a
     * symbolic leaf. Delegates to the top-level [leafVisibleInsideRoots],
     * which additionally rejects a RESOLVABLE symlink leaf whose target
     * escapes the roots (an in-root link to outside content used to be
     * listed and rename-able). A symlink pointing outside the roots is
     * therefore NOT "inside", and the old check that resolved the leaf
     * (`f.canonicalPath`) no longer lets an external target masquerade as
     * in-root content.
     */
    private fun insideRoots(f: File, rootFiles: List<File>): Boolean =
        leafVisibleInsideRoots(f, rootFiles)

    /**
     * Signal-carrying query (pre-O transport shape, the only non-final
     * signal-bearing entry point DocumentsProvider exposes). The modern
     * Bundle-args query is final and drops the CancellationSignal before
     * routing to [queryChildDocuments], so this override is the one place a
     * caller-supplied signal can actually reach the listing.
     */
    override fun query(
        uri: android.net.Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
        cancellationSignal: CancellationSignal?
    ): Cursor {
        // Children-listing URIs have the shape
        // content://authority/document/<parentId>/children or the SAF tree form
        // content://authority/tree/<treeId>/document/<parentId>/children.
        val parentId = parseChildrenUriPath(uri.pathSegments)
        if (parentId != null) {
            cancellationSignal?.throwIfCanceled()
            return listChildren(parentId, projection, cancellationSignal)
        }
        return super.query(uri, projection, selection, selectionArgs, sortOrder, cancellationSignal)
            ?: throw IllegalArgumentException("Unsupported query: $uri")
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val f = fileFor(documentId)
        // Defense in depth: addRow advertises symlinks with no open flags,
        // but a fabricated id must not be openable either. ParcelFileDescriptor
        // follows the link, which would read/write the TARGET.
        if (java.nio.file.Files.isSymbolicLink(f.toPath())) throw FileNotFoundException("Cannot open symbolic link")
        if (f.isDirectory) throw FileNotFoundException("Cannot open a directory as a document")
        if (mode !in OPEN_MODES) throw IllegalArgumentException("Unsupported mode: $mode")
        if (mode != "r" && isInActiveOperation(f)) {
            throw FileNotFoundException("File is being modified by an active operation")
        }
        val pfdMode = ParcelFileDescriptor.parseMode(mode)
        if (mode == "r") return ParcelFileDescriptor.open(f, pfdMode)
        return try {
            ParcelFileDescriptor.open(f, pfdMode, Handler(Looper.getMainLooper())) {
                notifyChildren(f.parentFile)
                context?.let { ctx ->
                    runCatching { MediaScannerConnection.scanFile(ctx, arrayOf(f.path), null, null) }
                }
            }
        } catch (e: java.io.IOException) {
            throw FileNotFoundException(e.message ?: "Cannot open document")
        }
    }

    /**
     * Provider writes bypass the atomic I/O + journal path, so at minimum
     * refuse writes to files that are part of a running operation.
     */
    private fun isInActiveOperation(f: File): Boolean = isBlockedByActiveOps(listOf(f), includeAncestors = false)

    /**
     * Fail-closed guard shared by every mutating entry point. Returns true
     * (= refuse) when any of [files] collides with an in-flight operation, or
     * when that cannot be determined (ops center unreachable / journal error).
     * [includeAncestors] additionally refuses when [files] is a parent folder
     * of in-flight items (needed for delete/rename of a directory).
     */
    private fun isBlockedByActiveOps(files: List<File>, includeAncestors: Boolean): Boolean {
        val paths = try {
            files.map { it.canonicalPath }
        } catch (e: java.io.IOException) {
            return true
        }
        val ops = runCatching { context?.appContainer?.opsCenter }.getOrNull()
        return ActiveOpGuard.blocks(
            activeOps = ops?.let { o -> { o.activeOps() } },
            conflicts = { id, path ->
                if (includeAncestors) ops!!.journal.overlaps(id, path) else ops!!.journal.touches(id, path)
            },
            paths = paths
        )
    }

    private fun requireNoActiveOp(includeAncestors: Boolean, vararg files: File) {
        if (isBlockedByActiveOps(files.toList(), includeAncestors)) {
            throw FileNotFoundException("File is being modified by an active operation")
        }
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val parent = fileFor(parentDocumentId)
        val rootFiles = roots()
        val rootPaths = rootFiles.map { it.path }
        // fileFor() canonicalizes only the parent chain; the leaf itself may be
        // a symlink to a directory outside the roots or into Android/data|obb.
        if (!createParentAllowed(parent, rootPaths) || !insideRoots(parent, rootFiles)) {
            throw FileNotFoundException("Parent is not a folder")
        }
        val safe = displayName.replace('/', '_').takeIf { NameRules.isValid(it, strictFat = false) }
            ?: throw IllegalArgumentException("Invalid document name")
        if (touchesProtectedPath(File(parent, safe).path, rootPaths)) {
            throw FileNotFoundException("Protected path")
        }
        // Guard covers the parent folder AND the exact target being created:
        // an active op may hold that very path (e.g. a pending move's
        // destination) or an ancestor of it.
        requireNoActiveOp(false, *createGuardTargets(parent, safe).toTypedArray())
        val target = createUniqueIn(parent, safe, mimeType == Document.MIME_TYPE_DIR)
        notifyChildren(parent)
        return idOf(target)
    }

    override fun deleteDocument(documentId: String) {
        val f = fileFor(documentId)
        val rootFiles = roots()
        val rootPaths = rootFiles.map { it.path }
        if (rootFiles.contains(f) || touchesProtectedPath(f.path, rootPaths)) {
            throw FileNotFoundException("Cannot delete")
        }
        // P0 (round 3): deleteTreeNoFollow (deleteTreeIterative) deletes a
        // symlink AS a link — it never follows the link to its target —
        // so a client can never delete THROUGH a link, only the link itself.
        requireNoActiveOp(true, f)
        if (!deleteTreeNoFollow(f.toPath(), rootPaths)) throw FileNotFoundException("Delete failed")
        notifyChildren(f.parentFile)
    }

    /**
     * Deletes without following symlinks. Delegates to the top-level
     * [deleteTreeIterative] (iterative post-order, protected rule re-checked
     * per node, symlink-safe); see that function for the full contract.
     */
    private fun deleteTreeNoFollow(node: java.nio.file.Path, protectedRoots: List<String>): Boolean =
        deleteTreeIterative(node, protectedRoots, MAX_CHILD_ROWS)

    override fun renameDocument(documentId: String, displayName: String): String? {
        val f = fileFor(documentId)
        val rootFiles = roots()
        val rootPaths = rootFiles.map { it.path }
        if (rootFiles.contains(f) || touchesProtectedPath(f.path, rootPaths)) {
            throw FileNotFoundException("Cannot rename")
        }
        if (!NameRules.isValid(displayName, strictFat = false)) {
            throw IllegalArgumentException("Invalid rename")
        }
        val target = File(f.parentFile, displayName)
        // P0 (round 3): validate the DESTINATION under the same rules as the
        // source — protected paths, root boundaries — so a rename cannot
        // smuggle an entry INTO a protected area (e.g. displayName "Android"
        // landing in a root, or a name that resolves into Android/data).
        if (touchesProtectedPath(target.path, rootPaths) || !insideRoots(target, rootFiles)) {
            throw FileNotFoundException("Invalid rename target")
        }
        requireNoActiveOp(true, f, target)
        val nofollow = java.nio.file.LinkOption.NOFOLLOW_LINKS
        // addRow() advertises symlinks as immutable; enforce the same contract here.
        if (java.nio.file.Files.isSymbolicLink(f.toPath())) {
            throw FileNotFoundException("Cannot rename a symbolic link")
        }
        // Narrow the silent-overwrite window on POSIX before the move.
        if (java.nio.file.Files.exists(target.toPath(), nofollow)) {
            throw FileNotFoundException("Rename failed: target exists")
        }
        try {
            // No REPLACE_EXISTING / ATOMIC_MOVE: on Unix both would silently
            // overwrite a destination created after the exists() check. A
            // very narrow window remains (no portable no-replace rename on
            // API 30); the active-operation guard above is the main defence.
            java.nio.file.Files.move(f.toPath(), target.toPath())
        } catch (e: java.nio.file.FileAlreadyExistsException) {
            throw FileNotFoundException("Rename failed: target exists")
        } catch (e: java.io.IOException) {
            throw FileNotFoundException("Rename failed")
        }
        notifyChildren(f.parentFile)
        return idOf(target)
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean = runCatching {
        val p = fileFor(parentDocumentId); val c = fileFor(documentId)
        c.path.startsWith(p.path + File.separator)
    }.getOrDefault(false)

    /**
     * P0 (round 3): never follow a symbolic leaf while describing a row.
     * The old code used `f.isDirectory` / `f.length()` / `f.lastModified()`,
     * which all FOLLOW links — a symlink was advertised as its target (type,
     * size, flags) and got delete/rename/write flags whose execution would
     * have acted on the target.
     *
     * A visible symbolic link is now honestly reported as a link
     * (`MIME_TYPE` "vnd.android.document/symlink", size 0, no mutation
     * flags): the DocumentsContract UI shows it, but it cannot be opened,
     * deleted, renamed or written through this provider. Directories keep
     * their full behavior.
     */
    private fun addRow(c: MatrixCursor, f: File, rootPathSet: Set<String>) {
        val nofollow = java.nio.file.LinkOption.NOFOLLOW_LINKS
        val attrs = try {
            java.nio.file.Files.readAttributes(f.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java, nofollow)
        } catch (e: java.io.IOException) {
            return // entry vanished between listing and row build: skip it
        }
        val isDir = attrs.isDirectory
        val isLink = attrs.isSymbolicLink
        var flags = if (isLink) 0
        else Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
        flags = flags or if (isDir && !isLink) Document.FLAG_DIR_SUPPORTS_CREATE else if (!isDir && !isLink) Document.FLAG_SUPPORTS_WRITE else 0
        // A whole-storage tree grant must not be obtainable: storage roots,
        // the Download folder and the Android folder refuse OPEN_DOCUMENT_TREE.
        // The listed path is already canonical-parent + raw leaf: the old code
        // canonicalized the parent again for every directory row (M9).
        if (isDir && blocksTreeGrant(f.path, rootPathSet)) {
            flags = flags or Document.FLAG_DIR_BLOCKS_OPEN_DOCUMENT_TREE
        }
        c.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, idOf(f))
            add(Document.COLUMN_DISPLAY_NAME, f.name.ifEmpty { f.path })
            add(Document.COLUMN_SIZE, if (isDir || isLink) null else attrs.size())
            add(Document.COLUMN_MIME_TYPE, if (isLink) "vnd.android.document/symlink" else if (isDir) Document.MIME_TYPE_DIR else mimeOf(f))
            add(Document.COLUMN_LAST_MODIFIED, attrs.lastModifiedTime().toMillis())
            add(Document.COLUMN_FLAGS, flags)
        }
    }

    private fun mimeOf(f: File): String =
        MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(NameRules.extensionOf(f.name).lowercase())
            ?: "application/octet-stream"

    private companion object {
        val OPEN_MODES = setOf("r", "w", "wt", "rw", "rwt", "wa")

        /** Same listing cap the app UI uses (StorageRepository). */
        const val MAX_CHILD_ROWS = 50_000

        /** Check the CancellationSignal every N listed rows. */
        const val CANCEL_CHECK_EVERY = 256

        val ROOT_COLUMNS = arrayOf(
            Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_ICON,
            Root.COLUMN_FLAGS, Root.COLUMN_AVAILABLE_BYTES
        )
        val DOC_COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS
        )
    }
}
