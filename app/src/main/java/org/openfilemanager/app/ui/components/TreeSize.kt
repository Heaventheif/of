package org.openfilemanager.app.ui.components

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.ensureActive

/** Entry budget for details-dialog size computation (200k as before). */
internal const val TREE_SIZE_BUDGET = 200_000

/**
 * Upper bound for the details dialog's child-count field: once this many
 * children are seen, counting stops and the UI shows "50,000+" instead of
 * burning a full listing pass over an arbitrarily large directory.
 */
internal const val MAX_CHILDREN_COUNT = 50_000

/** Periodic cancellation-check interval for the size walk and child counting. */
internal const val CANCEL_CHECK_EVERY = 256

/**
 * Saturating addition: totals can never wrap past [Long.MAX_VALUE], which
 * would otherwise show a bogus (possibly negative) size in the dialog.
 * Pure so it is directly unit-testable.
 */
internal fun saturatingAdd(a: Long, b: Long): Long =
    if (b > 0 && a > Long.MAX_VALUE - b) Long.MAX_VALUE
    else if (b < 0 && a < Long.MIN_VALUE - b) Long.MIN_VALUE
    else a + b

/**
 * Iterative, bounded directory-size computation used by the details dialog.
 *
 * Streaming rules (P0/P1 reliability work):
 * - Children are read with [Files.newDirectoryStream] inside `use`, never
 *   `File.listFiles()` (the latter materialises the whole array first).
 * - Symlinks are never followed: entries are lstat'ed with
 *   [LinkOption.NOFOLLOW_LINKS] and symbolic links are skipped entirely, so
 *   circular links can neither loop the walk nor double-count content.
 * - The walk is iterative (an [ArrayDeque] work list), immune to
 *   StackOverflowError on deep hierarchies. Each level's directory reads are
 *   still closed as soon as that level is drained.
 * - [budgetEntries] bounds the number of entries examined across the whole
 *   walk: once exhausted the walk stops and returns the partial total
 *   accumulated so far. A budget of zero or less means "do not measure
 *   directories": such a walk returns 0 for a directory (a plain file still
 *   reports its own size), matching the pre-P0 behavior of an immediately
 *   exhausted budget.
 * - [ctx] is checked for cancellation up front and every
 *   [CANCEL_CHECK_EVERY] entries. [CancellationException] is never caught
 *   here — it propagates to the caller so the owning coroutine unwinds
 *   cleanly and the open directory stream is closed by `use`.
 * - File sizes accumulate with [saturatingAdd], so no Long overflow.
 * - Inaccessible directories (and entries deleted mid-walk) contribute 0 and
 *   never abort the walk; the result is the same partial total in that case,
 *   never a fabricated "exactly zero".
 *
 * Pure JVM logic (no Android types) so it is directly unit-testable.
 */
/**
 * Result of a bounded directory-size measurement.
 * [bytes] is the partial or complete total (saturating, never negative).
 * [complete] is true only when the whole tree was actually measured;
 * false when the entry budget ran out, or an I/O error stopped the walk
 * partway. The UI must present an incomplete total as approximate, never
 * as an exact directory size.
 */
internal data class TreeSizeResult(val bytes: Long, val complete: Boolean)

/**
 * Iterative, bounded directory-size computation used by the details dialog.
 * (Full streaming/cancellation/symlink contract unchanged — see the
 * [treeSizeOf] docs.) Returns [TreeSizeResult]; a budget of zero or less
 * means "do not measure directories" and reports complete=false for a
 * directory (0 bytes, unknown), while a plain file always reports its own
 * exact size.
 */
internal fun treeSizeResultOf(
    root: File,
    budgetEntries: Int,
    ctx: CoroutineContext = EmptyCoroutineContext,
    openDirectory: (Path) -> java.nio.file.DirectoryStream<Path> = { Files.newDirectoryStream(it) }
): TreeSizeResult {
    ctx.ensureActive()
    val rootPath = root.toPath()
    val rootAttrs = runCatching {
        Files.readAttributes(rootPath, java.nio.file.attribute.BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    }.getOrNull() ?: return TreeSizeResult(0L, complete = false)
    if (rootAttrs.isSymbolicLink) return TreeSizeResult(0L, complete = false)
    if (!rootAttrs.isDirectory) return TreeSizeResult(rootAttrs.size(), complete = true)
    if (budgetEntries <= 0) return TreeSizeResult(0L, complete = false)

    var total = 0L
    var budget = budgetEntries
    var sinceCheck = 0
    var stoppedEarly = false
    var hadIoError = false
    // Iterative work list of directories still to measure. Bounded by the
    // directory depth times fan-out actually retained, not by total entries.
    val pending = ArrayDeque<Path>()
    pending.addLast(rootPath)
    while (pending.isNotEmpty() && !stoppedEarly) {
        ctx.ensureActive()
        val dir = pending.removeFirst()
        val stream = try {
            openDirectory(dir)
        } catch (e: java.io.IOException) {
            // Unreadable subdirectory: cannot be measured — incomplete, but
            // the remaining queued directories are still measured.
            hadIoError = true
            continue
        }
        var streamFailed = false
        stream.use {
            val iter = it.iterator()
            while (true) {
                // DirectoryIteratorException is thrown by hasNext()/next(), not
                // by the for-each header alone; catch it per step so a dying
                // directory iterator marks the walk incomplete instead of
                // aborting the whole size computation.
                val child = try {
                    if (!iter.hasNext()) break
                    iter.next()
                } catch (e: java.nio.file.DirectoryIteratorException) {
                    streamFailed = true; break
                } catch (e: java.io.IOException) {
                    streamFailed = true; break
                }
                if (budget-- <= 0) { stoppedEarly = true; break }
                if (++sinceCheck >= CANCEL_CHECK_EVERY) {
                    sinceCheck = 0
                    ctx.ensureActive()
                }
                // NOFOLLOW: a symlink to a directory is counted as 0 (skipped),
                // never traversed.
                val childAttrs = try {
                    Files.readAttributes(child, java.nio.file.attribute.BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                } catch (e: java.io.IOException) {
                    continue // entry deleted mid-walk: not measured, not fatal
                }
                if (childAttrs.isSymbolicLink) continue
                if (childAttrs.isDirectory) {
                    pending.addLast(child)
                } else {
                    total = saturatingAdd(total, childAttrs.size())
                }
            }
        }
        if (streamFailed) hadIoError = true
    }
    return TreeSizeResult(total, complete = !stoppedEarly && !hadIoError && pending.isEmpty())
}

/** Back-compat wrapper: the byte total alone. */
internal fun treeSizeOf(
    root: File,
    budgetEntries: Int,
    ctx: CoroutineContext = EmptyCoroutineContext
): Long = treeSizeResultOf(root, budgetEntries, ctx).bytes

/**
 * Result of a streaming child-count pass over one directory.
 * - [kind] EXACT: [count] is the verified number of children.
 * - [kind] TRUNCATED: counting stopped at [MAX_CHILDREN_COUNT] AFTER an
 *   additional entry was actually observed — "50,000+" is then a CONFIRMED
 *   lower bound, not a guess.
 * - [kind] IO_ERROR: iteration failed partway; [count] is a confirmed lower
 *   bound of what was seen, but the total is UNKNOWN (never shown as exact,
 *   never given a "+" unless extra entries were actually confirmed).
 */
internal data class ChildCount(val count: Int, val kind: Kind) {
    enum class Kind { EXACT, TRUNCATED, IO_ERROR }

    /** True only when the count is verified and complete. */
    val isExact: Boolean get() = kind == Kind.EXACT
}

/**
 * Counts a directory's children by streaming: never materialises the whole
 * listing (the old `f.list()?.size` built the full array), stops at
 * [MAX_CHILDREN_COUNT] + 1 CONFIRMED entries, and treats inaccessible or
 * vanished directories as "no count" (null) so the UI hides the row instead
 * of showing a wrong number. Iterator failures mid-count are reported as
 * IO_ERROR (partial, unknown) — never as a truncated/exact value.
 */
internal fun countChildren(
    dir: File,
    ctx: CoroutineContext = EmptyCoroutineContext,
    maxCount: Int = MAX_CHILDREN_COUNT
): ChildCount? {
    ctx.ensureActive()
    val stream = try {
        Files.newDirectoryStream(dir.toPath())
    } catch (e: java.io.IOException) {
        return null // unreadable/vanished directory: no count at all
    }
    var count = 0
    var sinceCheck = 0
    stream.use {
        try {
            for (child in it) {
                if (++sinceCheck >= CANCEL_CHECK_EVERY) {
                    sinceCheck = 0
                    ctx.ensureActive()
                }
                if (count >= maxCount) {
                    // One extra entry actually observed past the cap: the
                    // "+" suffix is now a confirmed fact.
                    return ChildCount(maxCount, ChildCount.Kind.TRUNCATED)
                }
                count++
            }
        } catch (_: java.nio.file.DirectoryIteratorException) {
            // Directory vanished or became unreadable mid-count: report the
            // lower bound honestly as UNKNOWN — not "truncated" (which would
            // claim a confirmed "+" the iterator never actually delivered).
            return if (count > 0) ChildCount(count, ChildCount.Kind.IO_ERROR) else null
        }
    }
    return ChildCount(count, ChildCount.Kind.EXACT)
}
