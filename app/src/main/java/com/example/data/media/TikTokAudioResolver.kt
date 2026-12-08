package com.example.data.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ResolvedAudioResult(
    val trackId: String,
    val title: String,
    val artist: String,
    val sourceUrl: String?,
    val artworkUrl: String?,
    val localFilePath: String,
    val fileSizeBytes: Long,
    val durationMs: Long
)

class TikTokAudioResolver(
    private val context: Context,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()
) {
    private val audioDir: File
        get() = File(context.filesDir, "audio").apply { if (!exists()) mkdirs() }

    fun isTikTokUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim().lowercase()
        return trimmed.startsWith("http") &&
            ("tiktok.com/" in trimmed || "vm.tiktok.com/" in trimmed || "vt.tiktok.com/" in trimmed)
    }

    suspend fun importLocalAudio(uri: Uri): Result<ResolvedAudioResult> = withContext(Dispatchers.IO) {
        try {
            val trackId = "loc_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            var displayName = "Imported Track"
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0 && cursor.moveToFirst()) {
                    displayName = cursor.getString(nameIndex) ?: displayName
                }
            }
            val ext = displayName.substringAfterLast('.', "m4a")
                .lowercase()
                .takeIf { it in setOf("mp3", "m4a", "wav", "ogg", "aac", "flac") } ?: "m4a"
            val destFile = File(audioDir, "$trackId.$ext")

            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return@withContext Result.failure(IllegalStateException("Could not open selected audio file."))

            if (destFile.length() == 0L) {
                destFile.delete()
                return@withContext Result.failure(IllegalStateException("Selected audio file was empty."))
            }

            val (metaTitle, metaArtist, durationMs) = extractAudioMetadata(destFile)
            val fallbackTitle = displayName.substringBeforeLast('.').replace('_', ' ').trim()
            Result.success(
                ResolvedAudioResult(
                    trackId = trackId,
                    title = metaTitle ?: fallbackTitle.ifBlank { "Local Audio" },
                    artist = metaArtist ?: "Local Import",
                    sourceUrl = null,
                    artworkUrl = null,
                    localFilePath = destFile.absolutePath,
                    fileSizeBytes = destFile.length(),
                    durationMs = durationMs
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun resolveAndDownloadTikTok(
        rawUrl: String,
        onProgress: (Float) -> Unit = {}
    ): Result<ResolvedAudioResult> = withContext(Dispatchers.IO) {
        val cleanUrl = extractFirstUrl(rawUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("Please enter a valid TikTok share URL."))

        if (!isTikTokUrl(cleanUrl)) {
            return@withContext Result.failure(IllegalArgumentException("URL must be a public tiktok.com share link."))
        }

        try {
            onProgress(0.1f)
            val (oEmbedTitle, oEmbedAuthor, oEmbedThumb) = fetchOEmbedMetadata(cleanUrl)
            onProgress(0.25f)

            val pageReq = Request.Builder()
                .url(cleanUrl)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
                )
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()

            var resolvedPageUrl = cleanUrl
            val html = client.newCall(pageReq).execute().use { resp ->
                resolvedPageUrl = resp.request.url.toString()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException(
                            "TikTok returned HTTP ${resp.code}. Ensure the video is public or import local audio instead."
                        )
                    )
                }
                resp.body?.string().orEmpty()
            }

            onProgress(0.45f)
            val parsed = parseTikTokPageJson(html)
            val mediaUrl = parsed.audioUrl ?: parsed.videoUrl
                ?: return@withContext Result.failure(
                    IllegalStateException(
                        "TikTok did not expose a direct public audio stream for this link (it may require login or be region-restricted). " +
                            "Try another public link, search the track via Search Grounding, or import a local audio file."
                    )
                )

            val trackId = "tt_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val ext = if (parsed.audioUrl != null) "mp3" else "mp4"
            val destFile = File(audioDir, "$trackId.$ext")

            val downloadReq = Request.Builder()
                .url(mediaUrl)
                .header("Referer", "https://www.tiktok.com/")
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
                )
                .build()

            client.newCall(downloadReq).execute().use { mediaResp ->
                if (!mediaResp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("Audio stream download failed (HTTP ${mediaResp.code}).")
                    )
                }
                val body = mediaResp.body
                    ?: return@withContext Result.failure(IllegalStateException("Audio stream body was empty."))
                val totalBytes = body.contentLength().coerceAtLeast(1L)
                body.byteStream().use { input ->
                    FileOutputStream(destFile).use { output ->
                        val buffer = ByteArray(8192)
                        var bytesReadTotal = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            bytesReadTotal += read
                            val fraction = (bytesReadTotal.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            onProgress(0.45f + fraction * 0.5f)
                        }
                    }
                }
            }

            if (!destFile.exists() || destFile.length() < 1024L) {
                destFile.delete()
                return@withContext Result.failure(
                    IllegalStateException("Downloaded audio file was incomplete or blocked by TikTok.")
                )
            }

            val (metaTitle, metaArtist, durationMs) = extractAudioMetadata(destFile)
            onProgress(1.0f)

            val finalTitle = parsed.musicTitle ?: oEmbedTitle ?: metaTitle ?: "TikTok Audio"
            val finalArtist = parsed.musicAuthor ?: oEmbedAuthor ?: metaArtist ?: "@tiktok"

            Result.success(
                ResolvedAudioResult(
                    trackId = trackId,
                    title = finalTitle.take(200),
                    artist = finalArtist.take(120),
                    sourceUrl = resolvedPageUrl.take(800),
                    artworkUrl = (parsed.coverUrl ?: oEmbedThumb)?.take(800),
                    localFilePath = destFile.absolutePath,
                    fileSizeBytes = destFile.length(),
                    durationMs = durationMs
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun extractFirstUrl(text: String): String? {
        val match = Regex("https?://\\S+").find(text.trim())
        return match?.value?.trimEnd('.', ',', ')', ']')
    }

    private fun fetchOEmbedMetadata(url: String): Triple<String?, String?, String?> {
        return try {
            val encoded = URLEncoder.encode(url, "UTF-8")
            val req = Request.Builder()
                .url("https://www.tiktok.com/oembed?url=$encoded")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return Triple(null, null, null)
                val body = resp.body?.string() ?: return Triple(null, null, null)
                val json = JSONObject(body)
                Triple(
                    json.optString("title").takeIf { it.isNotBlank() },
                    json.optString("author_name").takeIf { it.isNotBlank() },
                    json.optString("thumbnail_url").takeIf { it.isNotBlank() }
                )
            }
        } catch (_: Exception) {
            Triple(null, null, null)
        }
    }

    private data class ParsedTikTokMedia(
        val audioUrl: String? = null,
        val videoUrl: String? = null,
        val musicTitle: String? = null,
        val musicAuthor: String? = null,
        val coverUrl: String? = null
    )

    private fun parseTikTokPageJson(html: String): ParsedTikTokMedia {
        val universalRegex = Regex(
            "<script[^>]*id=\"__UNIVERSAL_DATA_FOR_REHYDRATION__\"[^>]*>(.*?)</script>",
            RegexOption.DOT_MATCHES_ALL
        )
        val rawJson = universalRegex.find(html)?.groupValues?.getOrNull(1) ?: return ParsedTikTokMedia()
        return try {
            val root = JSONObject(rawJson)
            val defaultScope = root.optJSONObject("__DEFAULT_SCOPE__") ?: return ParsedTikTokMedia()
            val videoDetail = defaultScope.optJSONObject("webapp.video-detail") ?: return ParsedTikTokMedia()
            val itemStruct = videoDetail.optJSONObject("itemInfo")?.optJSONObject("itemStruct")
                ?: return ParsedTikTokMedia()

            val music = itemStruct.optJSONObject("music")
            val video = itemStruct.optJSONObject("video")
            val audioUrl = music?.optString("playUrl")?.takeIf { it.startsWith("http") }
            val videoUrl = video?.optString("playAddr")?.takeIf { it.startsWith("http") }
                ?: video?.optString("downloadAddr")?.takeIf { it.startsWith("http") }
            val coverUrl = music?.optString("coverLarge")?.takeIf { it.startsWith("http") }
                ?: video?.optString("cover")?.takeIf { it.startsWith("http") }

            ParsedTikTokMedia(
                audioUrl = audioUrl,
                videoUrl = videoUrl,
                musicTitle = music?.optString("title")?.takeIf { it.isNotBlank() },
                musicAuthor = music?.optString("authorName")?.takeIf { it.isNotBlank() },
                coverUrl = coverUrl
            )
        } catch (_: Exception) {
            ParsedTikTokMedia()
        }
    }

    private fun extractAudioMetadata(file: File): Triple<String?, String?, Long> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() }
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.takeIf { it.isNotBlank() }
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            Triple(title, artist, duration.coerceAtLeast(0L))
        } catch (_: Exception) {
            Triple(null, null, 0L)
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }
}
