package org.openfilemanager.app.ui.feature.home

import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.uiStartAlign
import android.os.Environment
import android.os.StatFs
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.SdStorage
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.withContext
import org.openfilemanager.app.R
import org.openfilemanager.app.media.LibraryTab
import org.openfilemanager.app.media.MediaAccessState
import org.openfilemanager.app.media.MediaKind
import org.openfilemanager.app.media.MediaPermissions
import org.openfilemanager.app.platform.StorageRoot
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.ui.common.LocalOpenDrawer
import org.openfilemanager.ui.components.BorderedIcon
import org.openfilemanager.ui.components.OfmCard
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmLinearProgress
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.layout.OfmScaffold
import org.openfilemanager.ui.layout.OfmTopBar
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import java.io.File

@Composable
fun HomeScreen(
    storage: org.openfilemanager.app.platform.StorageRepository,
    onOpenFolder: (File) -> Unit,
    onOpenMedia: (LibraryTab) -> Unit,
    bottomBar: @Composable () -> Unit
) {
    val ctx = LocalContext.current
    val storageRoots by produceState(emptyList<StorageRoot>(), Unit) {
        value = withContext(AppDispatchers.io) { storage.roots() }
    }
    val primary = storageRoots.firstOrNull()
    val rootFile: File = primary?.path?.toFile() ?: Environment.getExternalStorageDirectory()
    val rootLabel: String = primary?.label ?: stringResource(R.string.ui_internal_storage)
    var resumeTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumeTick++ }
    val space by produceState(0L to 0L, rootFile.path, resumeTick) {
        value = withContext(AppDispatchers.io) {
            runCatching { StatFs(rootFile.path).let { it.totalBytes to it.availableBytes } }.getOrDefault(0L to 0L)
        }
    }
    val total = space.first
    val free = space.second
    // With limited media access the Downloads category is hidden: it can
    // neither list all downloads nor open them reliably.
    // Hidden until the off-main permission check answers.
    val limitedAccess by produceState(true, resumeTick) {
        value = withContext(AppDispatchers.io) {
            MediaPermissions.stateFor(ctx, MediaKind.IMAGES) == MediaAccessState.LIMITED
        }
    }

    OfmScaffold(
        topBar = {
            OfmTopBar(
                title = stringResource(R.string.app_name),
                navigationIcon = {
                    OfmIconButton(LocalOpenDrawer.current) {
                        OfmIcon(Icons.Outlined.Menu, stringResource(R.string.drawer_menu))
                    }
                }
            )
        },
        bottomBar = bottomBar
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(bottom = Spacing.xl)) {
            item {
                StorageCard(Icons.Outlined.Storage, rootLabel, total, free) { onOpenFolder(rootFile) }
            }
            storageRoots.drop(1).forEach { root ->
                item(key = root.path.toString()) {
                    SecondaryStorageCard(root, resumeTick) { onOpenFolder(root.path.toFile()) }
                }
            }
            item { SectionTitle(stringResource(R.string.ui_quick_access)) }
            item {
                val cats = buildList {
                    if (!limitedAccess) {
                        add(Cat(Icons.Outlined.Download, R.string.ui_downloads) { onOpenFolder(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)) })
                    }
                    add(Cat(Icons.Outlined.Image, R.string.ui_images) { onOpenMedia(LibraryTab.IMAGES) })
                    add(Cat(Icons.Outlined.VideoLibrary, R.string.ui_videos) { onOpenMedia(LibraryTab.VIDEOS) })
                    add(Cat(Icons.Outlined.MusicNote, R.string.ui_music) { onOpenMedia(LibraryTab.AUDIO) })
                    add(Cat(Icons.Outlined.Description, R.string.ui_documents) { onOpenMedia(LibraryTab.DOCUMENTS) })
                    add(Cat(Icons.Outlined.Android, R.string.ui_apps) { onOpenMedia(LibraryTab.APK) })
                }
                // Two cards per row; the column sizes to its content, so no
                // fixed grid height is needed.
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = Dim.Gutter),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md)
                ) {
                    cats.chunked(2).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                            row.forEach { c -> CategoryCard(c, Modifier.weight(1f)) }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

private data class Cat(val icon: ImageVector, val label: Int, val onClick: () -> Unit)

/** Removable or secondary volume card above the quick-access section. */
@Composable
private fun SecondaryStorageCard(root: StorageRoot, resumeTick: Int, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val space by produceState(0L to 0L, root.path.toString(), resumeTick) {
        value = withContext(AppDispatchers.io) {
            runCatching { StatFs(root.path.toString()).let { it.totalBytes to it.availableBytes } }.getOrDefault(0L to 0L)
        }
    }
    val icon = if (root.isRemovable) Icons.Outlined.SdStorage else Icons.Outlined.Storage
    StorageCard(icon, root.label, space.first, space.second, onOpen)
}

/** One volume. While [total] is still 0 the figures are withheld instead of reading 0 %. */
@Composable
private fun StorageCard(icon: ImageVector, label: String, total: Long, free: Long, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val usedFraction = if (total > 0) (total - free).toFloat() / total else 0f
    OfmCard(
        Modifier.fillMaxWidth().padding(horizontal = Dim.Gutter, vertical = Spacing.sm),
        onClick = onOpen,
        shape = OfmTheme.shapes.lg,
        color = OfmTheme.colors.surface
    ) {
        Column(Modifier.padding(Spacing.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OfmIcon(icon, null, tint = OfmTheme.colors.accent, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(Spacing.md))
                Column(Modifier.weight(1f)) {
                    OfmText(
                        BidiText.wrap(label), style = OfmTheme.typography.itemTitle,
                        textAlign = uiStartAlign(), modifier = Modifier.fillMaxWidth()
                    )
                    if (total > 0) {
                        OfmText(
                            stringResource(
                                R.string.ui_used_free,
                                Formatter.formatShortFileSize(ctx, total - free),
                                Formatter.formatShortFileSize(ctx, free)
                            ),
                            style = OfmTheme.typography.body,
                            color = OfmTheme.colors.textSecondary
                        )
                    }
                }
                if (total > 0) {
                    OfmText(
                        "\u2066${(usedFraction * 100).toInt()}%\u2069",
                        style = OfmTheme.typography.mono, color = OfmTheme.colors.accent
                    )
                }
            }
            Spacer(Modifier.height(Spacing.lg))
            // Indeterminate until StatFs answers, so the card does not change height.
            OfmLinearProgress(
                progress = if (total > 0) usedFraction else null,
                modifier = Modifier.fillMaxWidth(),
                trackColor = OfmTheme.colors.surfaceHighest
            )
        }
    }
}

@Composable
private fun CategoryCard(c: Cat, modifier: Modifier) {
    OfmCard(
        modifier, onClick = c.onClick, shape = OfmTheme.shapes.md,
        color = OfmTheme.colors.surface
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = Dim.HomeCard).padding(
                horizontal = Spacing.lg,
                vertical = Spacing.sm
            ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BorderedIcon(c.icon, tint = OfmTheme.colors.accent)
            Spacer(Modifier.width(Spacing.md))
            OfmText(stringResource(c.label), style = OfmTheme.typography.itemTitle, maxLines = 2)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    OfmText(
        text, style = OfmTheme.typography.label, color = OfmTheme.colors.accent,
        textAlign = uiStartAlign(),
        modifier = Modifier.fillMaxWidth().padding(
            start = Dim.Gutter + Spacing.xs,
            end = Dim.Gutter,
            top = Spacing.lg,
            bottom = Spacing.sm
        )
    )
}
