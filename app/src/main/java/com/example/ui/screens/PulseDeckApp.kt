package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.core.content.ContextCompat
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.components.MiniPlayerBar
import com.example.ui.components.NowPlayingModalSheet
import com.example.ui.components.SeasonalParticlesOverlay
import com.example.viewmodel.PulseDeckViewModel
import kotlinx.serialization.Serializable

@Serializable
sealed interface AppRoute {
    @Serializable data object Library : AppRoute
    @Serializable data object Discover : AppRoute
    @Serializable data object Playlists : AppRoute
    @Serializable data object SyncHub : AppRoute
}

private data class NavTab(
    val route: AppRoute,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
)

private val APP_TABS = listOf(
    NavTab(AppRoute.Library, "Library", Icons.Rounded.LibraryMusic, Icons.Outlined.LibraryMusic, "nav_library"),
    NavTab(AppRoute.Discover, "Discover", Icons.Rounded.Explore, Icons.Outlined.Explore, "nav_discover"),
    NavTab(AppRoute.Playlists, "Playlists", Icons.AutoMirrored.Rounded.QueueMusic, Icons.AutoMirrored.Outlined.QueueMusic, "nav_playlists"),
    NavTab(AppRoute.SyncHub, "Sync", Icons.Rounded.CloudSync, Icons.Outlined.CloudSync, "nav_sync")
)

@Composable
fun PulseDeckApp(
    viewModel: PulseDeckViewModel,
    widthSizeClass: WindowWidthSizeClass,
    displayName: String,
    email: String?,
    photoUrl: String?,
    sharedTikTokUrl: String?,
    onClearSharedUrl: () -> Unit,
    onSignOut: () -> Unit
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val isCompact = widthSizeClass == WindowWidthSizeClass.Compact
    val isExpanded = widthSizeClass == WindowWidthSizeClass.Expanded

    val tracks by viewModel.unifiedTracks.collectAsStateWithLifecycle()
    val playlistsState by viewModel.playlistsState.collectAsStateWithLifecycle()
    val searchHistoryState by viewModel.searchHistoryState.collectAsStateWithLifecycle()
    val playerSettings by viewModel.playerSettings.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val libraryQuery by viewModel.libraryFilterQuery.collectAsStateWithLifecycle()
    val importState by viewModel.importState.collectAsStateWithLifecycle()
    val searchState by viewModel.searchState.collectAsStateWithLifecycle()
    val smartMixState by viewModel.smartMixState.collectAsStateWithLifecycle()
    val spotifySession by viewModel.spotifySession.collectAsStateWithLifecycle()
    val spotifyUiState by viewModel.spotifyUiState.collectAsStateWithLifecycle()
    val externalLaunchUri by viewModel.externalLaunchUri.collectAsStateWithLifecycle()
    val actionBanner by viewModel.actionBanner.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val spotifyAuthLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        viewModel.handleSpotifyActivityResult(result.resultCode, result.data)
    }

    var showNowPlayingSheet by remember { mutableStateOf(false) }
    var notificationPrompted by remember { mutableStateOf(false) }
    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(playbackState.isPlaying) {
        if (playbackState.isPlaying && !notificationPrompted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPrompted = true
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(externalLaunchUri) {
        val target = externalLaunchUri ?: return@LaunchedEffect
        viewModel.consumeExternalLaunchUri()
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
        }
    }

    LaunchedEffect(sharedTikTokUrl) {
        if (!sharedTikTokUrl.isNullOrBlank()) {
            navController.navigate(AppRoute.Discover) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    LaunchedEffect(actionBanner, playbackState.playerError) {
        val msg = playbackState.playerError ?: actionBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.dismissBanner()
            viewModel.playbackController.clearError()
        }
    }

    val navigateToTab: (AppRoute) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        SeasonalParticlesOverlay(
            mode = playerSettings.seasonalParticles,
            pixelStyle = playerSettings.minecraftTextMode,
            modifier = Modifier.fillMaxSize()
        )
        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (isCompact) {
                Column {
                    AnimatedVisibility(visible = playbackState.currentTrack != null) {
                        MiniPlayerBar(
                            playbackState = playbackState,
                            onExpand = { showNowPlayingSheet = true },
                            onTogglePlayPause = { viewModel.playbackController.togglePlayPause() },
                            onNext = { viewModel.playbackController.skipNext() }
                        )
                    }
                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
                    NavigationBar(containerColor = MaterialTheme.colorScheme.background) {
                        APP_TABS.forEach { tab ->
                            val selected = currentDestination?.hasRoute(tab.route::class) == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.tag)
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (!isCompact) {
                NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                    APP_TABS.forEach { tab ->
                        val selected = currentDestination?.hasRoute(tab.route::class) == true
                        NavigationRailItem(
                            selected = selected,
                            onClick = { navigateToTab(tab.route) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = tab.label
                                )
                            },
                            label = { Text(tab.label) },
                            modifier = Modifier.testTag(tab.tag)
                        )
                    }
                }
            }

            Box(modifier = Modifier.weight(1f)) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.weight(1f)) {
                        NavHost(
                            navController = navController,
                            startDestination = AppRoute.Library
                        ) {
                            composable<AppRoute.Library> {
                                val playlists = (playlistsState as? com.example.viewmodel.SyncListState.Success)?.data.orEmpty()
                                LibraryScreen(
                                    tracks = tracks,
                                    playlists = playlists,
                                    selectedCategory = selectedCategory,
                                    searchQuery = libraryQuery,
                                    offlineMode = playerSettings.offlineMode,
                                    activeTrackId = playbackState.currentTrack?.trackId,
                                    onCategorySelected = viewModel::setCategoryFilter,
                                    onSearchQueryChanged = viewModel::setLibrarySearchQuery,
                                    onPlayTrack = viewModel::playTrackFromList,
                                    onAddTrackToPlaylist = viewModel::addTrackToPlaylist,
                                    onUpdateCategory = viewModel::updateTrackCategory,
                                    onDeleteTrack = viewModel::deleteTrack,
                                    onNavigateToDiscover = { navigateToTab(AppRoute.Discover) }
                                )
                            }
                            composable<AppRoute.Discover> {
                                DiscoverScreen(
                                    sharedTikTokUrl = sharedTikTokUrl,
                                    importState = importState,
                                    searchState = searchState,
                                    searchHistoryState = searchHistoryState,
                                    spotifySession = spotifySession,
                                    spotifyUiState = spotifyUiState,
                                    offlineMode = playerSettings.offlineMode,
                                    onClearSharedUrl = onClearSharedUrl,
                                    onImportTikTokUrl = viewModel::importTikTokLink,
                                    onImportLocalAudio = viewModel::importLocalAudio,
                                    onRunGroundedSearch = viewModel::runGroundedSearch,
                                    onDeleteSearchEntry = viewModel::deleteSearchEntry,
                                    onResetImportState = viewModel::resetImportState,
                                    onConnectSpotify = {
                                        val hostActivity = activity ?: return@DiscoverScreen
                                        viewModel.connectSpotify(hostActivity) { authIntent ->
                                            spotifyAuthLauncher.launch(authIntent)
                                        }
                                    },
                                    onDisconnectSpotify = viewModel::disconnectSpotify,
                                    onRefreshSpotifyPlaylists = viewModel::loadSpotifyPlaylists,
                                    onLoadSpotifyLiked = viewModel::loadSpotifyLikedTracks,
                                    onSearchSpotify = viewModel::searchSpotifyTracks,
                                    onImportSpotifyPlaylist = viewModel::importSpotifyPlaylist,
                                    onSaveSpotifyTrack = { spTrack -> viewModel.saveSpotifyTrack(spTrack) },
                                    onPlaySpotifyTrack = viewModel::playSpotifyTrackItem
                                )
                            }
                            composable<AppRoute.Playlists> {
                                PlaylistsScreen(
                                    isExpandedScreen = isExpanded,
                                    playlistsState = playlistsState,
                                    allTracks = tracks,
                                    smartMixState = smartMixState,
                                    onCreatePlaylist = viewModel::createPlaylist,
                                    onCurateSmartMix = viewModel::curateSmartPlaylist,
                                    onResetSmartMix = viewModel::resetSmartMixState,
                                    onPlayPlaylist = viewModel::playPlaylist,
                                    onPlayTrack = viewModel::playTrackFromList,
                                    onRemoveTrackFromPlaylist = viewModel::removeTrackFromPlaylist,
                                    onDeletePlaylist = viewModel::deletePlaylist
                                )
                            }
                            composable<AppRoute.SyncHub> {
                                SyncHubScreen(
                                    displayName = displayName,
                                    email = email,
                                    photoUrl = photoUrl,
                                    offlineMode = playerSettings.offlineMode,
                                    themeMode = playerSettings.themeMode,
                                    minecraftTextMode = playerSettings.minecraftTextMode,
                                    seasonalParticles = playerSettings.seasonalParticles,
                                    spotifySession = spotifySession,
                                    tracks = tracks,
                                    onToggleOfflineMode = viewModel::toggleOfflineMode,
                                    onSelectThemeMode = viewModel::setThemeMode,
                                    onToggleMinecraftText = viewModel::setMinecraftTextMode,
                                    onSelectSeasonalParticles = viewModel::setSeasonalParticles,
                                    onConnectSpotify = {
                                        val hostActivity = activity ?: return@SyncHubScreen
                                        viewModel.connectSpotify(hostActivity) { authIntent ->
                                            spotifyAuthLauncher.launch(authIntent)
                                        }
                                    },
                                    onDisconnectSpotify = viewModel::disconnectSpotify,
                                    onSyncSpotifyPlaylists = viewModel::loadSpotifyPlaylists,
                                    onSignOut = onSignOut
                                )
                            }
                        }
                    }

                    if (!isCompact && playbackState.currentTrack != null) {
                        MiniPlayerBar(
                            playbackState = playbackState,
                            onExpand = { showNowPlayingSheet = true },
                            onTogglePlayPause = { viewModel.playbackController.togglePlayPause() },
                            onNext = { viewModel.playbackController.skipNext() },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
    }

    if (showNowPlayingSheet && playbackState.currentTrack != null) {
        NowPlayingModalSheet(
            playbackState = playbackState,
            onDismiss = { showNowPlayingSheet = false },
            onTogglePlayPause = { viewModel.playbackController.togglePlayPause() },
            onNext = { viewModel.playbackController.skipNext() },
            onPrevious = { viewModel.playbackController.skipPrevious() },
            onSeekTo = { pos -> viewModel.playbackController.seekTo(pos) },
            onToggleShuffle = viewModel::toggleShuffle,
            onCycleRepeat = viewModel::cycleRepeatMode,
            onSelectSpeed = viewModel::setPlaybackSpeed
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
