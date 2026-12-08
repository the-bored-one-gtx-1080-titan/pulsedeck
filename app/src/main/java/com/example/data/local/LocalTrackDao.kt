package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface LocalTrackDao {
    @Query("SELECT * FROM local_tracks WHERE userId = :userId ORDER BY addedAtMillis DESC")
    fun observeTracksForUser(userId: String): Flow<List<LocalTrackEntity>>

    @Query("SELECT * FROM local_tracks WHERE trackId = :trackId LIMIT 1")
    suspend fun getTrackById(trackId: String): LocalTrackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrack(track: LocalTrackEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tracks: List<LocalTrackEntity>)

    @Query("UPDATE local_tracks SET category = :category WHERE trackId = :trackId")
    suspend fun updateCategory(trackId: String, category: String)

    @Query("UPDATE local_tracks SET localFilePath = :filePath, fileSizeBytes = :fileSizeBytes, durationMs = :durationMs, downloadStatus = :status WHERE trackId = :trackId")
    suspend fun markOfflineReady(
        trackId: String,
        filePath: String?,
        fileSizeBytes: Long,
        durationMs: Long,
        status: String
    )

    @Query("DELETE FROM local_tracks WHERE trackId = :trackId")
    suspend fun deleteTrack(trackId: String)
}
