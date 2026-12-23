package org.openfilemanager.core

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/** A name clash inside an archive. [canMerge] is true when both sides are folders. */
data class ZipClash(val source: String, val target: String, val canMerge: Boolean)

/**
 * Asks about every clash BEFORE the archive model is changed, so no dialog is
 * ever waited on while the model is locked. The result maps the existing entry
 * name to the chosen policy; pass it to [ZipModel.addResolving] or
 * [ZipModel.transfer].
 */
object ZipConflicts {

    private class Incoming(
        val label: String,
        val name: String,
        val isDirectory: Boolean,
        val children: () -> List<Incoming>
    )

    suspend fun planAdd(
        model: ZipModel,
        folder: String,
        paths: List<Path>,
        ask: suspend (ZipClash) -> ConflictDecision
    ): Map<String, ConflictPolicy> = plan(model, folder, paths.map(::fromDisk), ask)

    @Suppress("UnusedParameter")
    suspend fun planTransfer(
        model: ZipModel,
        names: List<String>,
        destFolder: String,
        copy: Boolean,
        ask: suspend (ZipClash) -> ConflictDecision
    ): Map<String, ConflictPolicy> {
        val incoming = names.mapNotNull { model.get(it) }
            // Moving an entry onto itself is a no-op; copying it there duplicates it.
            .filterNot { it.parent == destFolder }
            .map { fromEntry(model, it) }
        return plan(model, destFolder, incoming, ask)
    }

    private fun fromDisk(path: Path): Incoming {
        val isDir = Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
        return Incoming(path.toString(), path.fileName.toString(), isDir) {
            Files.newDirectoryStream(path).use { s -> s.filterNot { Files.isSymbolicLink(it) }.map(::fromDisk) }
        }
    }

    private fun fromEntry(model: ZipModel, info: ZipEntryInfo): Incoming =
        Incoming(info.name, info.baseName, info.isDirectory) {
            model.childrenOf(info.name).map { fromEntry(model, it) }
        }

    private suspend fun plan(
        model: ZipModel,
        destFolder: String,
        incoming: List<Incoming>,
        ask: suspend (ZipClash) -> ConflictDecision
    ): Map<String, ConflictPolicy> {
        val decisions = HashMap<String, ConflictPolicy>()
        // Separate "apply to all" memory: an answer given for a file must
        // never silently replace a whole folder.
        var forFiles: ConflictPolicy? = null
        var forFolders: ConflictPolicy? = null

        suspend fun visit(folder: String, item: Incoming) {
            val existing = model.clashAt(folder, item.name) ?: return
            val canMerge = item.isDirectory && existing.isDirectory
            val policy = (if (canMerge) forFolders else forFiles) ?: run {
                val answer = ask(ZipClash(item.label, existing.name, canMerge))
                if (answer.applyToAll) {
                    if (canMerge) forFolders = answer.policy else forFiles = answer.policy
                }
                answer.policy
            }
            decisions[existing.name] = policy
            if (policy == ConflictPolicy.MERGE && canMerge) {
                item.children().forEach { visit(existing.name, it) }
            }
        }

        incoming.forEach { visit(destFolder, it) }
        return decisions
    }
}
