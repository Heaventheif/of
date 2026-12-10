package org.openfilemanager.imageedit

sealed interface OverlayBakeResult {
    data class Success(val uprightPath: String) : OverlayBakeResult

    data class Failure(val stage: Stage) : OverlayBakeResult

    enum class Stage {
        DECODE,
        TRANSFORM,
        COMPRESS,
        RENAME,
        MISSING_TEMP,
        CLEANUP
    }
}

object OverlayBaking {

    fun onDecoded(decoded: Boolean): OverlayBakeResult? =
        if (!decoded) OverlayBakeResult.Failure(OverlayBakeResult.Stage.DECODE) else null

    fun onTransformed(transformed: Boolean): OverlayBakeResult? =
        if (!transformed) OverlayBakeResult.Failure(OverlayBakeResult.Stage.TRANSFORM) else null

    fun onCompressed(compressOk: Boolean, tempLength: Long): OverlayBakeResult? =
        if (!compressOk || tempLength <= 0L) OverlayBakeResult.Failure(OverlayBakeResult.Stage.COMPRESS) else null

    fun onTempPresent(exists: Boolean): OverlayBakeResult? =
        if (!exists) OverlayBakeResult.Failure(OverlayBakeResult.Stage.MISSING_TEMP) else null

    fun onReplaced(deleteOk: Boolean, renameOk: Boolean): OverlayBakeResult? =
        if (!deleteOk || !renameOk) OverlayBakeResult.Failure(OverlayBakeResult.Stage.RENAME) else null

    fun onVerified(redecodeOk: Boolean): OverlayBakeResult? =
        if (!redecodeOk) OverlayBakeResult.Failure(OverlayBakeResult.Stage.COMPRESS) else null
}
