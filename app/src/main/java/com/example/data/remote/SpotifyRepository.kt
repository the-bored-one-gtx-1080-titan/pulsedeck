package com.example.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class SpotifyPlaylistSummary(
    val id: String,
    val name: String,
    val description: String?,
    val ownerName: String,
    val trackCount: Int,
    val imageUrl: String?
)

data class SpotifyTrackItem(
    val id: String,
    val title: String,
    val artist: String,
    val albumName: String,
    val durationMs: Long,
    val artworkUrl: String?,
    val previewUrl: String?,
    val externalUrl: String?
) {
    fun preferredPlayableOrExternalUrl(): String? =
        previewUrl?.takeIf { it.isNotBlank() } ?: externalUrl?.takeIf { it.isNotBlank() }
}

class SpotifyRepository(
    private val authManager: SpotifyAuthManager,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
) {
    suspend fun fetchUserPlaylists(limit: Int = 30): Result<List<SpotifyPlaylistSummary>> =
        executeAuthorizedGet(
            "https://api.spotify.com/v1/me/playlists".toHttpUrl().newBuilder()
                .addQueryParameter("limit", limit.coerceIn(1, 50).toString())
                .build()
                .toString()
        ) { root ->
            parsePlaylistArray(root.optJSONArray("items"))
        }

    suspend fun fetchPlaylistTracks(playlistId: String, limit: Int = 40): Result<List<SpotifyTrackItem>> =
        executeAuthorizedGet(
            "https://api.spotify.com/v1/playlists".toHttpUrl().newBuilder()
                .addPathSegment(playlistId)
                .addPathSegment("tracks")
                .addQueryParameter("limit", limit.coerceIn(1, 50).toString())
                .build()
                .toString()
        ) { root ->
            val items = root.optJSONArray("items") ?: return@executeAuthorizedGet emptyList()
            buildList {
                for (i in 0 until items.length()) {
                    val entry = items.optJSONObject(i) ?: continue
                    if (entry.optBoolean("is_local", false)) continue
                    val trackObj = entry.optJSONObject("track") ?: continue
                    parseTrackObject(trackObj)?.let { add(it) }
                }
            }
        }

    suspend fun fetchLikedTracks(limit: Int = 30): Result<List<SpotifyTrackItem>> =
        executeAuthorizedGet(
            "https://api.spotify.com/v1/me/tracks".toHttpUrl().newBuilder()
                .addQueryParameter("limit", limit.coerceIn(1, 50).toString())
                .build()
                .toString()
        ) { root ->
            val items = root.optJSONArray("items") ?: return@executeAuthorizedGet emptyList()
            buildList {
                for (i in 0 until items.length()) {
                    val entry = items.optJSONObject(i) ?: continue
                    val trackObj = entry.optJSONObject("track") ?: continue
                    parseTrackObject(trackObj)?.let { add(it) }
                }
            }
        }

    suspend fun searchTracks(query: String, limit: Int = 20): Result<List<SpotifyTrackItem>> {
        val clean = query.trim()
        if (clean.isBlank()) return Result.success(emptyList())
        return executeAuthorizedGet(
            "https://api.spotify.com/v1/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", clean)
                .addQueryParameter("type", "track")
                .addQueryParameter("limit", limit.coerceIn(1, 30).toString())
                .build()
                .toString()
        ) { root ->
            val tracksObj = root.optJSONObject("tracks") ?: return@executeAuthorizedGet emptyList()
            val items = tracksObj.optJSONArray("items") ?: return@executeAuthorizedGet emptyList()
            buildList {
                for (i in 0 until items.length()) {
                    val trackObj = items.optJSONObject(i) ?: continue
                    parseTrackObject(trackObj)?.let { add(it) }
                }
            }
        }
    }

    private suspend fun <T> executeAuthorizedGet(
        url: String,
        parser: (JSONObject) -> T
    ): Result<T> {
        val token = authManager.getValidAccessToken().getOrElse { return Result.failure(it) }
        return withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val msg = runCatching {
                            JSONObject(body).optJSONObject("error")?.optString("message")
                        }.getOrNull()?.takeIf { it.isNotBlank() }
                        val finalMsg = when (response.code) {
                            403 -> msg ?: "Spotify Beta access: your Spotify email must be added to the app's Users list in the Spotify Developer Dashboard while in Development Mode."
                            429 -> "Spotify rate limit reached — please wait a moment and try again."
                            else -> msg ?: "Spotify request failed (${response.code})."
                        }
                        throw IllegalStateException(finalMsg)
                    }
                    parser(JSONObject(body))
                }
            }
        }
    }

    companion object {
        internal fun parsePlaylistArray(items: JSONArray?): List<SpotifyPlaylistSummary> {
            if (items == null) return emptyList()
            return buildList {
                for (i in 0 until items.length()) {
                    val obj = items.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val name = obj.optString("name").takeIf { it.isNotBlank() } ?: "Spotify Playlist"
                    val desc = obj.optString("description").takeIf { it.isNotBlank() }
                    val owner = obj.optJSONObject("owner")?.optString("display_name")?.takeIf { it.isNotBlank() }
                        ?: "Spotify"
                    val count = obj.optJSONObject("tracks")?.optInt("total", 0) ?: 0
                    val img = firstImageUrl(obj.optJSONArray("images"))
                    add(
                        SpotifyPlaylistSummary(
                            id = id,
                            name = name,
                            description = desc,
                            ownerName = owner,
                            trackCount = count,
                            imageUrl = img
                        )
                    )
                }
            }
        }

        internal fun parseTrackObject(obj: JSONObject): SpotifyTrackItem? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            val title = obj.optString("name").takeIf { it.isNotBlank() } ?: return null
            val artistsArr = obj.optJSONArray("artists")
            val artist = buildString {
                if (artistsArr != null) {
                    for (j in 0 until artistsArr.length()) {
                        val name = artistsArr.optJSONObject(j)?.optString("name")?.takeIf { it.isNotBlank() }
                        if (name != null) {
                            if (isNotEmpty()) append(", ")
                            append(name)
                        }
                    }
                }
            }.ifBlank { "Spotify Artist" }
            val album = obj.optJSONObject("album")
            val albumName = album?.optString("name").orEmpty()
            val artworkUrl = firstImageUrl(album?.optJSONArray("images"))
            val durationMs = obj.optLong("duration_ms", 0L).coerceAtLeast(0L)
            val previewUrl = obj.optString("preview_url")
                .takeIf { it.isNotBlank() && it != "null" && it.startsWith("https://") }
            val externalUrl = obj.optJSONObject("external_urls")
                ?.optString("spotify")
                ?.takeIf { it.isNotBlank() && it.startsWith("https://") }

            return SpotifyTrackItem(
                id = id,
                title = title,
                artist = artist,
                albumName = albumName,
                durationMs = durationMs,
                artworkUrl = artworkUrl,
                previewUrl = previewUrl,
                externalUrl = externalUrl
            )
        }

        private fun firstImageUrl(images: JSONArray?): String? {
            if (images == null || images.length() == 0) return null
            return images.optJSONObject(0)?.optString("url")
                ?.takeIf { it.isNotBlank() && it.startsWith("https://") }
        }
    }
}
