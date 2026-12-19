package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.LibraryFilter
import com.example.model.PlaybackState
import com.example.model.SavedPatchSummary
import com.example.ui.components.CategoryBadge
import com.example.ui.components.DeleteConfirmDialog
import com.example.ui.components.MiniWaveformCanvas
import com.example.ui.components.RenameRecipeDialog
import com.example.ui.components.categoryAccent
import com.example.ui.theme.MonoSmallStyle

private fun filterLabelRes(filter: LibraryFilter): Int = when (filter) {
    LibraryFilter.ALL -> R.string.cat_all
    LibraryFilter.FAVORITES -> R.string.cat_favorites
    LibraryFilter.VOICE -> R.string.cat_voice
    LibraryFilter.IMPACT -> R.string.cat_impact
    LibraryFilter.METAL -> R.string.cat_metal
    LibraryFilter.FOLEY -> R.string.cat_foley
    LibraryFilter.SYNTH -> R.string.cat_synth
    LibraryFilter.HYBRID -> R.string.cat_hybrid
}

@Composable
fun LibraryScreen(
    totalCount: Int,
    patches: List<SavedPatchSummary>,
    searchQuery: String,
    activeFilter: LibraryFilter,
    playback: PlaybackState,
    onSearchChange: (String) -> Unit,
    onFilterChange: (LibraryFilter) -> Unit,
    onImportAudio: () -> Unit,
    onOpenPatch: (Long) -> Unit,
    onQuickPlay: (Long) -> Unit,
    onToggleFavorite: (Long, Boolean) -> Unit,
    onRenamePatch: (Long, String) -> Unit,
    onDuplicatePatch: (Long) -> Unit,
    onDeletePatch: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    var renameTarget by remember { mutableStateOf<SavedPatchSummary?>(null) }
    var deleteTarget by remember { mutableStateOf<SavedPatchSummary?>(null) }

    renameTarget?.let { target ->
        RenameRecipeDialog(
            initialName = target.name,
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                onRenamePatch(target.id, newName)
                renameTarget = null
            },
        )
    }
    deleteTarget?.let { target ->
        DeleteConfirmDialog(
            patchName = target.name,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                onDeletePatch(target.id)
                deleteTarget = null
            },
        )
    }

    Box(modifier = modifier.fillMaxSize()) {
        BoxWithConstraints(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier.fillMaxSize(),
        ) {
            val columns = if (maxWidth >= 720.dp) 2 else 1
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 960.dp),
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.library_title),
                            style = MaterialTheme.typography.headlineSmall,
                            color = colors.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.library_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }

                if (totalCount > 0) {
                    item {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = onSearchChange,
                            placeholder = { Text(stringResource(R.string.library_search_hint)) },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { onSearchChange("") }) {
                                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cd_clear_search))
                                    }
                                }
                            },
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("library_search_input"),
                        )
                    }

                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(LibraryFilter.entries) { filter ->
                                FilterChip(
                                    selected = activeFilter == filter,
                                    onClick = { onFilterChange(filter) },
                                    label = { Text(stringResource(filterLabelRes(filter))) },
                                    modifier = Modifier.testTag("filter_${filter.name.lowercase()}"),
                                )
                            }
                        }
                    }
                }

                if (totalCount == 0) {
                    item {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 56.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.LibraryMusic,
                                contentDescription = null,
                                tint = colors.primary,
                                modifier = Modifier.size(48.dp),
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = stringResource(R.string.library_empty_title),
                                style = MaterialTheme.typography.titleLarge,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.library_empty_body),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                } else if (patches.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.library_no_match),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 40.dp),
                        )
                    }
                } else {
                    val rows = patches.chunked(columns)
                    items(rows.size) { rowIdx ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            rows[rowIdx].forEach { patch ->
                                val isPlaying = playback.isPlaying && playback.activeTag == "lib_${patch.id}"
                                PatchLibraryCard(
                                    patch = patch,
                                    isPlaying = isPlaying,
                                    onOpen = { onOpenPatch(patch.id) },
                                    onQuickPlay = { onQuickPlay(patch.id) },
                                    onToggleFavorite = { onToggleFavorite(patch.id, patch.isFavorite) },
                                    onRename = { renameTarget = patch },
                                    onDuplicate = { onDuplicatePatch(patch.id) },
                                    onDelete = { deleteTarget = patch },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(columns - rows[rowIdx].size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = onImportAudio,
            containerColor = colors.primary,
            contentColor = colors.onPrimary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .testTag("library_import_fab"),
        ) {
            Icon(
                imageVector = Icons.Filled.Add,
                contentDescription = stringResource(R.string.action_import_audio),
            )
        }
    }
}

@Composable
private fun PatchLibraryCard(
    patch: SavedPatchSummary,
    isPlaying: Boolean,
    onOpen: () -> Unit,
    onQuickPlay: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val (accent, _) = categoryAccent(patch.category)
    var menuOpen by remember { mutableStateOf(false) }

    Surface(
        onClick = onOpen,
        color = colors.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            width = if (isPlaying) 1.5.dp else 1.dp,
            color = if (isPlaying) colors.primary else colors.outlineVariant,
        ),
        modifier = modifier.testTag("patch_card_${patch.id}"),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = patch.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            R.string.library_card_meta,
                            patch.durationMs / 1000f,
                            patch.sizeBytes / 1024f,
                            patch.similarityPercent,
                        ),
                        style = MonoSmallStyle,
                        color = colors.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        imageVector = if (patch.isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = stringResource(if (patch.isFavorite) R.string.cd_unfavorite else R.string.cd_favorite),
                        tint = if (patch.isFavorite) colors.secondary else colors.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                FilledTonalIconButton(
                    onClick = onQuickPlay,
                    modifier = Modifier.testTag("patch_play_${patch.id}"),
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                        contentDescription = stringResource(R.string.cd_quick_play, patch.name),
                        tint = colors.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = stringResource(R.string.cd_card_menu, patch.name),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_rename)) },
                            leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                            onClick = { menuOpen = false; onRename() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_duplicate)) },
                            leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                            onClick = { menuOpen = false; onDuplicate() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_delete)) },
                            leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = colors.error) },
                            onClick = { menuOpen = false; onDelete() },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                CategoryBadge(patch.category)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(30.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.surfaceContainerLow)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                ) {
                    MiniWaveformCanvas(
                        waveform = patch.thumbnail,
                        color = accent.copy(alpha = 0.85f),
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}
