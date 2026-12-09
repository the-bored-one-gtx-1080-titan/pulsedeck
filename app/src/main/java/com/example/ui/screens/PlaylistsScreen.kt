package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.remote.AiDiscoveryRepository
import com.example.data.remote.SyncedPlaylist
import com.example.ui.components.TrackArtwork
import com.example.viewmodel.SmartMixUiState
import com.example.viewmodel.SyncListState
import com.example.viewmodel.UnifiedTrack

@Composable
fun PlaylistsScreen(
    isExpandedScreen: Boolean,
    playlistsState: SyncListState<List<SyncedPlaylist>>,
    allTracks: List<UnifiedTrack>,
    smartMixState: SmartMixUiState,
    onCreatePlaylist: (String, String, String?) -> Unit,
    onCurateSmartMix: (String) -> Unit,
    onResetSmartMix: () -> Unit,
    onPlayPlaylist: (SyncedPlaylist) -> Unit,
    onPlayTrack: (UnifiedTrack, List<UnifiedTrack>) -> Unit,
    onRemoveTrackFromPlaylist: (SyncedPlaylist, String) -> Unit,
    onDeletePlaylist: (String) -> Unit
) {
    var selectedPlaylistId by remember { mutableStateOf<String?>(null) }
    var selectedCategoryFilter by remember { mutableStateOf("All") }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showSmartMixDialog by remember { mutableStateOf(false) }

    val playlists = (playlistsState as? SyncListState.Success)?.data.orEmpty()
    val selectedPlaylist = playlists.firstOrNull { it.id == selectedPlaylistId }
    val tracksById = remember(allTracks) { allTracks.associateBy { it.trackId } }

    if (!isExpandedScreen && selectedPlaylist != null) {
        BackHandler { selectedPlaylistId = null }
        PlaylistDetailPane(
            playlist = selectedPlaylist,
            tracks = selectedPlaylist.trackIds.mapNotNull { tracksById[it] },
            showBackButton = true,
            onBack = { selectedPlaylistId = null },
            onPlayAll = { onPlayPlaylist(selectedPlaylist) },
            onPlayTrack = { track, list -> onPlayTrack(track, list) },
            onRemoveTrack = { trackId -> onRemoveTrackFromPlaylist(selectedPlaylist, trackId) },
            onDeletePlaylist = {
                onDeletePlaylist(selectedPlaylist.id)
                selectedPlaylistId = null
            }
        )
    } else {
        Row(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .weight(if (isExpandedScreen) 0.48f else 1f)
                    .fillMaxHeight()
                    .padding(horizontal = 20.dp)
            ) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Playlists",
                        style = MaterialTheme.typography.headlineMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { showSmartMixDialog = true },
                            modifier = Modifier.testTag("open_smart_mix_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.smart_mix_cta))
                        }
                        IconButton(
                            onClick = { showCreateDialog = true },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("create_playlist_button")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Create playlist")
                        }
                    }
                }

                val categories = remember { listOf("All") + AiDiscoveryRepository.DEFAULT_CATEGORIES }
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    items(categories) { cat ->
                        FilterChip(
                            selected = selectedCategoryFilter == cat,
                            onClick = { selectedCategoryFilter = cat },
                            label = { Text(cat) }
                        )
                    }
                }

                when (playlistsState) {
                    is SyncListState.Loading -> {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    is SyncListState.Error -> {
                        Text(
                            text = playlistsState.message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    is SyncListState.Success -> {
                        val visiblePlaylists = playlists.filter {
                            selectedCategoryFilter == "All" ||
                                it.categoryTag.equals(selectedCategoryFilter, ignoreCase = true)
                        }
                        if (visiblePlaylists.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.QueueMusic,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(44.dp)
                                    )
                                    Text(
                                        text = "No categorized playlists yet",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = "Tap + to organize tracks by genre/mood, or let AI Smart Mix sequence your library.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            LazyColumn(
                                contentPadding = PaddingValues(bottom = 110.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(visiblePlaylists, key = { it.id }) { pl ->
                                    Card(
                                        shape = RoundedCornerShape(18.dp),
                                        border = BorderStroke(
                                            width = 1.dp,
                                            color = if (pl.id == selectedPlaylistId) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                        ),
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (pl.id == selectedPlaylistId) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surfaceVariant
                                            }
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(18.dp))
                                            .clickable { selectedPlaylistId = pl.id }
                                            .testTag("playlist_card_${pl.id}")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Text(
                                                        text = pl.name,
                                                        style = MaterialTheme.typography.titleMedium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    if (pl.autoGenerated) {
                                                        Surface(
                                                            color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.2f),
                                                            shape = RoundedCornerShape(6.dp)
                                                        ) {
                                                            Text(
                                                                text = "AI",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.tertiary,
                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                                Spacer(Modifier.height(4.dp))
                                                Text(
                                                    text = "${pl.categoryTag} • ${pl.trackIds.size} tracks",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            IconButton(
                                                onClick = { onPlayPlaylist(pl) },
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                Icon(
                                                    Icons.Rounded.PlayArrow,
                                                    contentDescription = "Play ${pl.name}",
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (isExpandedScreen) {
                Box(
                    modifier = Modifier
                        .weight(0.52f)
                        .fillMaxHeight()
                        .padding(end = 16.dp)
                ) {
                    if (selectedPlaylist != null) {
                        PlaylistDetailPane(
                            playlist = selectedPlaylist,
                            tracks = selectedPlaylist.trackIds.mapNotNull { tracksById[it] },
                            showBackButton = false,
                            onBack = {},
                            onPlayAll = { onPlayPlaylist(selectedPlaylist) },
                            onPlayTrack = { track, list -> onPlayTrack(track, list) },
                            onRemoveTrack = { trackId -> onRemoveTrackFromPlaylist(selectedPlaylist, trackId) },
                            onDeletePlaylist = {
                                onDeletePlaylist(selectedPlaylist.id)
                                selectedPlaylistId = null
                            }
                        )
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Select a playlist to inspect its tracks",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreatePlaylistDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name, category, desc ->
                onCreatePlaylist(name, category, desc)
                showCreateDialog = false
            }
        )
    }

    if (showSmartMixDialog) {
        SmartMixDialog(
            smartMixState = smartMixState,
            onDismiss = {
                onResetSmartMix()
                showSmartMixDialog = false
            },
            onGenerate = onCurateSmartMix
        )
    }
}

@Composable
private fun PlaylistDetailPane(
    playlist: SyncedPlaylist,
    tracks: List<UnifiedTrack>,
    showBackButton: Boolean,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onPlayTrack: (UnifiedTrack, List<UnifiedTrack>) -> Unit,
    onRemoveTrack: (String) -> Unit,
    onDeletePlaylist: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showBackButton) {
                IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to playlists")
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(playlist.name, style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = "${playlist.categoryTag} • ${tracks.size} tracks",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            IconButton(onClick = onDeletePlaylist, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete playlist")
            }
        }

        if (!playlist.description.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = playlist.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(12.dp))
        Button(
            onClick = onPlayAll,
            enabled = tracks.isNotEmpty(),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Play Playlist")
        }

        Spacer(Modifier.height(12.dp))
        LazyColumn(
            contentPadding = PaddingValues(bottom = 110.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(tracks, key = { it.trackId }) { track ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onPlayTrack(track, tracks) }
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TrackArtwork(
                            artworkUrl = track.artworkUrl,
                            contentDescription = null,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(track.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                            Text(
                                track.artist,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                        IconButton(
                            onClick = { onRemoveTrack(track.trackId) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Rounded.RemoveCircleOutline, contentDescription = "Remove from playlist")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CreatePlaylistDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String, String?) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(AiDiscoveryRepository.DEFAULT_CATEGORIES.first()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Categorized Playlist") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Playlist Name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_playlist_name_input")
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description (optional)") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Category", style = MaterialTheme.typography.labelLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(AiDiscoveryRepository.DEFAULT_CATEGORIES) { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name, selectedCategory, description) },
                enabled = name.isNotBlank(),
                modifier = Modifier.testTag("confirm_create_playlist_button")
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun SmartMixDialog(
    smartMixState: SmartMixUiState,
    onDismiss: () -> Unit,
    onGenerate: (String) -> Unit
) {
    var prompt by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("AI Smart Mix (Deep Thinking)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Describe the mood, tempo arc, or occasion. PulseDeck sequences your saved sounds thoughtfully.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("e.g., Late-night phonk drive into chill lo-fi") },
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("smart_mix_prompt_input")
                )
                when (smartMixState) {
                    SmartMixUiState.Thinking -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text("Reasoning about track sequence…", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    is SmartMixUiState.Created -> {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = "Created: ${smartMixState.playlistName}",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                if (smartMixState.notes.isNotBlank()) {
                                    Text(
                                        text = smartMixState.notes,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                        }
                    }
                    is SmartMixUiState.Error -> {
                        Text(
                            text = smartMixState.message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    SmartMixUiState.Idle -> Unit
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onGenerate(prompt) },
                enabled = prompt.isNotBlank() && smartMixState !is SmartMixUiState.Thinking,
                modifier = Modifier.testTag("generate_smart_mix_button")
            ) {
                Text("Generate Mix")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
