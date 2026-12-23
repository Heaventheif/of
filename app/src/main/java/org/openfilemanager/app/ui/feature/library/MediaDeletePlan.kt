package org.openfilemanager.app.ui.feature.library

import org.openfilemanager.app.media.MediaItem

data class MediaDeletePlan(
    val paths: List<String>,
    val removableIds: Set<String>,
    val skippedCount: Int
) {
    companion object {
        fun of(media: List<MediaItem>, selection: Set<String>): MediaDeletePlan =
            ofPairs(media.map { it.idKey to it.dataPath }, selection)

        fun ofPairs(items: List<Pair<String, String?>>, selection: Set<String>): MediaDeletePlan {
            val paths = ArrayList<String>(selection.size)
            val removableIds = HashSet<String>(selection.size)
            var skipped = 0
            for ((idKey, dataPath) in items) {
                if (idKey !in selection) continue
                if (dataPath.isNullOrBlank()) {
                    skipped++
                } else {
                    paths += dataPath
                    removableIds += idKey
                }
            }
            return MediaDeletePlan(paths, removableIds, skipped)
        }
    }
}
