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
        var resolved = existing.toRealPath()
        for (segment in missing.asReversed()) resolved = resolved.resolve(segment)
        return resolved.normalize()
    }
}
