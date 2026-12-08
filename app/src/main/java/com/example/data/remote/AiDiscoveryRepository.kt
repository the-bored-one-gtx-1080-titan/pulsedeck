package com.example.data.remote

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "AiDiscoveryRepo"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

data class GroundedSearchResult(
    val query: String,
    val summary: String,
    val resolvedTitle: String?,
    val resolvedArtist: String?,
    val suggestedCategory: String,
    val sourceLinks: List<String>,
    val webSearchQueries: List<String>
)

data class SmartMixPlan(
    val playlistName: String,
    val categoryTag: String,
    val description: String,
    val orderedTrackIds: List<String>,
    val curationNotes: String
)

class AiDiscoveryRepository {
    // 1. Search Grounding Model: gemini-4-hydrogen with Google Search tool + LOW thinking
    private val groundedSearchModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            tools = listOf(Tool.googleSearch()),
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            },
            systemInstruction = content {
                text(
                    "You are PulseDeck's music discovery assistant. Identify TikTok sounds, original songs, " +
                        "artists, and audio trends accurately using Google Search grounding. Keep responses concise, " +
                        "and include a clear line 'TRACK: <Song Title> — <Artist>' and 'CATEGORY: <Genre/Mood>' when identifiable."
                )
            }
        )
    }

    private val searchFallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            },
            systemInstruction = content {
                text(
                    "You are PulseDeck's music discovery assistant. Help identify TikTok sounds, original songs, " +
                        "and artists concisely, noting 'TRACK: <Song Title> — <Artist>' and 'CATEGORY: <Genre/Mood>' when possible."
                )
            }
        )
    }

    // 2. Low-Latency Auto-Categorizer: gemini-3.1-flash-lite with structured JSON schema
    private val categorySchema = Schema.obj(
        properties = mapOf(
            "category" to Schema.enumeration(
                values = DEFAULT_CATEGORIES,
                description = "Best matching playlist category"
            ),
            "cleanTitle" to Schema.string(description = "Clean track title without clutter"),
            "cleanArtist" to Schema.string(description = "Primary creator or artist name")
        )
    )

    private val fastTaggerModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.1-flash-lite",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = categorySchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    // 3. High-Thinking Playlist Curator: gemini-4-carbon with ThinkingLevel.HIGH and NO maxOutputTokens
    private val mixtapeSchema = Schema.obj(
        properties = mapOf(
            "playlistName" to Schema.string(description = "Catchy 2-4 word playlist name"),
            "categoryTag" to Schema.enumeration(
                values = DEFAULT_CATEGORIES,
                description = "Primary playlist category tag"
            ),
            "description" to Schema.string(description = "1-sentence description of the sonic arc"),
            "orderedTrackIds" to Schema.array(
                items = Schema.string(),
                description = "Ordered list of selected trackId values from the provided library"
            ),
            "curationNotes" to Schema.string(description = "Brief explanation of why these tracks flow together")
        )
    )

    private val deepCuratorModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-carbon",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = mixtapeSchema
                // Intentionally omit maxOutputTokens for ThinkingLevel.HIGH per model requirements
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.HIGH
                }
            }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun searchWithGrounding(query: String): Result<GroundedSearchResult> {
        return try {
            val prompt =
                "Identify the audio, original song, artist, and TikTok/music context for: \"$query\". " +
                    "Provide a short 2-3 sentence summary, plus lines starting with TRACK: and CATEGORY: if known."

            val response = runWithFallback(groundedSearchModel, searchFallbackModel) { model ->
                model.generateContent(prompt)
            }

            val text = response.text?.trim().orEmpty()
            if (text.isBlank()) {
                return Result.failure(IllegalStateException("Search returned an empty response."))
            }

            val groundingMeta = response.candidates.firstOrNull()?.groundingMetadata
            val sourceLinks = groundingMeta?.groundingChunks
                ?.mapNotNull { chunk -> chunk.web?.uri }
                ?.distinct()
                ?.take(8)
                .orEmpty()
            val webQueries = groundingMeta?.webSearchQueries.orEmpty()

            val trackLine = text.lines().firstOrNull { it.trim().startsWith("TRACK:", ignoreCase = true) }
                ?.substringAfter(":")?.trim()
            val resolvedTitle = trackLine?.substringBefore("—")?.substringBefore("-")?.trim()
                ?.takeIf { it.isNotBlank() }
            val resolvedArtist = trackLine?.let {
                if ("—" in it) it.substringAfter("—").trim()
                else if ("-" in it) it.substringAfter("-").trim()
                else null
            }?.takeIf { it.isNotBlank() }

            val categoryLine = text.lines().firstOrNull { it.trim().startsWith("CATEGORY:", ignoreCase = true) }
                ?.substringAfter(":")?.trim()
            val matchedCategory = DEFAULT_CATEGORIES.firstOrNull {
                categoryLine?.contains(it, ignoreCase = true) == true
            } ?: "Viral"

            Result.success(
                GroundedSearchResult(
                    query = query,
                    summary = text,
                    resolvedTitle = resolvedTitle,
                    resolvedArtist = resolvedArtist,
                    suggestedCategory = matchedCategory,
                    sourceLinks = sourceLinks,
                    webSearchQueries = webQueries
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Grounded search failed", e)
            Result.failure(e)
        }
    }

    suspend fun autoCategorizeTrack(
        rawTitle: String,
        rawArtist: String,
        sourceHint: String? = null
    ): Result<Triple<String, String, String>> {
        return try {
            val prompt = buildString {
                append("Categorize this audio track for a music player playlist.\n")
                append("Raw title: $rawTitle\n")
                append("Raw creator/artist: $rawArtist\n")
                if (!sourceHint.isNullOrBlank()) {
                    append("Source context: $sourceHint\n")
                }
            }
            val jsonString = withTimeout(15_000L) {
                val buffer = StringBuilder()
                fastTaggerModel.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }
            if (jsonString.isBlank()) {
                return Result.failure(IllegalStateException("Auto-categorizer returned empty JSON."))
            }
            val json = JSONObject(jsonString)
            val category = json.optString("category", "Viral")
                .takeIf { it in DEFAULT_CATEGORIES } ?: "Viral"
            val cleanTitle = json.optString("cleanTitle", rawTitle).ifBlank { rawTitle }
            val cleanArtist = json.optString("cleanArtist", rawArtist).ifBlank { rawArtist }
            Result.success(Triple(category, cleanTitle, cleanArtist))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Low-latency categorization failed", e)
            Result.failure(e)
        }
    }

    suspend fun curateSmartPlaylist(
        userPrompt: String,
        availableTracks: List<Triple<String, String, String>> // (trackId, title, artist + category)
    ): Result<SmartMixPlan> {
        if (availableTracks.isEmpty()) {
            return Result.failure(IllegalStateException("Add at least one track before curating a smart mix."))
        }
        return try {
            val libraryListing = availableTracks.joinToString("\n") { (id, title, meta) ->
                "- id=$id | title=$title | $meta"
            }
            val prompt = """
                Curate a cohesive music playlist from the user's library below.
                User request: "$userPrompt"
                
                Available tracks:
                $libraryListing
                
                Only use trackId values from the Available tracks list above. Order them thoughtfully for energy flow.
            """.trimIndent()

            val jsonString = withTimeout(55_000L) {
                val buffer = StringBuilder()
                deepCuratorModel.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }
            if (jsonString.isBlank()) {
                return Result.failure(IllegalStateException("Smart curator returned an empty response."))
            }
            val json = JSONObject(jsonString)
            val validIds = availableTracks.map { it.first }.toSet()
            val idsJson = json.optJSONArray("orderedTrackIds")
            val selectedIds = buildList {
                if (idsJson != null) {
                    for (i in 0 until idsJson.length()) {
                        val candidate = idsJson.optString(i)
                        if (candidate in validIds && candidate !in this) {
                            add(candidate)
                        }
                    }
                }
            }.ifEmpty { availableTracks.take(5).map { it.first } }

            val categoryTag = json.optString("categoryTag", "Viral")
                .takeIf { it in DEFAULT_CATEGORIES } ?: "Viral"

            Result.success(
                SmartMixPlan(
                    playlistName = json.optString("playlistName", "Curated Pulse Mix").ifBlank { "Curated Pulse Mix" },
                    categoryTag = categoryTag,
                    description = json.optString("description", "Curated for your listening vibe."),
                    orderedTrackIds = selectedIds,
                    curationNotes = json.optString("curationNotes", "")
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "High-thinking smart playlist curation failed", e)
            Result.failure(e)
        }
    }

    companion object {
        val DEFAULT_CATEGORIES = listOf(
            "Phonk",
            "Lo-Fi",
            "Workout",
            "Electronic",
            "Acoustic",
            "Vocal Clips",
            "Viral",
            "Uncategorized"
        )
    }
}
