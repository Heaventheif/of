package org.openfilemanager.ops
import org.openfilemanager.core.OpJournal
import org.openfilemanager.core.OpKind
import java.nio.file.Paths

fun opIdOf(request: OpRequest): String = when (request) {
    is OpRequest.Copy -> request.opId
    is OpRequest.Move -> request.opId
    is OpRequest.Delete -> request.opId
    is OpRequest.Resume -> request.opId
    is OpRequest.Compress -> request.opId
    is OpRequest.Extract -> request.opId
}

fun kindOf(request: OpRequest, journal: OpJournal): OpKind? = when (request) {
    is OpRequest.Copy -> OpKind.COPY
    is OpRequest.Move -> OpKind.MOVE
    is OpRequest.Delete -> OpKind.DELETE
    is OpRequest.Compress -> OpKind.COMPRESS
    is OpRequest.Extract -> OpKind.EXTRACT
    is OpRequest.Resume ->
        runCatching { journal.ops().firstOrNull { it.id == request.opId }?.kind }.getOrNull()
}

fun OpRequest.toStoredOpRequest(): StoredOpRequest? = when (this) {
    is OpRequest.Copy -> StoredOpRequest(
        PendingRequestStore.KIND_COPY,
        sources.map { it.toString() }, targetDir.toString()
    )
    is OpRequest.Move -> StoredOpRequest(
        PendingRequestStore.KIND_MOVE,
        sources.map { it.toString() }, targetDir.toString()
    )
    is OpRequest.Delete -> StoredOpRequest(
        PendingRequestStore.KIND_DELETE,
        sources.map { it.toString() }, null
    )
    is OpRequest.Compress -> StoredOpRequest(
        PendingRequestStore.KIND_COMPRESS,
        sources.map { it.toString() }, targetDir.toString(),
        extra = targetName
    )
    is OpRequest.Extract -> StoredOpRequest(
        PendingRequestStore.KIND_EXTRACT,
        listOf(archive.toString()), targetDir.toString(),
        extra = encodeExtractExtra(charsetName, placeDirectly),
        selected = selected
    )
    is OpRequest.Resume -> null
}

fun StoredOpRequest.toOpRequest(opId: String): OpRequest? {
    if (kind == PendingRequestStore.KIND_DELETE) {
        return OpRequest.Delete(paths.map { Paths.get(it) }, opId)
    }
    if (kind == PendingRequestStore.KIND_COMPRESS) {
        val dir = target ?: return null
        return OpRequest.Compress(paths.map { Paths.get(it) }, Paths.get(dir), extra ?: "", opId)
    }
    if (kind == PendingRequestStore.KIND_EXTRACT) {
        val dir = target ?: return null
        return OpRequest.Extract(
            Paths.get(paths.first()), Paths.get(dir),
            decodeExtractCharset(extra), selected, opId, decodeExtractDirect(extra)
        )
    }
    val dir = target ?: return null
    return when (kind) {
        PendingRequestStore.KIND_COPY -> OpRequest.Copy(paths.map { Paths.get(it) }, Paths.get(dir), opId)
        PendingRequestStore.KIND_MOVE -> OpRequest.Move(paths.map { Paths.get(it) }, Paths.get(dir), opId)
        else -> null
    }
}

fun encodeExtractExtra(charsetName: String, direct: Boolean): String =
    if (direct) "$charsetName#direct" else charsetName

fun decodeExtractCharset(extra: String?): String =
    extra?.substringBefore('#')?.ifBlank { null } ?: Charsets.UTF_8.name()

fun decodeExtractDirect(extra: String?): Boolean = extra?.endsWith("#direct") == true
