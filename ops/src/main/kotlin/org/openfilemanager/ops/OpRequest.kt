package org.openfilemanager.ops

import org.openfilemanager.core.FileOpEngine
import java.nio.file.Path

sealed interface OpRequest {
    data class Copy(
        val sources: List<Path>,
        val targetDir: Path,
        val opId: String = FileOpEngine.newOpId()
    ) : OpRequest

    data class Move(
        val sources: List<Path>,
        val targetDir: Path,
        val opId: String = FileOpEngine.newOpId()
    ) : OpRequest

    data class Delete(val sources: List<Path>, val opId: String = FileOpEngine.newOpId()) : OpRequest
    data class Resume(val opId: String) : OpRequest

    data class Compress(
        val sources: List<Path>,
        val targetDir: Path,
        val targetName: String,
        val opId: String = FileOpEngine.newOpId()
    ) : OpRequest

    data class Extract(
        val archive: Path,
        val targetDir: Path,
        val charsetName: String,
        val selected: List<String>?,
        val opId: String = FileOpEngine.newOpId(),
        val placeDirectly: Boolean = false
    ) : OpRequest
}

