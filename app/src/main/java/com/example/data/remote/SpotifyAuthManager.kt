package com.example.data.remote

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.BuildConfig
import com.spotify.sdk.android.auth.AuthorizationClient
import com.spotify.sdk.android.auth.AuthorizationRequest
import com.spotify.sdk.android.auth.AuthorizationResponse
import com.spotify.sdk.android.auth.PKCEInformation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.spotifyDataStore: DataStore<Preferences> by preferencesDataStore(name = "pulsedeck_spotify_auth")

data class SpotifySessionInfo(
    val isConfigured: Boolean = false,
    val isConnected: Boolean = false,
    val displayName: String? = null,
    val productTier: String? = null,
    val avatarUrl: String? = null
)

class SpotifyAuthManager(
    private val context: Context,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
) {
    private val refreshMutex = Mutex()

    private val keyAccessToken = stringPreferencesKey("sp_access_enc")
    private val keyRefreshToken = stringPreferencesKey("sp_refresh_enc")
    private val keyExpiresAt = longPreferencesKey("sp_expires_at")
    private val keyDisplayName = stringPreferencesKey("sp_display_name")
    private val keyProductTier = stringPreferencesKey("sp_product_tier")
    private val keyAvatarUrl = stringPreferencesKey("sp_avatar_url")
    private val keyPendingVerifier = stringPreferencesKey("sp_pending_verifier")
    private val keyPendingState = stringPreferencesKey("sp_pending_state")

    val clientId: String
        get() = BuildConfig.SPOTIFY_CLIENT_ID.trim().trim('"').trim('\'')

    val isConfigured: Boolean
        get() = clientId.isNotBlank() && clientId != PLACEHOLDER_CLIENT_ID

    val sessionFlow: Flow<SpotifySessionInfo> = context.spotifyDataStore.data.map { prefs ->
        val hasRefresh = !prefs[keyRefreshToken].isNullOrBlank()
        val hasAccess = !prefs[keyAccessToken].isNullOrBlank()
        SpotifySessionInfo(
            isConfigured = isConfigured,
            isConnected = isConfigured && (hasRefresh || hasAccess),
            displayName = prefs[keyDisplayName],
            productTier = prefs[keyProductTier],
            avatarUrl = prefs[keyAvatarUrl]
        )
    }

    suspend fun createAuthorizationIntent(activity: Activity): Result<Intent> {
        if (!isConfigured) {
            return Result.failure(
                IllegalStateException(
                    "SPOTIFY_CLIENT_ID is not configured yet. Add it in AI Studio Secrets and register $REDIRECT_URI in the Spotify Developer Dashboard."
                )
            )
        }
        val verifier = PkceHelper.generateCodeVerifier()
        val challenge = PkceHelper.computeCodeChallenge(verifier)
        val state = PkceHelper.generateStateToken()

        context.spotifyDataStore.edit { prefs ->
            prefs[keyPendingVerifier] = SpotifyTokenCipher.encrypt(verifier)
            prefs[keyPendingState] = state
        }

        val request = AuthorizationRequest.Builder(
            clientId,
            AuthorizationResponse.Type.CODE,
            REDIRECT_URI
        )
            .setScopes(SCOPES_ARRAY)
            .setState(state)
            .setShowDialog(false)
            .setPkceInformation(PKCEInformation.sha256(verifier, challenge))
            .build()

        return Result.success(AuthorizationClient.createLoginActivityIntent(activity, request))
    }

    suspend fun handleAuthorizationActivityResult(
        resultCode: Int,
        data: Intent?
    ): Result<SpotifySessionInfo> {
        val response = AuthorizationClient.getResponse(resultCode, data)
        val prefs = context.spotifyDataStore.data.first()
        val expectedState = prefs[keyPendingState].orEmpty()
        val encryptedVerifier = prefs[keyPendingVerifier].orEmpty()
        clearPendingPkce()

        return when (response.type) {
            AuthorizationResponse.Type.CODE -> {
                val returnedState = response.state.orEmpty()
                if (expectedState.isNotBlank() && returnedState.isNotBlank() &&
                    !MessageDigest.isEqual(
                        returnedState.toByteArray(StandardCharsets.UTF_8),
                        expectedState.toByteArray(StandardCharsets.UTF_8)
                    )
                ) {
                    return Result.failure(SecurityException("Spotify OAuth state mismatch. Please retry connecting."))
                }

                // If auth SDK completed PKCE token exchange internally, save session directly.
                val sdkAccessToken = response.accessToken.orEmpty()
                if (sdkAccessToken.isNotBlank()) {
                    return saveAndFetchProfile(
                        accessToken = sdkAccessToken,
                        refreshToken = response.refreshToken.orEmpty(),
                        expiresInSec = response.expiresIn.toLong().coerceAtLeast(3600L)
                    )
                }

                val code = response.code.orEmpty().trim()
                val verifier = SpotifyTokenCipher.decrypt(encryptedVerifier)
                if (code.isBlank() || verifier.isBlank()) {
                    return Result.failure(IllegalStateException("Missing Spotify authorization code or PKCE verifier."))
                }
                exchangeCodeForTokens(code, verifier)
            }
            AuthorizationResponse.Type.TOKEN -> {
                val accessToken = response.accessToken.orEmpty()
                if (accessToken.isBlank()) {
                    return Result.failure(IllegalStateException("Spotify returned an empty access token."))
                }
                saveAndFetchProfile(
                    accessToken = accessToken,
                    refreshToken = response.refreshToken.orEmpty(),
                    expiresInSec = response.expiresIn.toLong().coerceAtLeast(3600L)
                )
            }
            AuthorizationResponse.Type.ERROR -> {
                val err = response.error?.takeIf { it.isNotBlank() } ?: "Authorization denied"
                Result.failure(IllegalStateException("Spotify sign-in failed: $err"))
            }
            AuthorizationResponse.Type.CANCELLED,
            AuthorizationResponse.Type.EMPTY,
            AuthorizationResponse.Type.UNKNOWN -> {
                Result.failure(IllegalStateException("Spotify sign-in was cancelled."))
            }
        }
    }

    suspend fun handleRedirectUri(uri: Uri): Result<SpotifySessionInfo> {
        if (uri.scheme != CALLBACK_SCHEME || uri.host != CALLBACK_HOST) {
            return Result.failure(IllegalArgumentException("Unrecognized Spotify callback URI."))
        }
        val oauthError = uri.getQueryParameter("error")
        if (!oauthError.isNullOrBlank()) {
            clearPendingPkce()
            return Result.failure(IllegalStateException("Spotify sign-in was cancelled or denied ($oauthError)."))
        }

        val code = uri.getQueryParameter("code").orEmpty().trim()
        val returnedState = uri.getQueryParameter("state").orEmpty()
        if (code.isBlank() || returnedState.isBlank()) {
            clearPendingPkce()
            return Result.failure(IllegalStateException("Missing Spotify authorization code or state."))
        }

        val prefs = context.spotifyDataStore.data.first()
        val expectedState = prefs[keyPendingState].orEmpty()
        val encryptedVerifier = prefs[keyPendingVerifier].orEmpty()
        clearPendingPkce()

        if (expectedState.isBlank() || encryptedVerifier.isBlank() ||
            !MessageDigest.isEqual(
                returnedState.toByteArray(StandardCharsets.UTF_8),
                expectedState.toByteArray(StandardCharsets.UTF_8)
            )
        ) {
            return Result.failure(SecurityException("Spotify OAuth state mismatch. Please retry connecting."))
        }

        val verifier = SpotifyTokenCipher.decrypt(encryptedVerifier)
        if (verifier.isBlank()) {
            return Result.failure(SecurityException("Could not restore PKCE verifier."))
        }

        return exchangeCodeForTokens(code, verifier)
    }

    suspend fun getValidAccessToken(): Result<String> = refreshMutex.withLock {
        if (!isConfigured) {
            return@withLock Result.failure(IllegalStateException("Spotify Client ID not configured."))
        }
        val prefs = context.spotifyDataStore.data.first()
        val encryptedAccess = prefs[keyAccessToken].orEmpty()
        val encryptedRefresh = prefs[keyRefreshToken].orEmpty()
        val expiresAt = prefs[keyExpiresAt] ?: 0L

        val access = if (encryptedAccess.isNotBlank()) SpotifyTokenCipher.decrypt(encryptedAccess) else ""
        if (access.isNotBlank() && System.currentTimeMillis() + 60_000L < expiresAt) {
            return@withLock Result.success(access)
        }

        val refresh = if (encryptedRefresh.isNotBlank()) SpotifyTokenCipher.decrypt(encryptedRefresh) else ""
        if (refresh.isBlank()) {
            return@withLock Result.failure(IllegalStateException("Spotify session expired. Please reconnect Spotify."))
        }

        refreshTokens(refresh)
    }

    suspend fun disconnect() {
        context.spotifyDataStore.edit { it.clear() }
    }

    private suspend fun clearPendingPkce() {
        context.spotifyDataStore.edit { prefs ->
            prefs.remove(keyPendingVerifier)
            prefs.remove(keyPendingState)
        }
    }

    private suspend fun exchangeCodeForTokens(code: String, verifier: String): Result<SpotifySessionInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val form = FormBody.Builder()
                    .add("client_id", clientId)
                    .add("grant_type", "authorization_code")
                    .add("code", code)
                    .add("redirect_uri", REDIRECT_URI)
                    .add("code_verifier", verifier)
                    .build()

                val request = Request.Builder()
                    .url(TOKEN_ENDPOINT)
                    .post(form)
                    .build()

                val tokenJson = httpClient.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val msg = runCatching { JSONObject(raw).optString("error_description") }.getOrNull()
                        throw IllegalStateException(
                            msg?.takeIf { it.isNotBlank() } ?: "Spotify token exchange failed (${response.code})."
                        )
                    }
                    JSONObject(raw)
                }

                val accessToken = tokenJson.getString("access_token")
                val refreshToken = tokenJson.optString("refresh_token", "")
                val expiresInSec = tokenJson.optLong("expires_in", 3600L)
                saveAndFetchProfile(accessToken, refreshToken, expiresInSec).getOrThrow()
            }
        }

    private suspend fun saveAndFetchProfile(
        accessToken: String,
        refreshToken: String,
        expiresInSec: Long
    ): Result<SpotifySessionInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val expiresAt = System.currentTimeMillis() + (expiresInSec * 1000L)
            val profile = fetchMeProfile(accessToken)
            saveSession(
                accessToken = accessToken,
                refreshToken = refreshToken,
                expiresAtMs = expiresAt,
                displayName = profile.displayName,
                productTier = profile.productTier,
                avatarUrl = profile.avatarUrl
            )
            SpotifySessionInfo(
                isConfigured = true,
                isConnected = true,
                displayName = profile.displayName,
                productTier = profile.productTier,
                avatarUrl = profile.avatarUrl
            )
        }
    }

    private suspend fun refreshTokens(refreshToken: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val form = FormBody.Builder()
                .add("client_id", clientId)
                .add("grant_type", "refresh_token")
                .add("refresh_token", refreshToken)
                .build()

            val request = Request.Builder()
                .url(TOKEN_ENDPOINT)
                .post(form)
                .build()

            val tokenJson = httpClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    if (response.code == 400 || response.code == 401) {
                        context.spotifyDataStore.edit { it.clear() }
                    }
                    throw IllegalStateException("Spotify session refresh failed (${response.code}). Please reconnect.")
                }
                JSONObject(raw)
            }

            val nextAccess = tokenJson.getString("access_token")
            val nextRefresh = tokenJson.optString("refresh_token").takeIf { it.isNotBlank() } ?: refreshToken
            val expiresInSec = tokenJson.optLong("expires_in", 3600L)
            val expiresAt = System.currentTimeMillis() + (expiresInSec * 1000L)

            context.spotifyDataStore.edit { prefs ->
                prefs[keyAccessToken] = SpotifyTokenCipher.encrypt(nextAccess)
                prefs[keyRefreshToken] = SpotifyTokenCipher.encrypt(nextRefresh)
                prefs[keyExpiresAt] = expiresAt
            }
            nextAccess
        }
    }

    private fun fetchMeProfile(accessToken: String): MeProfile {
        val request = Request.Builder()
            .url("https://api.spotify.com/v1/me")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        return httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                MeProfile("Spotify Listener", null, null)
            } else {
                val json = JSONObject(response.body?.string().orEmpty())
                val name = json.optString("display_name").takeIf { it.isNotBlank() }
                    ?: json.optString("id").takeIf { it.isNotBlank() }
                    ?: "Spotify Listener"
                val product = json.optString("product").takeIf { it.isNotBlank() }
                val images = json.optJSONArray("images")
                val avatar = if (images != null && images.length() > 0) {
                    images.optJSONObject(0)?.optString("url")?.takeIf { it.isNotBlank() }
                } else null
                MeProfile(name, product, avatar)
            }
        }
    }

    private suspend fun saveSession(
        accessToken: String,
        refreshToken: String,
        expiresAtMs: Long,
        displayName: String,
        productTier: String?,
        avatarUrl: String?
    ) {
        context.spotifyDataStore.edit { prefs ->
            prefs[keyAccessToken] = SpotifyTokenCipher.encrypt(accessToken)
            if (refreshToken.isNotBlank()) {
                prefs[keyRefreshToken] = SpotifyTokenCipher.encrypt(refreshToken)
            }
            prefs[keyExpiresAt] = expiresAtMs
            prefs[keyDisplayName] = displayName
            if (!productTier.isNullOrBlank()) prefs[keyProductTier] = productTier else prefs.remove(keyProductTier)
            if (!avatarUrl.isNullOrBlank()) prefs[keyAvatarUrl] = avatarUrl else prefs.remove(keyAvatarUrl)
        }
    }

    private data class MeProfile(
        val displayName: String,
        val productTier: String?,
        val avatarUrl: String?
    )

    companion object {
        const val CALLBACK_SCHEME = "pulsedeck"
        const val CALLBACK_HOST = "spotify-callback"
        const val REDIRECT_URI = "$CALLBACK_SCHEME://$CALLBACK_HOST"
        private const val PLACEHOLDER_CLIENT_ID = "YOUR_SPOTIFY_CLIENT_ID"
        private const val TOKEN_ENDPOINT = "https://accounts.spotify.com/api/token"
        private val SCOPES_ARRAY = arrayOf(
            "user-read-private",
            "user-library-read",
            "playlist-read-private",
            "playlist-read-collaborative"
        )
    }
}

internal object PkceHelper {
    private val random = SecureRandom()
    private const val UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"

    fun generateCodeVerifier(length: Int = 64): String {
        val safeLen = length.coerceIn(43, 128)
        return buildString(safeLen) {
            repeat(safeLen) {
                append(UNRESERVED[random.nextInt(UNRESERVED.length)])
            }
        }
    }

    fun computeCodeChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(StandardCharsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun generateStateToken(): String {
        val bytes = ByteArray(24)
        random.nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }
}

internal object SpotifyTokenCipher {
    private const val KEY_ALIAS = "pulsedeck_spotify_token_aes_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private fun getOrCreateKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey) ?: run {
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            gen.init(spec)
            gen.generateKey()
        }
    }.getOrNull()

    fun encrypt(plainText: String): String {
        val key = getOrCreateKey()
            ?: return "b64:" + Base64.encodeToString(plainText.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ct = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteArray(iv.size + ct.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ct, 0, combined, iv.size, ct.size)
        return "gcm:" + Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    fun decrypt(payload: String): String = runCatching {
        when {
            payload.startsWith("gcm:") -> {
                val key = getOrCreateKey() ?: return@runCatching ""
                val combined = Base64.decode(payload.removePrefix("gcm:"), Base64.NO_WRAP)
                if (combined.size <= 12) return@runCatching ""
                val iv = combined.copyOfRange(0, 12)
                val ct = combined.copyOfRange(12, combined.size)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                String(cipher.doFinal(ct), StandardCharsets.UTF_8)
            }
            payload.startsWith("b64:") -> {
                String(Base64.decode(payload.removePrefix("b64:"), Base64.NO_WRAP), StandardCharsets.UTF_8)
            }
            else -> ""
        }
    }.getOrDefault("")
}
