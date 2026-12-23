package org.openfilemanager.app.ui.feature.home

import org.openfilemanager.core.AppDispatchers
import kotlinx.coroutines.withContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableIntStateOf
import android.os.Environment
import androidx.compose.material.icons.outlined.Menu
import android.os.StatFs
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.SdStorage
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.io.File
import org.openfilemanager.app.media.LibraryTab
import org.openfilemanager.app.media.MediaAccessState
import org.openfilemanager.app.media.MediaKind
import org.openfilemanager.app.media.MediaPermissions
import org.openfilemanager.app.R
import org.openfilemanager.ui.components.BorderedIcon
import org.openfilemanager.app.platform.StorageRoot
import org.openfilemanager.ui.common.LocalOpenDrawer
import org.openfilemanager.ui.theme.Dim
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@OptIn(ExperimentalMaterial3Api::class)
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
    val limitedAccess = MediaPermissions.stateFor(ctx, MediaKind.IMAGES) == MediaAccessState.LIMITED
    val usedFraction = if (total > 0) (total - free).toFloat() / total else 0f

    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                navigationIcon = {
                    androidx.compose.material3.IconButton(LocalOpenDrawer.current) {
                        Icon(Icons.Outlined.Menu, stringResource(R.string.drawer_menu))
                    }
                },
                scrollBehavior = scroll
            )
        },
        bottomBar = bottomBar
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Card(
                    Modifier.fillMaxWidth().padding(horizontal = Dim.Gutter, vertical = 8.dp)
                        .clickable { onOpenFolder(rootFile) },
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Storage, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(rootLabel, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    stringResource(R.string.ui_used_free, Formatter.formatShortFileSize(ctx, total - free), Formatter.formatShortFileSize(ctx, free)),
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text("${(usedFraction * 100).toInt()}%", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                        }
                        Spacer(Modifier.height(16.dp))
                        LinearProgressIndicator(
                            progress = { usedFraction }, modifier = Modifier.fillMaxWidth().height(6.dp),
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                        )
                    }
                }
            }
            item { SectionTitle(stringResource(R.string.ui_quick_access)) }
            storageRoots.drop(1).forEach { root ->
                item(key = root.path.toString()) {
                    val space by produceState(0L to 0L, root.path.toString(), resumeTick) {
                        value = withContext(AppDispatchers.io) {
                            runCatching { StatFs(root.path.toString()).let { it.totalBytes to it.availableBytes } }.getOrDefault(0L to 0L)
                        }
                    }
                    Card(
                        Modifier.fillMaxWidth().padding(horizontal = Dim.Gutter, vertical = 8.dp)
                            .clickable { onOpenFolder(root.path.toFile()) },
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (root.isRemovable) Icons.Outlined.SdStorage else Icons.Outlined.Storage, null,
                                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp)
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(root.label, style = MaterialTheme.typography.titleMedium)
                                    if (space.first > 0) {
                                        Text(
                                            stringResource(
                                                R.string.ui_used_free,
                                                Formatter.formatShortFileSize(ctx, space.first - space.second),
                                                Formatter.formatShortFileSize(ctx, space.second)
                                            ),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Text(
                                    "${if (space.first > 0) (((space.first - space.second).toFloat() / space.first) * 100).toInt() else 0}%",
                                    style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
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
                androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                    columns = androidx.compose.foundation.lazy.grid.GridCells.Adaptive(160.dp),
                    modifier = Modifier.fillMaxWidth().height(((cats.size + 1) / 2 * 84).dp),
                    contentPadding = PaddingValues(horizontal = Dim.Gutter),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(cats.size) { i -> CategoryCard(cats[i], Modifier) }
                }
            }
        }
    }
}

private data class Cat(val icon: ImageVector, val label: Int, val onClick: () -> Unit)

@Composable
private fun CategoryCard(c: Cat, modifier: Modifier) {
    Card(
        modifier.height(Dim.HomeCard).clickable(onClick = c.onClick), shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            BorderedIcon(c.icon, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(c.label), style = MaterialTheme.typography.titleMedium, maxLines = 1)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = Dim.Gutter + 4.dp, end = Dim.Gutter, top = 16.dp, bottom = 6.dp)
    )
}
