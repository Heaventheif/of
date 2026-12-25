package org.openfilemanager.core

import java.security.MessageDigest

object PathRedactor {

    /**
     * Absolute-path prefixes that mark the start of a real path in a log
     * message: the platform storage trees plus whatever private roots the
     * caller passes in (filesDir, cacheDir, ...).
     */
    private val BUILTIN_ROOTS = listOf("/storage/", "/sdcard/", "/data/")

    // The lookbehind keeps us out of URLs: "https://x" must not match at
    // the "s:/" inside it. Path separators (and spaces inside a component)
    // are matched; the final component stops at whitespace so trailing prose
    // survives. Apostrophes are part of a name ("Ahmed's file"), so only a
    // double quote ends a path.
    private val windowsPath = Regex(
        """(?<![A-Za-z0-9])[A-Za-z]:[\\/](?:[^\\/"`\n\r\t]*[\\/])*[^\\/"`\n\r\t\s]*"""
    )

    fun token(path: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(path.toByteArray(Charsets.UTF_8))
        return "#" + digest.take(6).joinToString("") { "%02x".format(it) }
    }

    /**
     * Redacts Windows drive paths and whole absolute paths that begin with a
     * known root. An absolute path runs from its root up to the end of the
     * line or the next quote character, tolerating spaces inside names.
     * Relative fragments such as `and/or` and URLs are left alone: they do
     * not start with a root prefix.
     *
     * @param roots extra absolute directory paths (app-private dirs, external
     * storage roots) that should be treated as path starts.
     */
    fun redact(message: String, roots: List<String> = emptyList()): String {
        val one = windowsPath.replace(message) { token(it.value) }
        val prefixes = (BUILTIN_ROOTS + roots)
            .map { it.trimEnd('/') + "/" }
            .filter { it != "/" }
            .distinct()
        var out = one
        for (prefix in prefixes) {
            // The lookbehind keeps us from starting inside a URL
            // (https://...) or inside a word; the body runs to end of line or
            // the next quote, whichever comes first.
            val pattern = Regex(
                "(?<![A-Za-z0-9:])" + Regex.escape(prefix) + """[^\n"]*"""
            )
            out = pattern.replace(out) { token(it.value) }
        }
        return out
    }
}
