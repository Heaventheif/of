package org.openfilemanager.core

import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal class OpTreeEnumerator(
    private val maxEnumeratedItems: Int,
    private val sameVolume: (Path, Path) -> Boolean,
    private val cancelCheck: () -> Unit
) {
    internal fun enumerate(opId: String, kind: OpKind, sources: List<Path>, targetDir: Path, lazySizes: Boolean): List<OpItemRecord> {
        val items = ArrayList<OpItemRecord>(minOf(sources.size, 1024).coerceAtLeast(1))
        var index = 0
        fun checkItemsCap() {
            // Called BEFORE adding: exactly maxEnumeratedItems entries are allowed.
            if (items.size >= maxEnumeratedItems) {
                throw IOException("enumeration exceeded $maxEnumeratedItems items; operation refused")
            }
        }
        checkItemsCap()
        val reservedRootNames = HashSet<String>(sources.size * 2)
        sources.forEachIndexed { group, source ->
            // "/" (or any root) has a null fileName; operating on it would be
            // catastrophic and used to throw an NPE.
            if (source.fileName == null) throw IOException("refusing to operate on a filesystem root: $source")
            val exists = Files.exists(source, LinkOption.NOFOLLOW_LINKS)
            val isDir = exists && Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)
            if (kind != OpKind.DELETE && exists) {
                val rootName = source.fileName.toString().lowercase(java.util.Locale.ROOT)
                if (!reservedRootNames.add(rootName)) {
                    throw IOException(OpMessage.DuplicateRootName(source.fileName.toString()).encode())
                }
            }
            when {
                exists && Files.isSymbolicLink(source) && kind != OpKind.DELETE &&
                    !(kind == OpKind.MOVE && sameVolume(source, targetDir)) -> {
                    items += OpItemRecord(
                        opId = opId, index = index++, group = group,
                        itemKind = OpItemKind.FILE, state = ItemState.SKIPPED,
                        src = source.toString(), dst = targetDir.resolve(source.fileName).toString(),
                        extra = source.fileName.toString(), error = OpMessage.Symlink.encode()
                    )
                }

                kind == OpKind.DELETE -> {
                    items += OpItemRecord(
                        opId = opId, index = index++, group = group,
                        itemKind = OpItemKind.TREE_DELETE, state = ItemState.PENDING,
                        src = source.toString(), dst = ""
                    )
                }

                kind == OpKind.MOVE && sameVolume(source, targetDir) -> {
                    items += OpItemRecord(
                        opId = opId, index = index++, group = group,
                        itemKind = OpItemKind.TREE_MOVE, state = ItemState.PENDING,
                        src = source.toString(), dst = targetDir.resolve(source.fileName).toString(),
                        size = if (lazySizes) 0 else treeSize(source)
                    )
                }

                isDir -> {
                    var rootDst = targetDir.resolve(source.fileName)
                    if (rootDst == source) {
                        val base = source.fileName.toString()
                        var n = 1
                        var candidate = targetDir.resolve("$base ($n)")
                        while (Files.exists(candidate, LinkOption.NOFOLLOW_LINKS) ||
                            candidate.fileName.toString().lowercase(java.util.Locale.ROOT) in reservedRootNames
                        ) {
                            n++
                            candidate = targetDir.resolve("$base ($n)")
                        }
                        rootDst = candidate
                    }
                    items += OpItemRecord(
                        opId = opId, index = index++, group = group,
                        itemKind = OpItemKind.DIR_CREATE, state = ItemState.PENDING,
                        src = source.toString(), dst = rootDst.toString()
                    )
                    index = enumerateTree(opId, group, source, rootDst, items, index, ::checkItemsCap)
                }

                else ->
                    items += OpItemRecord(
                        opId = opId, index = index++, group = group,
                        itemKind = OpItemKind.FILE, state = ItemState.PENDING,
                        src = source.toString(), dst = targetDir.resolve(source.fileName).toString(),
                        extra = source.fileName.toString(),
                        size = if (exists) fileSize(source) else 0
                    )
            }
        }
        items.trimToSize()
        return items
    }

    internal fun enumerateTree(
        opId: String,
        group: Int,
        sourceRoot: Path,
        dstRoot: Path,
        items: ArrayList<OpItemRecord>,
        startIndex: Int,
        checkItemsCap: () -> Unit = {}
    ): Int {
        var index = startIndex
        Files.walkFileTree(sourceRoot, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                cancelCheck()
                checkItemsCap()
                if (dir != sourceRoot) {
                    val rel = sourceRoot.relativize(dir).toString()
                    items += OpItemRecord(
                        opId = opId, index = index++, group = group,
                        itemKind = OpItemKind.DIR_CREATE, state = ItemState.PENDING,
                        src = dir.toString(), dst = dstRoot.resolve(rel).toString(), extra = rel
                    )
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                cancelCheck()
                checkItemsCap()
                val rel = sourceRoot.relativize(file).toString()
                if (attrs.isSymbolicLink) {
                    items += OpItemRecord(
                        opId = opId, index = index++, group = group,
                        itemKind = OpItemKind.FILE, state = ItemState.SKIPPED,
                        src = file.toString(), dst = dstRoot.resolve(rel).toString(),
                        extra = rel, error = OpMessage.Symlink.encode()
                    )
                } else {
                    items += OpItemRecord(
                        opId = opId, index = index++, group = group,
                        itemKind = OpItemKind.FILE, state = ItemState.PENDING,
                        src = file.toString(), dst = dstRoot.resolve(rel).toString(),
                        extra = rel, size = attrs.size()
                    )
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                cancelCheck()
                checkItemsCap()
                val rel = sourceRoot.relativize(file).toString()
                // Do not queue an unreadable entry as a 0-byte PENDING copy:
                // record it honestly as skipped with the platform reason.
                items += OpItemRecord(
                    opId = opId, index = index++, group = group,
                    itemKind = OpItemKind.FILE, state = ItemState.SKIPPED,
                    src = file.toString(), dst = dstRoot.resolve(rel).toString(),
                    extra = rel, size = 0, error = exc.message ?: "unreadable"
                )
                return FileVisitResult.CONTINUE
            }
        })
        items.trimToSize()
        return index
    }

    internal fun treeSize(root: Path): Long {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return 0
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return fileSize(root)
        var total = 0L
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                cancelCheck()
                if (!attrs.isSymbolicLink) {
                    val size = attrs.size()
                    total = if (size > Long.MAX_VALUE - total) Long.MAX_VALUE else total + size
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                // Size is an estimate; an unreadable child must not abort it.
                return FileVisitResult.CONTINUE
            }
        })
        return total
    }

    internal fun fileSize(file: Path): Long =
        tryOrNull { Files.readAttributes(file, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS).size() } ?: 0
}
