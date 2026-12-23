package org.openfilemanager.core

import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.UUID

class VerificationFailedException(message: String) : IOException(message)

class SourceNotDeletedException(message: String, cause: Throwable? = null) : IOException(message, cause)

class CopyResult(val bytes: Long, val sha256: ByteArray)

object AtomicIO {
    private const val BUFFER_SIZE = 1 shl 20
    private const val MIN_BUFFER_SIZE = 8 shl 10
    private const val TRANSFER_CHUNK = 8L shl 20

    internal fun tempSibling(target: Path): Path = target.resolveSibling(".fm-tmp-" + UUID.randomUUID())

    /**
     * Receives a report that an fsync could not be performed (typical on
     * FAT/exFAT/FUSE mounts), so the caller/journal can record that
     * durability is not guaranteed. The operation itself must NOT fail
     * because of it.
     */
    fun interface FsyncWarning {
        fun onFsyncNotGuaranteed(what: String, error: Exception)
    }

    /** @return true when the directory sync ran, false when it could not. */
    internal fun fsyncDirectory(dir: Path?, onWarning: FsyncWarning? = null): Boolean {
        if (dir == null) return false
        return try {
            FileChannel.open(dir, StandardOpenOption.READ).use { it.force(true) }
            true
        } catch (e: IOException) {
            onWarning?.onFsyncNotGuaranteed("directory $dir", e)
            false
        } catch (e: UnsupportedOperationException) {
            onWarning?.onFsyncNotGuaranteed("directory $dir", e)
            false
        } catch (e: SecurityException) {
            onWarning?.onFsyncNotGuaranteed("directory $dir", e)
            false
        }
    }

    /** @return true when the file sync ran, false when it could not. */
    internal fun fsyncFile(file: Path, onWarning: FsyncWarning? = null): Boolean {
        return try {
            FileChannel.open(file, StandardOpenOption.WRITE).use { it.force(true) }
            true
        } catch (e: IOException) {
            onWarning?.onFsyncNotGuaranteed("file $file", e)
            false
        } catch (e: UnsupportedOperationException) {
            onWarning?.onFsyncNotGuaranteed("file $file", e)
            false
        } catch (e: SecurityException) {
            onWarning?.onFsyncNotGuaranteed("file $file", e)
            false
        }
    }

    /** Syncs every file, then every directory bottom-up. @return true when every sync ran. */
    internal fun fsyncTree(root: Path, onWarning: FsyncWarning? = null): Boolean {
        var allSynced = true
        val dirs = ArrayList<Path>()
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isRegularFile && !fsyncFile(file, onWarning)) allSynced = false
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                dirs.add(dir)
                return FileVisitResult.CONTINUE
            }
        })
        dirs.forEach { if (!fsyncDirectory(it, onWarning)) allSynced = false }
        return allSynced
    }

    private fun bufferFor(fileSize: Long): Int =
        fileSize.coerceAtMost(BUFFER_SIZE.toLong()).toInt().coerceAtLeast(MIN_BUFFER_SIZE)

    fun atomicWrite(target: Path, onWarning: FsyncWarning? = null, write: (OutputStream) -> Unit) {
        val tmp = tempSibling(target)
        try {
            FileChannel.open(
                tmp,
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE
            ).use { ch ->
                write(Channels.newOutputStream(ch))
                try {
                    ch.force(true)
                } catch (e: IOException) {
                    onWarning?.onFsyncNotGuaranteed("file $tmp", e)
                } catch (e: UnsupportedOperationException) {
                    onWarning?.onFsyncNotGuaranteed("file $tmp", e)
                }
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            }
            fsyncDirectory(target.parent, onWarning)
        } catch (t: Throwable) {
            runCatching { Files.deleteIfExists(tmp) }
            throw t
        }
    }

    fun copyAtomic(
        src: Path,
        dst: Path,
        replace: Boolean = false,
        hash: Boolean = false,
        onProgress: (Long) -> Unit = {},
        checkCancelled: () -> Unit = {},
        preserveModifiedTime: Boolean = false
    ): CopyResult {
        if (!Files.exists(src, LinkOption.NOFOLLOW_LINKS)) throw java.nio.file.NoSuchFileException(src.toString())
        if (Files.isSymbolicLink(src)) throw IOException("symbolic-link source is not accepted: $src")
        if (Files.isDirectory(src, LinkOption.NOFOLLOW_LINKS)) throw IOException("copyAtomic accepts files only: $src")
        if (!replace && Files.exists(dst, LinkOption.NOFOLLOW_LINKS)) throw FileAlreadyExistsException(dst.toString())
        val tmp = tempSibling(dst)
        try {
            val digest = if (hash) MessageDigest.getInstance("SHA-256") else null
            var copied = 0L
            FileChannel.open(src, StandardOpenOption.READ).use { input ->
                FileChannel.open(tmp, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { output ->
                    if (digest != null) {
                        val buf = ByteBuffer.allocate(bufferFor(input.size()))
                        while (true) {
                            checkCancelled()
                            buf.clear()
                            val n = input.read(buf)
                            if (n < 0) break
                            buf.flip()
                            digest.update(buf.duplicate())
                            while (buf.hasRemaining()) output.write(buf)
                            copied += n
                            onProgress(copied)
                        }
                    } else {
                        val size = input.size()
                        var pos = 0L
                        while (pos < size) {
                            checkCancelled()
                            val n = input.transferTo(pos, minOf(TRANSFER_CHUNK, size - pos), output)
                            if (n <= 0L) throw IOException("copy stalled at $pos of $size")
                            pos += n
                            copied = pos
                            onProgress(copied)
                        }
                        if (input.size() != size) throw IOException("source changed during copy")
                    }
                    output.force(true)
                }
            }
            if (preserveModifiedTime) copyModifiedTime(src, tmp)
            checkCancelled()
            if (replace) {
                moveAtomicOrFallback(tmp, dst, replace = true)
            } else {
                moveNoReplace(tmp, dst)
            }
            fsyncDirectory(dst.parent)
            return CopyResult(copied, digest?.digest() ?: ByteArray(0))
        } catch (t: Throwable) {
            runCatching { Files.deleteIfExists(tmp) }
            throw t
        }
    }

    private fun copyModifiedTime(src: Path, target: Path) {
        try {
            val modified = Files.getLastModifiedTime(src, LinkOption.NOFOLLOW_LINKS)
            Files.setLastModifiedTime(target, modified)
        } catch (_: IOException) {
        } catch (_: UnsupportedOperationException) {
        }
    }

    internal fun moveAtomicOrFallback(src: Path, dst: Path, replace: Boolean) {
        try {
            val options = if (replace) {
                arrayOf(StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } else {
                arrayOf(StandardCopyOption.ATOMIC_MOVE)
            }
            Files.move(src, dst, *options)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            if (replace) {
                Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING)
            } else {
                moveNoReplace(src, dst)
            }
        }
    }

    fun moveNoReplace(src: Path, dst: Path) {
        if (Files.exists(dst, LinkOption.NOFOLLOW_LINKS)) throw FileAlreadyExistsException(dst.toString())
        Files.move(src, dst)
        fsyncDirectory(src.parent)
        if (dst.parent != src.parent) fsyncDirectory(dst.parent)
    }

    fun sha256(path: Path): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { stream ->
            val buf = ByteArray(bufferFor(Files.size(path)))
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest()
    }

    fun moveVerified(
        src: Path,
        dst: Path,
        sameVolume: Boolean,
        replace: Boolean = false,
        onProgress: (Long) -> Unit = {},
        checkCancelled: () -> Unit = {},
        dropPageCache: (Path) -> Unit = {}
    ) {
        checkCancelled()
        if (!replace && Files.exists(dst, LinkOption.NOFOLLOW_LINKS)) throw FileAlreadyExistsException(dst.toString())
        if (sameVolume) {
            checkCancelled()
            if (replace) {
                moveAtomicOrFallback(src, dst, replace = true)
            } else {
                moveNoReplace(src, dst)
            }
            return
        }
        val before = sourceStamp(src)
        val staged = tempSibling(dst)
        try {
            val result = copyAtomic(
                src, staged, hash = true, onProgress = onProgress,
                checkCancelled = checkCancelled, preserveModifiedTime = true
            )
            dropPageCache(staged)
            if (!sha256(staged).contentEquals(result.sha256)) {
                throw VerificationFailedException("destination hash differs from source: $dst")
            }
            if (result.bytes != before.size || sourceStamp(src) != before) {
                throw IOException("source changed during copy: $src")
            }
            checkCancelled()
            if (replace) {
                moveAtomicOrFallback(staged, dst, replace = true)
            } else {
                moveNoReplace(staged, dst)
            }
            fsyncDirectory(dst.parent)
        } catch (t: Throwable) {
            runCatching { Files.deleteIfExists(staged) }
            throw t
        }
        checkCancelled()
        if (sourceStamp(src) != before) {
            // Keep the newer source; deleting it would lose data appended during the copy.
            throw SourceNotDeletedException(
                "source changed after verified copy, kept: $src", IOException("source changed")
            )
        }
        try {
            Files.delete(src)
        } catch (e: IOException) {
            throw SourceNotDeletedException("source not deleted after verified copy: $src (${e.message})", e)
        }
        tryOrNull { fsyncDirectory(src.parent) }
    }

    private data class SourceStamp(val size: Long, val modified: Long)

    private fun sourceStamp(path: Path): SourceStamp = SourceStamp(
        Files.size(path),
        Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis()
    )

    fun deleteTree(root: Path, checkCancelled: () -> Unit = {}) {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                checkCancelled()
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                checkCancelled()
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                checkCancelled()
                if (exc != null) throw exc
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }
}
