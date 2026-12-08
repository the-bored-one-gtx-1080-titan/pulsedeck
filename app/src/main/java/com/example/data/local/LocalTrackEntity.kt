package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class DownloadStatus {
    READY,
    DOWNLOADING,
    CLOUD_ONLY,
    FAILED;

    companion object {
        fun fromRaw(raw: String?): DownloadStatus =
            entries.firstOrNull { it.name == raw } ?: CLOUD_ONLY
    }
}

@Entity(tableName = "local_tracks")
data class LocalTrackEntity(
    @PrimaryKey val trackId: String,
    val userId: String,
    val title: String,
    val artist: String,
    val category: String,
    val sourceType: String,
    val sourceUrl: String?,
    val artworkUrl: String?,
    val localFilePath: String?,
    val fileSizeBytes: Long = 0L,
    val durationMs: Long = 0L,
    val downloadStatus: String = DownloadStatus.CLOUD_ONLY.name,
    val addedAtMillis: Long = System.currentTimeMillis()
)
