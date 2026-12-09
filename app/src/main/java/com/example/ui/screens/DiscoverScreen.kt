package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.remote.SpotifyPlaylistSummary
import com.example.data.remote.SpotifySessionInfo
import com.example.data.remote.SpotifyTrackItem
import com.example.data.remote.SyncedSearchEntry
import com.example.ui.components.SpotifySectionCard
import com.example.viewmodel.ImportTaskState
import com.example.viewmodel.SearchUiState
import com.example.viewmodel.SpotifyPanelState
import com.example.viewmodel.SyncListState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiscoverScreen(
    sharedTikTokUrl: String?,
    importState: ImportTaskState,
    searchState: SearchUiState,
    searchHistoryState: SyncListState<List<SyncedSearchEntry>>,
    spotifySession: SpotifySessionInfo,
    spotifyUiState: SpotifyPanelState,
    offlineMode: Boolean,
    onClearSharedUrl: () -> Unit,
    onImportTikTokUrl: (String) -> Unit,
    onImportLocalAudio: (Uri) -> Unit,
    onRunGroundedSearch: (String) -> Unit,
    onDeleteSearchEntry: (String) -> Unit,
    onResetImportState: () -> Unit,
    onConnectSpotify: () -> Unit,
    onDisconnectSpotify: () -> Unit,
    onRefreshSpotifyPlaylists: () -> Unit,
    onLoadSpotifyLiked: () -> Unit,
    onSearchSpotify: (String) -> Unit,
    onImportSpotifyPlaylist: (SpotifyPlaylistSummary) -> Unit,
    onSaveSpotifyTrack: (SpotifyTrackItem) -> Unit,
    onPlaySpotifyTrack: (SpotifyTrackItem) -> Unit
) {
    val context = LocalContext.current
    var urlInput by remember { mutableStateOf("") }
    var searchInput by remember { mutableStateOf("") }

    LaunchedEffect(sharedTikTokUrl) {
        if (!sharedTikTokUrl.isNullOrBlank()) {
            urlInput = sharedTikTokUrl
            onClearSharedUrl()
        }
    }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            onImportLocalAudio(uri)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 14.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text(
                text = "Discover & Capture",
                style = MaterialTheme.typography.headlineMedium
            )
            Text(
                text = "Extract public TikTok audio, import local files, or search sounds with synced results.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // 1. TikTok Public Link Resolver + Local Audio Import Card
        item {
            Card(
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Link,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "TikTok Audio & Local Vault",
                            style = MaterialTheme.typography.titleLarge
                        )
                    }

                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        singleLine = true,
                        placeholder = { Text("Paste public tiktok.com share link…") },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("tiktok_url_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { onImportTikTokUrl(urlInput) },
                            enabled = urlInput.isNotBlank() && importState !is ImportTaskState.Working,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("extract_tiktok_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.resolve_tiktok_link))
                        }

                        OutlinedButton(
                            onClick = { audioPickerLauncher.launch(arrayOf("audio/*")) },
                            enabled = importState !is ImportTaskState.Working,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("import_local_audio_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.AudioFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Local")
                        }
                    }

                    when (importState) {
                        is ImportTaskState.Working -> {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = importState.statusText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                LinearProgressIndicator(
                                    progress = { importState.progress },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        is ImportTaskState.Success -> {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = importState.message,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(onClick = onResetImportState) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Dismiss")
                                    }
                                }
                            }
                        }
                        is ImportTaskState.Error -> {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = importState.message,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(onClick = onResetImportState) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Dismiss")
                                    }
                                }
                            }
                        }
                        ImportTaskState.Idle -> Unit
                    }
                }
            }
        }

        // 2. Spotify Catalog & Playlists
        item {
            SpotifySectionCard(
                session = spotifySession,
                panelState = spotifyUiState,
                offlineMode = offlineMode,
                onConnectSpotify = onConnectSpotify,
                onDisconnectSpotify = onDisconnectSpotify,
                onRefreshPlaylists = onRefreshSpotifyPlaylists,
                onLoadLikedTracks = onLoadSpotifyLiked,
                onSearchSpotify = onSearchSpotify,
                onImportPlaylist = onImportSpotifyPlaylist,
                onSaveTrack = onSaveSpotifyTrack,
                onPlayTrack = onPlaySpotifyTrack
            )
        }

        // 3. Live Google Search Grounding Discovery
        item {
            Card(
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.TravelExplore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = "Google-Grounded Sound Search",
                            style = MaterialTheme.typography.titleLarge
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = searchInput,
                            onValueChange = { searchInput = it },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                            placeholder = { Text(stringResource(R.string.search_sounds_hint)) },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("grounded_search_input")
                        )
                        Button(
                            onClick = { onRunGroundedSearch(searchInput) },
                            enabled = searchInput.isNotBlank() && searchState !is SearchUiState.Searching,
                            modifier = Modifier
                                .height(54.dp)
                                .testTag("grounded_search_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            if (searchState is SearchUiState.Searching) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text("Find")
                            }
                        }
                    }

                    when (searchState) {
                        is SearchUiState.ResultReady -> {
                            val res = searchState.result
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (!res.resolvedTitle.isNullOrBlank()) {
                                        Text(
                                            text = "${res.resolvedTitle} — ${res.resolvedArtist ?: "Unknown"}",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Text(
                                        text = res.summary,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    if (res.sourceLinks.isNotEmpty()) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            res.sourceLinks.take(4).forEachIndexed { idx, link ->
                                                AssistChip(
                                                    onClick = {
                                                        runCatching {
                                                            context.startActivity(
                                                                Intent(Intent.ACTION_VIEW, Uri.parse(link))
                                                            )
                                                        }
                                                    },
                                                    leadingIcon = {
                                                        Icon(
                                                            Icons.AutoMirrored.Rounded.OpenInNew,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(14.dp)
                                                        )
                                                    },
                                                    label = { Text("Source ${idx + 1}") }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        is SearchUiState.Error -> {
                            Text(
                                text = searchState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        else -> Unit
                    }
                }
            }
        }

        // 3. Cross-Device Synced Search Results History
        item {
            Text(
                text = "Synced Search Results",
                style = MaterialTheme.typography.titleLarge
            )
        }

        when (searchHistoryState) {
            is SyncListState.Loading -> {
                item {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            is SyncListState.Error -> {
                item {
                    Text(
                        text = searchHistoryState.message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            is SyncListState.Success -> {
                if (searchHistoryState.data.isEmpty()) {
                    item {
                        Text(
                            text = "Searches you run here sync automatically to your other signed-in devices.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    items(searchHistoryState.data, key = { it.id }) { entry ->
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    searchInput = entry.query
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = entry.query,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = entry.summary,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 3
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteSearchEntry(entry.id) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Remove search entry")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
