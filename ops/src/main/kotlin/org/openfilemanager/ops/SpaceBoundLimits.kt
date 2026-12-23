package org.openfilemanager.ops
import org.openfilemanager.core.ArchiveLimitException
import org.openfilemanager.core.ExtractLimits
import java.io.File

object SpaceBoundLimits {

    fun forDestination(
        destinationDir: File,
        relaxed: Boolean,
        unreadableMessage: String,
        usableSpaceOf: (File) -> Long? = { f -> runCatching { f.usableSpace }.getOrNull() }
    ): ExtractLimits {
        var probe: File? = destinationDir
        while (probe != null && !probe.exists()) probe = probe.parentFile
        val usable = probe?.let(usableSpaceOf)
        if (usable == null || usable <= 0L) {
            throw ArchiveLimitException(
                unreadableMessage,
                ArchiveLimitException.Reason.UNREADABLE_SPACE
            )
        }
        return if (relaxed) ExtractLimits.relaxed(usable)
        else ExtractLimits(maxTotalBytes = usable)
    }

    fun spaceBound(
        destinationDir: File,
        relaxed: () -> Boolean,
        unreadableMessage: () -> String,
        usableSpaceOf: (File) -> Long? = { f -> runCatching { f.usableSpace }.getOrNull() }
    ): ExtractLimits =
        forDestination(destinationDir, relaxed(), unreadableMessage(), usableSpaceOf)
}
