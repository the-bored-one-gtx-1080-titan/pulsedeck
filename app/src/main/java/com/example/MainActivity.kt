package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.local.OfflinePreferences
import com.example.data.local.PulseDatabase
import com.example.data.media.TikTokAudioResolver
import com.example.data.remote.AiDiscoveryRepository
import com.example.data.remote.PulseSyncRepository
import com.example.data.remote.SpotifyAuthManager
import com.example.data.remote.SpotifyRepository
import com.example.player.DynamicArtworkPalette
import com.example.player.PlaybackController
import com.example.security.configureAppCheck
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.signOutUser
import com.example.ui.screens.PulseDeckApp
import com.example.ui.theme.PulseDeckTheme
import com.example.viewmodel.PulseDeckViewModel
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

internal fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { auth ->
        trySend(auth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

class MainActivity : ComponentActivity() {
    private var incomingSharedUrl by mutableStateOf<String?>(null)
    private var incomingSpotifyCallbackUri by mutableStateOf<Uri?>(null)

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Step 1: Configure App Check with launch intent BEFORE UI or Firebase operations
        configureAppCheck(this, intent)
        handleIncomingIntent(intent)

        enableEdgeToEdge()
        setContent {
            val widthSizeClass = calculateWindowSizeClass(this).widthSizeClass
            RootEntry(
                widthSizeClass = widthSizeClass,
                sharedTikTokUrl = incomingSharedUrl,
                spotifyCallbackUri = incomingSpotifyCallbackUri,
                onClearSharedUrl = { incomingSharedUrl = null },
                onClearSpotifyCallback = { incomingSpotifyCallbackUri = null }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!text.isNullOrBlank()) {
                incomingSharedUrl = text
            }
        }
        val data = intent?.data
        if (data != null &&
            data.scheme == SpotifyAuthManager.CALLBACK_SCHEME &&
            data.host == SpotifyAuthManager.CALLBACK_HOST
        ) {
            incomingSpotifyCallbackUri = data
        }
    }
}

@Composable
private fun RootEntry(
    widthSizeClass: androidx.compose.material3.windowsizeclass.WindowWidthSizeClass,
    sharedTikTokUrl: String?,
    spotifyCallbackUri: Uri?,
    onClearSharedUrl: () -> Unit,
    onClearSpotifyCallback: () -> Unit
) {
    val context = LocalContext.current
    val isFirebaseReady = remember(context) {
        FirebaseApp.getApps(context).isNotEmpty() ||
            runCatching { FirebaseApp.initializeApp(context) != null }.getOrDefault(false)
    }

    if (!isFirebaseReady) {
        PulseDeckTheme {
            AuthScreen(onAuthSuccess = {})
        }
        return
    }

    val auth = Firebase.auth
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        PulseDeckTheme {
            AuthScreen(onAuthSuccess = {})
        }
    } else {
        key(user.uid) {
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val credentialManager = remember(context) { CredentialManager.create(context) }

            val vm: PulseDeckViewModel = viewModel(
                key = user.uid,
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY])
                        val dbId = app.getString(R.string.firestore_database_id)
                        val firestore = FirebaseFirestore.getInstance(dbId)
                        val roomDb = PulseDatabase.getInstance(app)
                        val spotifyAuth = SpotifyAuthManager(app)
                        PulseDeckViewModel(
                            currentUserId = user.uid,
                            displayName = user.displayName ?: "PulseDeck Listener",
                            email = user.email,
                            photoUrl = user.photoUrl?.toString(),
                            syncRepository = PulseSyncRepository(firestore),
                            localTrackDao = roomDb.localTrackDao(),
                            offlinePreferences = OfflinePreferences(app),
                            tikTokResolver = TikTokAudioResolver(app),
                            aiRepository = AiDiscoveryRepository(),
                            spotifyAuthManager = spotifyAuth,
                            spotifyRepository = SpotifyRepository(spotifyAuth),
                            playbackController = PlaybackController(app)
                        )
                    }
                }
            )

            LaunchedEffect(spotifyCallbackUri) {
                val callbackUri = spotifyCallbackUri ?: return@LaunchedEffect
                onClearSpotifyCallback()
                vm.handleSpotifyCallback(callbackUri)
            }

            val playbackState by vm.playbackState.collectAsStateWithLifecycle()
            val playerSettings by vm.playerSettings.collectAsStateWithLifecycle()
            PulseDeckTheme(
                themeMode = playerSettings.themeMode,
                minecraftTextMode = playerSettings.minecraftTextMode,
                artworkPalette = if (playbackState.currentTrack != null) {
                    playbackState.artworkPalette
                } else {
                    DynamicArtworkPalette()
                }
            ) {
                PulseDeckApp(
                    viewModel = vm,
                    widthSizeClass = widthSizeClass,
                    displayName = user.displayName ?: "PulseDeck Listener",
                    email = user.email,
                    photoUrl = user.photoUrl?.toString(),
                    sharedTikTokUrl = sharedTikTokUrl,
                    onClearSharedUrl = onClearSharedUrl,
                    onSignOut = {
                        signOutUser(credentialManager, scope)
                    }
                )
            }
        }
    }
}
