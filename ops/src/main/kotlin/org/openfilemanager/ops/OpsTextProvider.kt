package org.openfilemanager.ops

/**
 * Localized strings the pure-JVM ops layer needs, implemented in `:app`.
 * Keeps `:ops` free of Android/`R` references.
 */
interface OpsTextProvider {

    /** Resolve a journal record message (legacy string or typed code) to text. */
    fun resolveRecordMessage(raw: String): String

    fun recoveryFailed(detail: String): String

    fun replaceBackupRestored(): String

    fun replaceBackupKept(): String
}
