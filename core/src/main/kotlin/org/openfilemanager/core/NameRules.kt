package org.openfilemanager.core

enum class NameProblem { EMPTY, RESERVED, TOO_LONG, FORBIDDEN_CHAR, TRAILING_DOT_OR_SPACE }

object NameRules {
    const val MAX_NAME_BYTES = 255
    private const val FAT_FORBIDDEN = "\\:*?\"<>|"

    fun problem(name: String, strictFat: Boolean = true): NameProblem? {
        if (name.isBlank()) return NameProblem.EMPTY
        if (name == "." || name == "..") return NameProblem.RESERVED
        if (name.toByteArray(Charsets.UTF_8).size > MAX_NAME_BYTES) return NameProblem.TOO_LONG
        if (name.any { it == '/' || it == '\u0000' || it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }) return NameProblem.FORBIDDEN_CHAR
        if (strictFat) {
            if (name.any { it in FAT_FORBIDDEN }) return NameProblem.FORBIDDEN_CHAR
            if (name.last() == '.' || name.last() == ' ') return NameProblem.TRAILING_DOT_OR_SPACE
        }
        return null
    }

    fun isValid(name: String, strictFat: Boolean = true): Boolean = problem(name, strictFat) == null

    fun uniqueName(
        base: String,
        maxTries: Int = 100_000,
        stripExtension: Boolean = true,
        clashes: (String) -> Boolean
    ): String {
        if (!clashes(base)) return base
        val dot = if (stripExtension) extensionDotOf(base) else -1
        val stem = if (dot > 0) base.substring(0, dot) else base
        val ext = if (dot > 0) base.substring(dot) else ""
        var n = 1
        while (n <= maxTries) {
            val candidate = fitNameBytes(stem, " ($n)", ext)
            if (!clashes(candidate)) return candidate
            n++
        }
        return fitNameBytes(stem, " ($maxTries)", ext)
    }

    /**
     * Fits `stem + suffix + ext` into [MAX_NAME_BYTES], truncating only [stem]:
     * the uniqueness suffix and the extension must always survive.
     */
    private fun fitNameBytes(stem: String, suffix: String, ext: String): String {
        val tail = suffix + ext
        val tailBytes = tail.toByteArray(Charsets.UTF_8).size
        val head = if (stem.toByteArray(Charsets.UTF_8).size + tailBytes <= MAX_NAME_BYTES) {
            stem
        } else {
            var cut = stem.length
            while (cut > 0) {
                // Never split a surrogate pair; keep at least one char of the stem.
                if (cut > 1 && Character.isHighSurrogate(stem[cut - 1])) cut--
                if (stem.substring(0, cut).toByteArray(Charsets.UTF_8).size + tailBytes <= MAX_NAME_BYTES) break
                cut--
            }
            stem.substring(0, cut)
        }
        // No stem prefix fits: keep as much of the tail as the limit allows.
        return if (head.isEmpty()) truncateUtf8(tail, MAX_NAME_BYTES) else head + tail
    }

    private fun truncateUtf8(value: String, maxBytes: Int): String {
        var end = value.length
        while (end > 0 && value.substring(0, end).toByteArray(Charsets.UTF_8).size > maxBytes) {
            end--
            if (end > 0 && Character.isHighSurrogate(value[end - 1])) end--
        }
        return value.substring(0, end)
    }

    private fun extensionDotOf(base: String): Int {
        val last = base.lastIndexOf('.')
        if (last <= 0) return last
        val compound = listOf(".tar.gz", ".tar.xz", ".tar.bz2")
            .firstOrNull { base.endsWith(it, ignoreCase = true) && base.length > it.length }
        return if (compound != null) base.length - compound.length else last
    }

    /**
     * Extension of [name] without the leading dot (raw case). A name whose
     * only dot is the first character (".gitignore", ".mp3") is a hidden
     * file with NO extension: treating that suffix as one would route
     * ".mp3" to the player or show it with an MP3 kind badge (M5).
     */
    fun extensionOf(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return ""
        return name.substring(dot + 1)
    }
}
