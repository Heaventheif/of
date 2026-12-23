package org.openfilemanager.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Redaction must cover WHOLE absolute paths: names with spaces must not leak
 * (the old whitespace-splitting redactor kept "Documents" and "file.pdf"
 * readable), while relative fragments like "and/or" and URLs stay untouched.
 */
class PathRedactorTest {

    private val appRoots = listOf(
        "/data/user/0/org.openfilemanager.app/files",
        "/data/user/0/org.openfilemanager.app/cache",
    )

    @Test
    fun `names with spaces are fully redacted`() {
        val red = PathRedactor.redact(
            "open failed for /storage/emulated/0/My Documents/secret file.pdf", appRoots
        )
        assertFalse(red.contains("secret"), "file name must not survive: $red")
        assertFalse(red.contains("Documents"), "directory name must not survive: $red")
        assertFalse(red.contains("emulated"), "root path must not survive: $red")
        assertTrue(red.contains("#"))
        assertTrue(red.startsWith("open failed for #"))
    }

    @Test
    fun `arabic names with spaces are fully redacted`() {
        val red = PathRedactor.redact(
            "تعذّر فتح \"/storage/emulated/0/مجلد شخصي/ملف سري.pdf\" على الجهاز", appRoots
        )
        assertFalse(red.contains("ملف سري"), "arabic file name must not survive: $red")
        assertFalse(red.contains("مجلد"), "arabic directory name must not survive: $red")
        assertFalse(red.contains("emulated"))
        assertTrue(red.endsWith("على الجهاز"), "text after the quoted path survives: $red")
    }

    @Test
    fun `unquoted path runs to end of line - nothing after it leaks`() {
        val red = PathRedactor.redact(
            "تعذّر فتح /storage/emulated/0/مجلد شخصي/ملف سري.pdf على الجهاز", appRoots
        )
        assertFalse(red.contains("ملف سري"))
        assertFalse(red.contains("مجلد"))
        assertFalse(red.contains("على"), "over-redaction to end of line is the specified behavior: $red")
        assertEquals("تعذّر فتح ", red.substringBefore("#"))
    }

    @Test
    fun `quoted paths stop at the closing quote`() {
        val red = PathRedactor.redact(
            """copy "/storage/emulated/0/My Docs/a b.txt" -> "/sdcard/Backup/c d.txt" done""", appRoots
        )
        assertFalse(red.contains("a b.txt"))
        assertFalse(red.contains("c d.txt"))
        assertTrue(red.contains("->"))
        assertTrue(red.endsWith("done"))
        assertEquals(2, Regex("#[0-9a-f]{12}").findAll(red).count(), "exactly two tokens expected: $red")
    }

    @Test
    fun `relative fragments and urls are not redacted`() {
        val msg = "and/or maybe https://example.com/x/y and /etc-like text ok"
        val red = PathRedactor.redact(msg, appRoots)
        assertEquals(msg, red, "nothing in this line is an absolute rooted path")
    }

    @Test
    fun `stack trace lines survive without mangling`() {
        val trace = "at java.io.File.delete(File.java:123)\n" +
            "at org.openfilemanager.core.FileOpEngine.copy(FileOpEngine.kt:88)"
        val red = PathRedactor.redact(trace, appRoots)
        assertEquals(trace, red)
    }

    @Test
    fun `stack trace line with a rooted path redacts only the path`() {
        val traceLine = "at org.openfilemanager.app.Foo.bar(Foo.kt:1)"
        val pathLine = "cannot read /data/user/0/org.openfilemanager.app/files/x y.txt"
        val red = PathRedactor.redact("$traceLine\n$pathLine", appRoots)
        assertTrue(red.contains(traceLine), "trace line untouched")
        assertFalse(red.contains("x y.txt"))
        assertFalse(red.contains("files/x"))
    }

    @Test
    fun `windows drive paths are still redacted`() {
        val red = PathRedactor.redact("entry C:\\Users\\me\\doc.pdf in archive")
        assertFalse(red.contains("Users"))
        assertFalse(red.contains("doc.pdf"), "the whole path must be redacted: $red")
        assertFalse(red.contains("\\me"), "mid-path segments must not leak: $red")
        assertTrue(red.contains("in archive"), "trailing prose survives: $red")
    }

    @Test
    fun `redaction is stable per path and token shape is fixed`() {
        val a = PathRedactor.token("/storage/emulated/0/x")
        val b = PathRedactor.token("/storage/emulated/0/x")
        assertEquals(a, b)
        assertTrue(Regex("#[0-9a-f]{12}").matches(a))
    }
}
