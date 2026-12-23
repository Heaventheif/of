package org.openfilemanager.core

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

internal object OpPathValidation {

    internal fun ensureTargetOutsideSources(targetDir: Path, sources: List<Path>) {
        val realTarget = resolveRealPathAllowMissing(targetDir)
        for (source in sources) {
            val realSource = tryOrNull { source.toRealPath() } ?: continue
            if (realTarget == realSource || realTarget.startsWith(realSource)) {
                throw TargetInsideSourceException(OpMessage.DestInsideSource(source.toString()).encode())
            }
        }
    }

    internal fun resolveRealPathAllowMissing(path: Path): Path {
        val absolute = path.toAbsolutePath().normalize()
        var existing = absolute
        val missing = ArrayList<Path>()
        while (!Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            val name = existing.fileName ?: break
            missing.add(name)
            existing = existing.parent ?: break
        }
        existing = followDanglingSymlink(existing, missing)
        var resolved = existing.toRealPath()
        for (segment in missing.asReversed()) resolved = resolved.resolve(segment)
        return resolved.normalize()
    }

    /**
     * A dangling symlink exists as a link entry but has no target: follow its
     * target (bounded hop count) and collect any missing segments of that
     * target, rather than letting toRealPath() fail.
     */
    private fun followDanglingSymlink(start: Path, missing: MutableList<Path>): Path {
        var existing = start
        var hops = 0
        while (Files.isSymbolicLink(existing) && !Files.exists(existing)) {
            if (++hops > MAX_SYMLINK_HOPS) throw java.io.IOException("too many levels of symbolic links")
            val link = Files.readSymbolicLink(existing)
            var target = (if (link.isAbsolute) link else existing.parent.resolve(link)).normalize()
            while (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                val name = target.fileName ?: break
                missing.add(name)
                target = target.parent ?: break
            }
            existing = target
        }
        return existing
    }

    private const val MAX_SYMLINK_HOPS = 16
}
