package com.example.player

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.palette.graphics.Palette
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.R
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class PlayableTrack(
    val trackId: String,
    val title: String,
    val artist: String,
    val category: String,
    val sourceUrl: String?,
    val artworkUrl: String?,
    val localFilePath: String?,
    val durationMs: Long
)

data class DynamicArtworkPalette(
    val primary: Color? = null,
    val secondary: Color? = null,
    val tertiary: Color? = null,
    val container: Color? = null
)

data class PlaybackUiState(
    val queue: List<PlayableTrack> = emptyList(),
    val currentIndex: Int = -1,
    val currentTrack: PlayableTrack? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val playbackSpeed: Float = 1.0f,
    val artworkPalette: DynamicArtworkPalette = DynamicArtworkPalette(),
    val playerError: String? = null
)

class PlaybackController(private val appContext: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val imageLoader = ImageLoader(appContext)
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var progressJob: Job? = null
    private var paletteJob: Job? = null
    private var pendingQueueRequest: Triple<List<PlayableTrack>, Int, Boolean>? = null

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying) startProgressLoop() else stopProgressLoop()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val ctrl = controller ?: return
            val index = ctrl.currentMediaItemIndex
            val track = _state.value.queue.getOrNull(index)
            _state.update {
                it.copy(
                    currentIndex = index,
                    currentTrack = track,
                    durationMs = ctrl.duration.coerceAtLeast(track?.durationMs ?: 0L),
                    positionMs = ctrl.currentPosition.coerceAtLeast(0L),
                    playerError = null
                )
            }
            if (track != null) {
                extractArtworkColors(track.artworkUrl)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val ctrl = controller ?: return
            val duration = ctrl.duration.coerceAtLeast(_state.value.currentTrack?.durationMs ?: 0L)
            _state.update { it.copy(durationMs = duration) }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e("PlaybackController", "Media3 playback error", error)
            _state.update {
                it.copy(
                    isPlaying = false,
                    playerError = error.localizedMessage ?: "Audio playback failed."
                )
            }
        }
    }

    fun connect() {
        if (controllerFuture != null) return
        val sessionToken = SessionToken(
            appContext,
            ComponentName(appContext, PulsePlaybackService::class.java)
        )
        val future = MediaController.Builder(appContext, sessionToken).buildAsync()
        controllerFuture = future
        future.addListener({
            try {
                val ctrl = future.get()
                controller = ctrl
                ctrl.addListener(playerListener)
                _state.update {
                    it.copy(
                        isPlaying = ctrl.isPlaying,
                        shuffleEnabled = ctrl.shuffleModeEnabled,
                        repeatMode = ctrl.repeatMode
                    )
                }
                if (ctrl.isPlaying) startProgressLoop()
                pendingQueueRequest?.let { (pendingTracks, pendingIndex, pendingOffline) ->
                    pendingQueueRequest = null
                    playQueue(pendingTracks, pendingIndex, pendingOffline)
                }
            } catch (e: Exception) {
                Log.e("PlaybackController", "Failed to attach MediaController", e)
            }
        }, ContextCompat.getMainExecutor(appContext))
    }

    fun playQueue(
        tracks: List<PlayableTrack>,
        startIndex: Int,
        offlineModeOnly: Boolean
    ) {
        val playable = tracks.filter { track ->
            val hasLocal = !track.localFilePath.isNullOrBlank() && File(track.localFilePath).exists()
            val hasStreamUrl = !track.sourceUrl.isNullOrBlank() && !isExternalSpotifyLink(track.sourceUrl)
            if (offlineModeOnly) hasLocal else (hasLocal || hasStreamUrl)
        }
        if (playable.isEmpty()) {
            _state.update {
                it.copy(
                    playerError = if (offlineModeOnly) {
                        "No downloaded offline audio files in this selection."
                    } else {
                        "No streamable audio source available for this selection."
                    }
                )
            }
            return
        }

        val targetTrack = tracks.getOrNull(startIndex)
        val resolvedStart = playable.indexOfFirst { it.trackId == targetTrack?.trackId }
            .takeIf { it >= 0 } ?: 0

        val ctrl = controller
        if (ctrl == null) {
            pendingQueueRequest = Triple(playable, resolvedStart, offlineModeOnly)
            connect()
            _state.update {
                it.copy(
                    queue = playable,
                    currentIndex = resolvedStart,
                    currentTrack = playable[resolvedStart],
                    playerError = null
                )
            }
            extractArtworkColors(playable[resolvedStart].artworkUrl)
            return
        }

        val mediaItems = playable.map { track ->
            val localFile = track.localFilePath?.let { File(it) }?.takeIf { it.exists() }
            val uri = if (localFile != null) Uri.fromFile(localFile) else Uri.parse(track.sourceUrl.orEmpty())
            val metadataBuilder = MediaMetadata.Builder()
                .setTitle(track.title)
                .setArtist(track.artist)
                .setGenre(track.category)
            track.artworkUrl?.let { metadataBuilder.setArtworkUri(Uri.parse(it)) }

            MediaItem.Builder()
                .setMediaId(track.trackId)
                .setUri(uri)
                .setMediaMetadata(metadataBuilder.build())
                .build()
        }

        _state.update {
            it.copy(
                queue = playable,
                currentIndex = resolvedStart,
                currentTrack = playable[resolvedStart],
                playerError = null
            )
        }
        extractArtworkColors(playable[resolvedStart].artworkUrl)

        ctrl.setMediaItems(mediaItems, resolvedStart, 0L)
        ctrl.prepare()
        ctrl.play()
    }

    fun togglePlayPause() {
        val ctrl = controller ?: return
        if (ctrl.isPlaying) ctrl.pause() else ctrl.play()
    }

    fun skipNext() {
        val ctrl = controller ?: return
        if (ctrl.hasNextMediaItem()) ctrl.seekToNextMediaItem()
    }

    fun skipPrevious() {
        val ctrl = controller ?: return
        if (ctrl.currentPosition > 3_000L) {
            ctrl.seekTo(0L)
        } else if (ctrl.hasPreviousMediaItem()) {
            ctrl.seekToPreviousMediaItem()
        }
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs.coerceAtLeast(0L))
        _state.update { it.copy(positionMs = positionMs.coerceAtLeast(0L)) }
    }

    fun setShuffle(enabled: Boolean) {
        controller?.shuffleModeEnabled = enabled
        _state.update { it.copy(shuffleEnabled = enabled) }
    }

    fun cycleRepeatMode(): Int {
        val next = when (_state.value.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        controller?.repeatMode = next
        _state.update { it.copy(repeatMode = next) }
        return next
    }

    fun setPlaybackSpeed(speed: Float) {
        val safe = speed.coerceIn(0.5f, 2.0f)
        controller?.setPlaybackSpeed(safe)
        _state.update { it.copy(playbackSpeed = safe) }
    }

    fun clearError() {
        _state.update { it.copy(playerError = null) }
    }

    private fun startProgressLoop() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val ctrl = controller
                if (ctrl != null) {
                    _state.update {
                        it.copy(
                            positionMs = ctrl.currentPosition.coerceAtLeast(0L),
                            durationMs = ctrl.duration.coerceAtLeast(it.currentTrack?.durationMs ?: 0L)
                        )
                    }
                }
                delay(350L)
            }
        }
    }

    private fun stopProgressLoop() {
        progressJob?.cancel()
        progressJob = null
    }

    private fun extractArtworkColors(artworkUrl: String?) {
        paletteJob?.cancel()
        paletteJob = scope.launch {
            val bitmap: Bitmap? = withContext(Dispatchers.IO) {
                try {
                    if (!artworkUrl.isNullOrBlank()) {
                        val request = ImageRequest.Builder(appContext)
                            .data(artworkUrl)
                            .allowHardware(false)
                            .size(200)
                            .build()
                        val result = imageLoader.execute(request)
                        (result as? SuccessResult)?.drawable?.toBitmap()
                    } else {
                        BitmapFactory.decodeResource(
                            appContext.resources,
                            R.drawable.img_default_cover_1796735607788
                        )
                    }
                } catch (_: Exception) {
                    null
                }
            }
            if (bitmap != null) {
                val palette = withContext(Dispatchers.Default) {
                    Palette.from(bitmap).generate()
                }
                val primary = palette.vibrantSwatch?.rgb
                    ?: palette.lightVibrantSwatch?.rgb
                    ?: palette.dominantSwatch?.rgb
                val secondary = palette.mutedSwatch?.rgb
                    ?: palette.lightMutedSwatch?.rgb
                val tertiary = palette.darkVibrantSwatch?.rgb
                val container = palette.darkMutedSwatch?.rgb
                _state.update {
                    it.copy(
                        artworkPalette = DynamicArtworkPalette(
                            primary = primary?.let { Color(it) },
                            secondary = secondary?.let { Color(it) },
                            tertiary = tertiary?.let { Color(it) },
                            container = container?.let { Color(it) }
                        )
                    )
                }
            } else {
                _state.update { it.copy(artworkPalette = DynamicArtworkPalette()) }
            }
        }
    }

    fun release() {
        pendingQueueRequest = null
        stopProgressLoop()
        paletteJob?.cancel()
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
    }
}

internal fun isExternalSpotifyLink(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    val lower = url.trim().lowercase()
    return lower.startsWith("https://open.spotify.com/") || lower.startsWith("spotify:")
}
