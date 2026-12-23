package org.openfilemanager.app.ui.feature.browser

internal object DialogRestorePolicy {
    private val SELF_CONTAINED = setOf("name", "sort", "create", "openas", "details")

    fun canRestore(kind: String, compress: Boolean, renameRequested: Boolean, renameResolved: Boolean): Boolean = when {
        kind !in SELF_CONTAINED -> false
        kind == "name" && compress -> false
        kind == "name" && renameRequested && !renameResolved -> false
        else -> true
    }
}
