package com.example.viewmodel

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
import com.example.data.remote.SyncedPlaylist
import com.example.data.remote.SyncedSearchEntry
import com.example.data.remote.SyncedTrack
import com.example.data.remote.TrackSourceType
import com.example.player.PlayableTrack
import com.example.player.PlaybackController
import com.example.player.PlaybackUiState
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
    val playbackController: PlaybackController
) : ViewModel() {

    val playerSettings: StateFlow<PlayerSettings> = offlinePreferences.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), PlayerSettings())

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
            val fileExists = !local?.localFilePath.isNullOrBlank() && File(local!!.localFilePath!!).exists()
            merged[cloud.id] = UnifiedTrack(
                trackId = cloud.id,
                title = cloud.title,
                artist = cloud.artist,
                category = cloud.category,
                sourceType = TrackSourceType.fromRaw(cloud.sourceType),
                sourceUrl = cloud.sourceUrl,
                artworkUrl = cloud.artworkUrl,
                localFilePath = if (fileExists) local?.localFilePath else null,
                fileSizeBytes = if (fileExists) (local?.fileSizeBytes ?: 0L) else 0L,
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

    fun playTrackFromList(track: UnifiedTrack, list: List<UnifiedTrack>) {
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
        playbackController.playQueue(
            tracks = ordered.map { it.toPlayableTrack() },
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

    companion object {
        private const val TAG = "PulseDeckVM"
    }
}
