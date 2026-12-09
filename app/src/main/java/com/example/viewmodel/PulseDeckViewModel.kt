package com.example.viewmodel

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.DownloadStatus
import com.example.data.local.LocalTrackDao
import com.example.data.local.LocalTrackEntity
import com.example.data.local.OfflinePreferences
import com.example.data.local.PlayerSettings
import com.example.data.media.TikTokAudioResolver
import com.example.data.remote.AiDiscoveryRepository
import com.example.data.remote.GroundedSearchResult
import com.example.data.remote.PulseSyncRepository
import com.example.data.remote.SpotifyAuthManager
import com.example.data.remote.SpotifyPlaylistSummary
import com.example.data.remote.SpotifyRepository
import com.example.data.remote.SpotifySessionInfo
import com.example.data.remote.SpotifyTrackItem
import com.example.data.remote.SyncedPlaylist
import com.example.data.remote.SyncedSearchEntry
import com.example.data.remote.SyncedTrack
import com.example.data.remote.TrackSourceType
import com.example.player.PlayableTrack
import com.example.player.PlaybackController
import com.example.player.PlaybackUiState
import com.example.player.isExternalSpotifyLink
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

sealed interface SyncListState<out T> {
    data object Loading : SyncListState<Nothing>
    data class Success<T>(val data: T) : SyncListState<T>
    data class Error(val message: String) : SyncListState<Nothing>
}

data class UnifiedTrack(
    val trackId: String,
    val title: String,
    val artist: String,
    val category: String,
    val sourceType: TrackSourceType,
    val sourceUrl: String?,
    val artworkUrl: String?,
    val localFilePath: String?,
    val fileSizeBytes: Long,
    val durationMs: Long,
    val downloadStatus: DownloadStatus,
    val isOfflineReady: Boolean
) {
    fun toPlayableTrack(): PlayableTrack = PlayableTrack(
        trackId = trackId,
        title = title,
        artist = artist,
        category = category,
        sourceUrl = sourceUrl,
        artworkUrl = artworkUrl,
        localFilePath = localFilePath,
        durationMs = durationMs
    )
}

sealed interface ImportTaskState {
    data object Idle : ImportTaskState
    data class Working(val statusText: String, val progress: Float) : ImportTaskState
    data class Success(val message: String) : ImportTaskState
    data class Error(val message: String) : ImportTaskState
}

sealed interface SearchUiState {
    data object Idle : SearchUiState
    data object Searching : SearchUiState
    data class ResultReady(val result: GroundedSearchResult) : SearchUiState
    data class Error(val message: String) : SearchUiState
}

sealed interface SmartMixUiState {
    data object Idle : SmartMixUiState
    data object Thinking : SmartMixUiState
    data class Created(val playlistName: String, val notes: String) : SmartMixUiState
    data class Error(val message: String) : SmartMixUiState
}

data class SpotifyPanelState(
    val isLoading: Boolean = false,
    val playlists: List<SpotifyPlaylistSummary> = emptyList(),
    val tracks: List<SpotifyTrackItem> = emptyList(),
    val tracksHeading: String = "Spotify Tracks",
    val errorMessage: String? = null
)

class PulseDeckViewModel(
    private val currentUserId: String,
    private val displayName: String,
    private val email: String?,
    private val photoUrl: String?,
    private val syncRepository: PulseSyncRepository,
    private val localTrackDao: LocalTrackDao,
    private val offlinePreferences: OfflinePreferences,
    private val tikTokResolver: TikTokAudioResolver,
    private val aiRepository: AiDiscoveryRepository,
    private val spotifyAuthManager: SpotifyAuthManager,
    private val spotifyRepository: SpotifyRepository,
    val playbackController: PlaybackController
) : ViewModel() {

    val playerSettings: StateFlow<PlayerSettings> = offlinePreferences.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), PlayerSettings())

    val spotifySession: StateFlow<SpotifySessionInfo> = spotifyAuthManager.sessionFlow
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000L),
            SpotifySessionInfo(isConfigured = spotifyAuthManager.isConfigured)
        )

    private val _spotifyUiState = MutableStateFlow(SpotifyPanelState())
    val spotifyUiState: StateFlow<SpotifyPanelState> = _spotifyUiState.asStateFlow()

    private val _externalLaunchUri = MutableStateFlow<String?>(null)
    val externalLaunchUri: StateFlow<String?> = _externalLaunchUri.asStateFlow()

    val playbackState: StateFlow<PlaybackUiState> = playbackController.state

    private val cloudTracksState: StateFlow<SyncListState<List<SyncedTrack>>> =
        syncRepository.observeTracks(currentUserId)
            .let { flow ->
                kotlinx.coroutines.flow.flow<SyncListState<List<SyncedTrack>>> {
                    flow.collect { emit(SyncListState.Success(it)) }
                }
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing cloud tracks", root)
                emit(SyncListState.Error(root.message ?: "Failed to sync cloud tracks"))
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), SyncListState.Loading)

    private val localTracksFlow: StateFlow<List<LocalTrackEntity>> =
        localTrackDao.observeTracksForUser(currentUserId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val unifiedTracks: StateFlow<List<UnifiedTrack>> = combine(
        cloudTracksState,
        localTracksFlow
    ) { cloudState, localList ->
        val localById = localList.associateBy { it.trackId }
        val cloudTracks = (cloudState as? SyncListState.Success)?.data.orEmpty()
        val merged = linkedMapOf<String, UnifiedTrack>()

        for (local in localList) {
            val fileExists = !local.localFilePath.isNullOrBlank() && File(local.localFilePath).exists()
            merged[local.trackId] = UnifiedTrack(
                trackId = local.trackId,
                title = local.title,
                artist = local.artist,
                category = local.category,
                sourceType = TrackSourceType.fromRaw(local.sourceType),
                sourceUrl = local.sourceUrl,
                artworkUrl = local.artworkUrl,
                localFilePath = if (fileExists) local.localFilePath else null,
                fileSizeBytes = if (fileExists) local.fileSizeBytes else 0L,
                durationMs = local.durationMs,
                downloadStatus = if (fileExists) DownloadStatus.READY else DownloadStatus.fromRaw(local.downloadStatus),
                isOfflineReady = fileExists
            )
        }

        for (cloud in cloudTracks) {
            val local = localById[cloud.id]
            val localPath = local?.localFilePath
            val fileExists = !localPath.isNullOrBlank() && File(localPath).exists()
            merged[cloud.id] = UnifiedTrack(
                trackId = cloud.id,
                title = cloud.title,
                artist = cloud.artist,
                category = cloud.category,
                sourceType = TrackSourceType.fromRaw(cloud.sourceType),
                sourceUrl = cloud.sourceUrl,
                artworkUrl = cloud.artworkUrl,
                localFilePath = if (fileExists) localPath else null,
                fileSizeBytes = if (fileExists) local.fileSizeBytes else 0L,
                durationMs = if (cloud.durationMs > 0L) cloud.durationMs else (local?.durationMs ?: 0L),
                downloadStatus = if (fileExists) DownloadStatus.READY else DownloadStatus.CLOUD_ONLY,
                isOfflineReady = fileExists
            )
        }
        merged.values.toList()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val playlistsState: StateFlow<SyncListState<List<SyncedPlaylist>>> =
        syncRepository.observePlaylists(currentUserId)
            .let { flow ->
                kotlinx.coroutines.flow.flow<SyncListState<List<SyncedPlaylist>>> {
                    flow.collect { emit(SyncListState.Success(it)) }
                }
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing playlists", root)
                emit(SyncListState.Error(root.message ?: "Failed to sync playlists"))
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), SyncListState.Loading)

    val searchHistoryState: StateFlow<SyncListState<List<SyncedSearchEntry>>> =
        syncRepository.observeSearchHistory(currentUserId)
            .let { flow ->
                kotlinx.coroutines.flow.flow<SyncListState<List<SyncedSearchEntry>>> {
                    flow.collect { emit(SyncListState.Success(it)) }
                }
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing search history", root)
                emit(SyncListState.Error(root.message ?: "Failed to sync search history"))
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), SyncListState.Loading)

    private val _selectedCategory = MutableStateFlow("All")
    val selectedCategory: StateFlow<String> = _selectedCategory.asStateFlow()

    private val _libraryFilterQuery = MutableStateFlow("")
    val libraryFilterQuery: StateFlow<String> = _libraryFilterQuery.asStateFlow()

    private val _importState = MutableStateFlow<ImportTaskState>(ImportTaskState.Idle)
    val importState: StateFlow<ImportTaskState> = _importState.asStateFlow()

    private val _searchState = MutableStateFlow<SearchUiState>(SearchUiState.Idle)
    val searchState: StateFlow<SearchUiState> = _searchState.asStateFlow()

    private val _smartMixState = MutableStateFlow<SmartMixUiState>(SmartMixUiState.Idle)
    val smartMixState: StateFlow<SmartMixUiState> = _smartMixState.asStateFlow()

    private val _actionBanner = MutableStateFlow<String?>(null)
    val actionBanner: StateFlow<String?> = _actionBanner.asStateFlow()

    init {
        playbackController.connect()
        viewModelScope.launch {
            val offline = playerSettings.value.offlineMode
            if (!offline) {
                syncRepository.ensureUserProfile(
                    userId = currentUserId,
                    displayName = displayName,
                    email = email,
                    photoUrl = photoUrl,
                    offlineMode = offline
                )
            }
        }
    }

    fun setCategoryFilter(category: String) {
        _selectedCategory.value = category
    }

    fun setLibrarySearchQuery(query: String) {
        _libraryFilterQuery.value = query
    }

    fun dismissBanner() {
        _actionBanner.value = null
    }

    fun resetImportState() {
        _importState.value = ImportTaskState.Idle
    }

    fun resetSmartMixState() {
        _smartMixState.value = SmartMixUiState.Idle
    }

    fun toggleOfflineMode(enabled: Boolean) {
        viewModelScope.launch {
            offlinePreferences.setOfflineMode(enabled)
            if (!enabled) {
                syncRepository.updateOfflineModePreference(currentUserId, false)
                _actionBanner.value = "Online sync active across devices."
            } else {
                _actionBanner.value = "Full Offline Mode enabled — playing local vault only."
            }
        }
    }

    fun setThemeMode(mode: com.example.data.local.AppThemeMode) {
        viewModelScope.launch {
            offlinePreferences.setThemeMode(mode)
        }
    }

    fun setMinecraftTextMode(enabled: Boolean) {
        viewModelScope.launch {
            offlinePreferences.setMinecraftTextMode(enabled)
        }
    }

    fun setSeasonalParticles(mode: com.example.data.local.SeasonalParticleMode) {
        viewModelScope.launch {
            offlinePreferences.setSeasonalParticles(mode)
        }
    }

    fun importTikTokLink(rawUrl: String) {
        if (playerSettings.value.offlineMode) {
            _importState.value = ImportTaskState.Error(
                "Offline Mode is active. Disable Offline Mode in Sync to download TikTok links."
            )
            return
        }
        viewModelScope.launch {
            _importState.value = ImportTaskState.Working("Resolving TikTok share link…", 0.1f)
            val result = tikTokResolver.resolveAndDownloadTikTok(rawUrl) { progress ->
                _importState.value = ImportTaskState.Working("Downloading audio for offline playback…", progress)
            }
            result.fold(
                onSuccess = { resolved ->
                    _importState.value = ImportTaskState.Working("Categorizing track with Flash-Lite…", 0.96f)
                    val aiTag = aiRepository.autoCategorizeTrack(
                        rawTitle = resolved.title,
                        rawArtist = resolved.artist,
                        sourceHint = resolved.sourceUrl
                    ).getOrNull()

                    val finalCategory = aiTag?.first ?: "Viral"
                    val finalTitle = aiTag?.second ?: resolved.title
                    val finalArtist = aiTag?.third ?: resolved.artist

                    localTrackDao.upsertTrack(
                        LocalTrackEntity(
                            trackId = resolved.trackId,
                            userId = currentUserId,
                            title = finalTitle,
                            artist = finalArtist,
                            category = finalCategory,
                            sourceType = TrackSourceType.TIKTOK.name,
                            sourceUrl = resolved.sourceUrl,
                            artworkUrl = resolved.artworkUrl,
                            localFilePath = resolved.localFilePath,
                            fileSizeBytes = resolved.fileSizeBytes,
                            durationMs = resolved.durationMs,
                            downloadStatus = DownloadStatus.READY.name
                        )
                    )

                    syncRepository.upsertTrack(
                        userId = currentUserId,
                        trackId = resolved.trackId,
                        track = SyncedTrack(
                            userId = currentUserId,
                            title = finalTitle,
                            artist = finalArtist,
                            category = finalCategory,
                            sourceType = TrackSourceType.TIKTOK.name,
                            sourceUrl = resolved.sourceUrl,
                            artworkUrl = resolved.artworkUrl,
                            durationMs = resolved.durationMs
                        )
                    )

                    _importState.value = ImportTaskState.Success("Saved \"$finalTitle\" to $finalCategory")
                },
                onFailure = { error ->
                    _importState.value = ImportTaskState.Error(
                        error.localizedMessage ?: "Failed to extract audio from TikTok link."
                    )
                }
            )
        }
    }

    fun importLocalAudio(uri: Uri) {
        viewModelScope.launch {
            _importState.value = ImportTaskState.Working("Copying audio into offline vault…", 0.4f)
            val result = tikTokResolver.importLocalAudio(uri)
            result.fold(
                onSuccess = { resolved ->
                    val aiTag = if (!playerSettings.value.offlineMode) {
                        _importState.value = ImportTaskState.Working("Auto-categorizing audio…", 0.85f)
                        aiRepository.autoCategorizeTrack(resolved.title, resolved.artist).getOrNull()
                    } else null

                    val finalCategory = aiTag?.first ?: "Uncategorized"
                    val finalTitle = aiTag?.second ?: resolved.title
                    val finalArtist = aiTag?.third ?: resolved.artist

                    localTrackDao.upsertTrack(
                        LocalTrackEntity(
                            trackId = resolved.trackId,
                            userId = currentUserId,
                            title = finalTitle,
                            artist = finalArtist,
                            category = finalCategory,
                            sourceType = TrackSourceType.LOCAL.name,
                            sourceUrl = null,
                            artworkUrl = null,
                            localFilePath = resolved.localFilePath,
                            fileSizeBytes = resolved.fileSizeBytes,
                            durationMs = resolved.durationMs,
                            downloadStatus = DownloadStatus.READY.name
                        )
                    )

                    syncRepository.upsertTrack(
                        userId = currentUserId,
                        trackId = resolved.trackId,
                        track = SyncedTrack(
                            userId = currentUserId,
                            title = finalTitle,
                            artist = finalArtist,
                            category = finalCategory,
                            sourceType = TrackSourceType.LOCAL.name,
                            durationMs = resolved.durationMs
                        )
                    )
                    _importState.value = ImportTaskState.Success("Imported \"$finalTitle\" for offline play")
                },
                onFailure = { error ->
                    _importState.value = ImportTaskState.Error(
                        error.localizedMessage ?: "Failed to import local audio file."
                    )
                }
            )
        }
    }

    fun runGroundedSearch(query: String) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return
        if (playerSettings.value.offlineMode) {
            _searchState.value = SearchUiState.Error(
                "Offline Mode is enabled. Turn off Offline Mode in Sync to run live Google Search grounding."
            )
            return
        }
        viewModelScope.launch {
            _searchState.value = SearchUiState.Searching
            val result = aiRepository.searchWithGrounding(cleanQuery)
            result.fold(
                onSuccess = { grounded ->
                    _searchState.value = SearchUiState.ResultReady(grounded)
                    val searchId = "srch_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                    syncRepository.saveSearchEntry(
                        userId = currentUserId,
                        searchId = searchId,
                        query = grounded.query,
                        summary = grounded.summary,
                        resolvedTitle = grounded.resolvedTitle,
                        resolvedArtist = grounded.resolvedArtist,
                        sourceLinks = grounded.sourceLinks
                    )
                },
                onFailure = { error ->
                    _searchState.value = SearchUiState.Error(
                        error.localizedMessage ?: "Google Search grounding failed."
                    )
                }
            )
        }
    }

    fun createPlaylist(name: String, categoryTag: String, description: String?) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            val playlistId = "pl_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val res = syncRepository.createPlaylist(
                userId = currentUserId,
                playlistId = playlistId,
                name = trimmed,
                categoryTag = categoryTag,
                description = description?.trim()?.takeIf { it.isNotBlank() },
                trackIds = emptyList(),
                autoGenerated = false
            )
            res.onFailure { _actionBanner.value = it.localizedMessage ?: "Could not create playlist." }
            res.onSuccess { _actionBanner.value = "Created playlist \"$trimmed\"" }
        }
    }

    fun curateSmartPlaylist(prompt: String) {
        val trimmed = prompt.trim()
        if (trimmed.isBlank()) return
        if (playerSettings.value.offlineMode) {
            _smartMixState.value = SmartMixUiState.Error(
                "Turn off Offline Mode in Sync to generate an AI Smart Mix."
            )
            return
        }
        val tracks = unifiedTracks.value
        if (tracks.isEmpty()) {
            _smartMixState.value = SmartMixUiState.Error(
                "Import or download at least one track first."
            )
            return
        }
        viewModelScope.launch {
            _smartMixState.value = SmartMixUiState.Thinking
            val trackSummaries = tracks.map {
                Triple(it.trackId, it.title, "artist=${it.artist}, category=${it.category}")
            }
            val result = aiRepository.curateSmartPlaylist(trimmed, trackSummaries)
            result.fold(
                onSuccess = { plan ->
                    val playlistId = "mix_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                    val saveRes = syncRepository.createPlaylist(
                        userId = currentUserId,
                        playlistId = playlistId,
                        name = plan.playlistName,
                        categoryTag = plan.categoryTag,
                        description = plan.description,
                        trackIds = plan.orderedTrackIds,
                        autoGenerated = true
                    )
                    saveRes.fold(
                        onSuccess = {
                            _smartMixState.value = SmartMixUiState.Created(
                                playlistName = plan.playlistName,
                                notes = plan.curationNotes
                            )
                        },
                        onFailure = { e ->
                            _smartMixState.value = SmartMixUiState.Error(
                                e.localizedMessage ?: "Failed to save curated mix."
                            )
                        }
                    )
                },
                onFailure = { error ->
                    _smartMixState.value = SmartMixUiState.Error(
                        error.localizedMessage ?: "Smart Mix curation failed."
                    )
                }
            )
        }
    }

    fun addTrackToPlaylist(playlist: SyncedPlaylist, trackId: String) {
        viewModelScope.launch {
            val updatedIds = (playlist.trackIds + trackId).distinct()
            val res = syncRepository.updatePlaylistTracks(currentUserId, playlist.id, updatedIds)
            res.onSuccess { _actionBanner.value = "Added to ${playlist.name}" }
            res.onFailure { _actionBanner.value = it.localizedMessage ?: "Failed to update playlist." }
        }
    }

    fun removeTrackFromPlaylist(playlist: SyncedPlaylist, trackId: String) {
        viewModelScope.launch {
            val updatedIds = playlist.trackIds.filterNot { it == trackId }
            syncRepository.updatePlaylistTracks(currentUserId, playlist.id, updatedIds)
        }
    }

    fun updateTrackCategory(trackId: String, category: String) {
        viewModelScope.launch {
            localTrackDao.updateCategory(trackId, category)
            syncRepository.updateTrackCategory(currentUserId, trackId, category)
            _actionBanner.value = "Moved to $category"
        }
    }

    fun deleteTrack(track: UnifiedTrack) {
        viewModelScope.launch {
            track.localFilePath?.let { path ->
                runCatching { File(path).delete() }
            }
            localTrackDao.deleteTrack(track.trackId)
            syncRepository.deleteTrack(currentUserId, track.trackId)
            _actionBanner.value = "Removed \"${track.title}\""
        }
    }

    fun deletePlaylist(playlistId: String) {
        viewModelScope.launch {
            syncRepository.deletePlaylist(currentUserId, playlistId)
        }
    }

    fun deleteSearchEntry(searchId: String) {
        viewModelScope.launch {
            syncRepository.deleteSearchEntry(currentUserId, searchId)
        }
    }

    fun consumeExternalLaunchUri() {
        _externalLaunchUri.value = null
    }

    fun connectSpotify(activity: Activity, onLaunchIntent: (Intent) -> Unit) {
        if (playerSettings.value.offlineMode) {
            _actionBanner.value = "Turn off Offline Mode in Sync to connect Spotify."
            return
        }
        viewModelScope.launch {
            spotifyAuthManager.createAuthorizationIntent(activity)
                .onSuccess { intent -> onLaunchIntent(intent) }
                .onFailure { err ->
                    _actionBanner.value = err.localizedMessage ?: "Unable to launch Spotify sign-in."
                }
        }
    }

    fun handleSpotifyActivityResult(resultCode: Int, data: Intent?) {
        viewModelScope.launch {
            _spotifyUiState.update { it.copy(isLoading = true, errorMessage = null) }
            spotifyAuthManager.handleAuthorizationActivityResult(resultCode, data)
                .onSuccess { session ->
                    _actionBanner.value = "Connected Spotify as ${session.displayName ?: "Listener"}"
                    loadSpotifyPlaylists()
                }
                .onFailure { err ->
                    val msg = err.localizedMessage ?: "Spotify sign-in failed."
                    _spotifyUiState.update { it.copy(isLoading = false, errorMessage = msg) }
                    _actionBanner.value = msg
                }
        }
    }

    fun handleSpotifyCallback(uri: Uri) {
        viewModelScope.launch {
            _spotifyUiState.update { it.copy(isLoading = true, errorMessage = null) }
            spotifyAuthManager.handleRedirectUri(uri)
                .onSuccess { session ->
                    _actionBanner.value = "Connected Spotify as ${session.displayName ?: "Listener"}"
                    loadSpotifyPlaylists()
                }
                .onFailure { err ->
                    val msg = err.localizedMessage ?: "Spotify sign-in failed."
                    _spotifyUiState.update { it.copy(isLoading = false, errorMessage = msg) }
                    _actionBanner.value = msg
                }
        }
    }

    fun disconnectSpotify() {
        viewModelScope.launch {
            spotifyAuthManager.disconnect()
            _spotifyUiState.value = SpotifyPanelState()
            _actionBanner.value = "Disconnected Spotify account."
        }
    }

    fun loadSpotifyPlaylists() {
        if (playerSettings.value.offlineMode) return
        viewModelScope.launch {
            _spotifyUiState.update { it.copy(isLoading = true, errorMessage = null) }
            spotifyRepository.fetchUserPlaylists()
                .onSuccess { list ->
                    _spotifyUiState.update { it.copy(isLoading = false, playlists = list) }
                }
                .onFailure { err ->
                    _spotifyUiState.update {
                        it.copy(isLoading = false, errorMessage = err.localizedMessage ?: "Failed to load Spotify playlists.")
                    }
                }
        }
    }

    fun loadSpotifyLikedTracks() {
        if (playerSettings.value.offlineMode) return
        viewModelScope.launch {
            _spotifyUiState.update { it.copy(isLoading = true, errorMessage = null) }
            spotifyRepository.fetchLikedTracks()
                .onSuccess { tracks ->
                    _spotifyUiState.update {
                        it.copy(
                            isLoading = false,
                            tracks = tracks,
                            tracksHeading = "Spotify Liked Songs (${tracks.size})"
                        )
                    }
                }
                .onFailure { err ->
                    _spotifyUiState.update {
                        it.copy(isLoading = false, errorMessage = err.localizedMessage ?: "Failed to load Liked Songs.")
                    }
                }
        }
    }

    fun searchSpotifyTracks(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank() || playerSettings.value.offlineMode) return
        viewModelScope.launch {
            _spotifyUiState.update { it.copy(isLoading = true, errorMessage = null) }
            spotifyRepository.searchTracks(trimmed)
                .onSuccess { tracks ->
                    _spotifyUiState.update {
                        it.copy(
                            isLoading = false,
                            tracks = tracks,
                            tracksHeading = "Spotify Results for \"$trimmed\""
                        )
                    }
                }
                .onFailure { err ->
                    _spotifyUiState.update {
                        it.copy(isLoading = false, errorMessage = err.localizedMessage ?: "Spotify search failed.")
                    }
                }
        }
    }

    fun saveSpotifyTrack(track: SpotifyTrackItem, preferredCategory: String? = null) {
        viewModelScope.launch {
            val aiCategory = if (preferredCategory == null && !playerSettings.value.offlineMode) {
                aiRepository.autoCategorizeTrack(track.title, track.artist, track.albumName).getOrNull()?.first
            } else preferredCategory
            val category = aiCategory ?: preferredCategory ?: "Electronic"
            val trackId = sanitizeFirestoreId("sp_${track.id}")
            val streamOrLink = track.preferredPlayableOrExternalUrl()

            localTrackDao.upsertTrack(
                LocalTrackEntity(
                    trackId = trackId,
                    userId = currentUserId,
                    title = track.title,
                    artist = track.artist,
                    category = category,
                    sourceType = TrackSourceType.SPOTIFY.name,
                    sourceUrl = streamOrLink,
                    artworkUrl = track.artworkUrl,
                    localFilePath = null,
                    fileSizeBytes = 0L,
                    durationMs = track.durationMs,
                    downloadStatus = DownloadStatus.CLOUD_ONLY.name
                )
            )
            syncRepository.upsertTrack(
                userId = currentUserId,
                trackId = trackId,
                track = SyncedTrack(
                    userId = currentUserId,
                    title = track.title,
                    artist = track.artist,
                    category = category,
                    sourceType = TrackSourceType.SPOTIFY.name,
                    sourceUrl = streamOrLink,
                    artworkUrl = track.artworkUrl,
                    durationMs = track.durationMs
                )
            )
            _actionBanner.value = "Saved \"${track.title}\" from Spotify ($category)"
        }
    }

    fun importSpotifyPlaylist(playlist: SpotifyPlaylistSummary) {
        if (playerSettings.value.offlineMode) {
            _actionBanner.value = "Disable Offline Mode to sync a Spotify playlist."
            return
        }
        viewModelScope.launch {
            _spotifyUiState.update { it.copy(isLoading = true, errorMessage = null) }
            val tracksResult = spotifyRepository.fetchPlaylistTracks(playlist.id)
            tracksResult.fold(
                onSuccess = { spTracks ->
                    if (spTracks.isEmpty()) {
                        _spotifyUiState.update { it.copy(isLoading = false) }
                        _actionBanner.value = "No importable tracks found in \"${playlist.name}\"."
                        return@fold
                    }
                    val first = spTracks.first()
                    val catTag = aiRepository.autoCategorizeTrack(
                        rawTitle = playlist.name,
                        rawArtist = first.artist,
                        sourceHint = playlist.description
                    ).getOrNull()?.first ?: "Spotify"

                    val savedIds = mutableListOf<String>()
                    spTracks.take(40).forEach { sp ->
                        val tid = sanitizeFirestoreId("sp_${sp.id}")
                        val url = sp.preferredPlayableOrExternalUrl()
                        localTrackDao.upsertTrack(
                            LocalTrackEntity(
                                trackId = tid,
                                userId = currentUserId,
                                title = sp.title,
                                artist = sp.artist,
                                category = catTag,
                                sourceType = TrackSourceType.SPOTIFY.name,
                                sourceUrl = url,
                                artworkUrl = sp.artworkUrl,
                                localFilePath = null,
                                fileSizeBytes = 0L,
                                durationMs = sp.durationMs,
                                downloadStatus = DownloadStatus.CLOUD_ONLY.name
                            )
                        )
                        syncRepository.upsertTrack(
                            userId = currentUserId,
                            trackId = tid,
                            track = SyncedTrack(
                                userId = currentUserId,
                                title = sp.title,
                                artist = sp.artist,
                                category = catTag,
                                sourceType = TrackSourceType.SPOTIFY.name,
                                sourceUrl = url,
                                artworkUrl = sp.artworkUrl,
                                durationMs = sp.durationMs
                            )
                        )
                        savedIds.add(tid)
                    }

                    syncRepository.createPlaylist(
                        userId = currentUserId,
                        playlistId = sanitizeFirestoreId("sppl_${playlist.id}"),
                        name = playlist.name,
                        categoryTag = catTag,
                        description = playlist.description ?: "Imported from Spotify (${playlist.ownerName})",
                        trackIds = savedIds,
                        autoGenerated = false
                    )

                    _spotifyUiState.update {
                        it.copy(
                            isLoading = false,
                            tracks = spTracks,
                            tracksHeading = "Synced \"${playlist.name}\" (${spTracks.size})"
                        )
                    }
                    _actionBanner.value = "Synced Spotify playlist \"${playlist.name}\" ($catTag)"
                },
                onFailure = { err ->
                    _spotifyUiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = err.localizedMessage ?: "Failed to import Spotify playlist."
                        )
                    }
                }
            )
        }
    }

    fun playSpotifyTrackItem(track: SpotifyTrackItem) {
        val preview = track.previewUrl
        if (!preview.isNullOrBlank()) {
            playbackController.playQueue(
                tracks = listOf(
                    PlayableTrack(
                        trackId = "sp_${track.id}",
                        title = track.title,
                        artist = track.artist,
                        category = "Spotify",
                        sourceUrl = preview,
                        artworkUrl = track.artworkUrl,
                        localFilePath = null,
                        durationMs = track.durationMs
                    )
                ),
                startIndex = 0,
                offlineModeOnly = false
            )
        } else if (!track.externalUrl.isNullOrBlank()) {
            _externalLaunchUri.value = track.externalUrl
        } else {
            _actionBanner.value = "No preview or external link available for \"${track.title}\"."
        }
    }

    fun playTrackFromList(track: UnifiedTrack, list: List<UnifiedTrack>) {
        if (track.localFilePath == null && isExternalSpotifyLink(track.sourceUrl)) {
            if (playerSettings.value.offlineMode) {
                _actionBanner.value = "Offline Mode is active — this Spotify track requires an online connection."
            } else {
                _externalLaunchUri.value = track.sourceUrl
            }
            return
        }
        val index = list.indexOfFirst { it.trackId == track.trackId }.coerceAtLeast(0)
        playbackController.playQueue(
            tracks = list.map { it.toPlayableTrack() },
            startIndex = index,
            offlineModeOnly = playerSettings.value.offlineMode
        )
    }

    fun playPlaylist(playlist: SyncedPlaylist) {
        val tracksById = unifiedTracks.value.associateBy { it.trackId }
        val ordered = playlist.trackIds.mapNotNull { tracksById[it] }
        if (ordered.isEmpty()) {
            _actionBanner.value = "This playlist has no playable tracks yet."
            return
        }
        val playable = ordered.filter {
            it.localFilePath != null || (!it.sourceUrl.isNullOrBlank() && !isExternalSpotifyLink(it.sourceUrl))
        }
        if (playable.isEmpty()) {
            val firstExternal = ordered.firstOrNull { isExternalSpotifyLink(it.sourceUrl) }?.sourceUrl
            if (firstExternal != null && !playerSettings.value.offlineMode) {
                _externalLaunchUri.value = firstExternal
            } else {
                _actionBanner.value = "No directly playable audio files or previews in this playlist."
            }
            return
        }
        playbackController.playQueue(
            tracks = playable.map { it.toPlayableTrack() },
            startIndex = 0,
            offlineModeOnly = playerSettings.value.offlineMode
        )
    }

    fun toggleShuffle() {
        val next = !playbackState.value.shuffleEnabled
        playbackController.setShuffle(next)
        viewModelScope.launch { offlinePreferences.setShuffle(next) }
    }

    fun cycleRepeatMode() {
        val next = playbackController.cycleRepeatMode()
        viewModelScope.launch { offlinePreferences.setRepeatMode(next) }
    }

    fun setPlaybackSpeed(speed: Float) {
        playbackController.setPlaybackSpeed(speed)
        viewModelScope.launch { offlinePreferences.setPlaybackSpeed(speed) }
    }

    override fun onCleared() {
        super.onCleared()
        playbackController.release()
    }

    private fun sanitizeFirestoreId(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(120).ifBlank { "item_${UUID.randomUUID()}" }

    companion object {
        private const val TAG = "PulseDeckVM"
    }
}
