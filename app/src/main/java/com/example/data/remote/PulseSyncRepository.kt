package com.example.data.remote

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class PulseSyncRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(expectedUserId: String? = null): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        if (expectedUserId != null) {
            check(uid == expectedUserId) { "Signed-in user changed; refusing cross-user access." }
        }
        return uid
    }

    suspend fun ensureUserProfile(
        userId: String,
        displayName: String,
        email: String?,
        photoUrl: String?,
        offlineMode: Boolean
    ): Result<Unit> {
        val docPath = "users/$userId"
        return try {
            val uid = requireUserId(userId)
            val docRef = db.collection("users").document(uid)
            val existing = docRef.get().await()
            if (!existing.exists()) {
                val profile = UserProfileSync(
                    userId = uid,
                    displayName = displayName,
                    email = email,
                    photoUrl = photoUrl,
                    offlineMode = offlineMode
                )
                docRef.set(profile.toCreateMap()).await()
            } else {
                val updates = buildMap<String, Any> {
                    put("displayName", displayName.take(100).ifBlank { "PulseDeck Listener" })
                    email?.take(150)?.takeIf { it.isNotBlank() }?.let { put("email", it) }
                    photoUrl?.take(500)?.takeIf { it.isNotBlank() }?.let { put("photoUrl", it) }
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateOfflineModePreference(userId: String, offlineMode: Boolean): Result<Unit> {
        val docPath = "users/$userId"
        return try {
            val uid = requireUserId(userId)
            db.collection("users").document(uid).update(
                mapOf(
                    "offlineMode" to offlineMode,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    fun observeTracks(userId: String): Flow<List<SyncedTrack>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/tracks"
        emitAll(
            db.collection("users").document(uid).collection("tracks")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        SyncedTrack::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun upsertTrack(userId: String, trackId: String, track: SyncedTrack): Result<Unit> {
        val docPath = "users/$userId/tracks/$trackId"
        return try {
            val uid = requireUserId(userId)
            require(trackId.isNotBlank() && trackId.matches(Regex("^[a-zA-Z0-9_\\-]+$"))) {
                "Invalid track ID format"
            }
            val docRef = db.collection("users").document(uid).collection("tracks").document(trackId)
            val snapshot = docRef.get().await()
            if (!snapshot.exists()) {
                docRef.set(track.copy(userId = uid).toCreateMap()).await()
            } else {
                val updates = buildMap<String, Any> {
                    put("title", track.title.take(200).ifBlank { "Untitled Audio" })
                    put("artist", track.artist.take(120).ifBlank { "Unknown Creator" })
                    put("category", track.category.take(40).ifBlank { "Uncategorized" })
                    track.sourceUrl?.take(800)?.takeIf { it.isNotBlank() }?.let { put("sourceUrl", it) }
                    track.artworkUrl?.take(800)?.takeIf { it.isNotBlank() }?.let { put("artworkUrl", it) }
                    put("durationMs", track.durationMs.coerceIn(0L, 86_400_000L))
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateTrackCategory(userId: String, trackId: String, category: String): Result<Unit> {
        val docPath = "users/$userId/tracks/$trackId"
        return try {
            val uid = requireUserId(userId)
            val safeCategory = category.trim().take(40).ifBlank { "Uncategorized" }
            db.collection("users").document(uid).collection("tracks").document(trackId)
                .update(
                    mapOf(
                        "category" to safeCategory,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteTrack(userId: String, trackId: String): Result<Unit> {
        val docPath = "users/$userId/tracks/$trackId"
        return try {
            val uid = requireUserId(userId)
            db.collection("users").document(uid).collection("tracks").document(trackId)
                .delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    fun observePlaylists(userId: String): Flow<List<SyncedPlaylist>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/playlists"
        emitAll(
            db.collection("users").document(uid).collection("playlists")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        SyncedPlaylist::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createPlaylist(
        userId: String,
        playlistId: String,
        name: String,
        categoryTag: String,
        description: String?,
        trackIds: List<String>,
        autoGenerated: Boolean
    ): Result<Unit> {
        val docPath = "users/$userId/playlists/$playlistId"
        return try {
            val uid = requireUserId(userId)
            require(playlistId.isNotBlank() && playlistId.matches(Regex("^[a-zA-Z0-9_\\-]+$"))) {
                "Invalid playlist ID format"
            }
            require(name.isNotBlank()) { "Playlist name cannot be blank" }
            val docRef = db.collection("users").document(uid).collection("playlists").document(playlistId)
            val snapshot = docRef.get().await()
            if (!snapshot.exists()) {
                val playlist = SyncedPlaylist(
                    userId = uid,
                    name = name,
                    categoryTag = categoryTag,
                    description = description,
                    trackIds = trackIds,
                    autoGenerated = autoGenerated
                )
                docRef.set(playlist.toCreateMap()).await()
            } else {
                val updates = buildMap<String, Any> {
                    put("name", name.take(100).ifBlank { "My Playlist" })
                    put("categoryTag", categoryTag.take(40).ifBlank { "General" })
                    description?.take(300)?.takeIf { it.isNotBlank() }?.let { put("description", it) }
                    put("trackIds", trackIds.distinct().take(200))
                    put("autoGenerated", autoGenerated)
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updatePlaylistTracks(
        userId: String,
        playlistId: String,
        trackIds: List<String>
    ): Result<Unit> {
        val docPath = "users/$userId/playlists/$playlistId"
        return try {
            val uid = requireUserId(userId)
            db.collection("users").document(uid).collection("playlists").document(playlistId)
                .update(
                    mapOf(
                        "trackIds" to trackIds.distinct().take(200),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deletePlaylist(userId: String, playlistId: String): Result<Unit> {
        val docPath = "users/$userId/playlists/$playlistId"
        return try {
            val uid = requireUserId(userId)
            db.collection("users").document(uid).collection("playlists").document(playlistId)
                .delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    fun observeSearchHistory(userId: String): Flow<List<SyncedSearchEntry>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/searchHistory"
        emitAll(
            db.collection("users").document(uid).collection("searchHistory")
                .orderBy("searchedAt", Query.Direction.DESCENDING)
                .limit(30)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        SyncedSearchEntry::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun saveSearchEntry(
        userId: String,
        searchId: String,
        query: String,
        summary: String,
        resolvedTitle: String?,
        resolvedArtist: String?,
        sourceLinks: List<String>
    ): Result<Unit> {
        val docPath = "users/$userId/searchHistory/$searchId"
        return try {
            val uid = requireUserId(userId)
            val entry = SyncedSearchEntry(
                userId = uid,
                query = query,
                summary = summary,
                resolvedTitle = resolvedTitle,
                resolvedArtist = resolvedArtist,
                sourceLinks = sourceLinks
            )
            db.collection("users").document(uid).collection("searchHistory").document(searchId)
                .set(entry.toCreateMap()).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteSearchEntry(userId: String, searchId: String): Result<Unit> {
        val docPath = "users/$userId/searchHistory/$searchId"
        return try {
            val uid = requireUserId(userId)
            db.collection("users").document(uid).collection("searchHistory").document(searchId)
                .delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }
}
