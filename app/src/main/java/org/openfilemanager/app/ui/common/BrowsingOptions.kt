package org.openfilemanager.app.ui.common

import org.openfilemanager.core.FolderSort

interface BrowsingOptions {
    fun setHidden(hidden: Boolean)

    fun setGrid(grid: Boolean)

    fun setSort(sort: FolderSort)

    fun reload()

    fun isHidden(): Boolean
}
