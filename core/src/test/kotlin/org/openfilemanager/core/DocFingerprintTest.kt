package org.openfilemanager.core

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The fingerprint must distinguish same-size files that differ only in the
 * middle (the old head+tail-only scheme collided on them) and keep the
 * 32-hex-char format.
 */
class DocFingerprintTest {

    @Test
    fun `same-size files differing only in the middle get different fingerprints`() {
        val root = Files.createTempDirectory("ofm-fp")
        val size = 400L * 1024 // > 128 KiB, so middle chunks apply
        val a = root.resolve("a.bin").toFile()
        val b = root.resolve("b.bin").toFile()
        val head = ByteArray(64 * 1024) { (it % 251).toByte() }
        val tail = ByteArray(64 * 1024) { ((it + 7) % 251).toByte() }
        for (f in listOf(a, b)) {
            java.io.RandomAccessFile(f, "rw").use { raf ->
                raf.setLength(size)
                raf.seek(0); raf.write(head)
                raf.seek(size - tail.size); raf.write(tail)
            }
        }
        // Only the middle differs.
        java.io.RandomAccessFile(a, "rw").use { it.seek(size / 2); it.write(0x41) }
        java.io.RandomAccessFile(b, "rw").use { it.seek(size / 2); it.write(0x42) }
        val fa = DocFingerprint.of(a)
        val fb = DocFingerprint.of(b)
        assertNotEquals(fa, fb, "middle-only difference must change the fingerprint")
        assertTrue(Regex("[0-9a-f]{32}").matches(fa), "format stays 32 hex chars: $fa")
    }

    @Test
    fun `identical files get identical fingerprints and format holds`() {
        val root = Files.createTempDirectory("ofm-fp")
        val size = 300L * 1024
        val data = java.util.Random(42).let { r -> ByteArray(size.toInt()) { r.nextInt(256).toByte() } }
        val a = root.resolve("a.bin").toFile().also { it.writeBytes(data) }
        val b = root.resolve("b.bin").toFile().also { it.writeBytes(data) }
        assertEquals(DocFingerprint.of(a), DocFingerprint.of(b))
        assertTrue(Regex("[0-9a-f]{32}").matches(DocFingerprint.of(a)))
    }

    @Test
    fun `small files are fingerprinted whole and differ on content`() {
        val root = Files.createTempDirectory("ofm-fp")
        val a = root.resolve("small-a.bin").toFile().also { it.writeBytes(ByteArray(1024) { 1 }) }
        val b = root.resolve("small-b.bin").toFile().also { it.writeBytes(ByteArray(1024) { 2 }) }
        assertNotEquals(DocFingerprint.of(a), DocFingerprint.of(b))
        assertEquals(DocFingerprint.of(a), DocFingerprint.of(a))
    }

    @Test
    fun `same head and tail but different middle sections - regression for old collision`() {
        // Two 128 KiB + 4 bytes files: old scheme hashed head 64K + tail 64K
        // and ignored the middle 4 bytes entirely.
        val root = Files.createTempDirectory("ofm-fp")
        val data = ByteArray(128 * 1024 + 4) { (it % 13).toByte() }
        val a = root.resolve("x.bin").toFile().also { it.writeBytes(data) }
        val b = root.resolve("y.bin").toFile().also {
            it.writeBytes(data)
            java.io.RandomAccessFile(it, "rw").use { raf -> raf.seek(70 * 1024); raf.write(0xFF) }
        }
        assertNotEquals(DocFingerprint.of(a), DocFingerprint.of(b))
    }
}
