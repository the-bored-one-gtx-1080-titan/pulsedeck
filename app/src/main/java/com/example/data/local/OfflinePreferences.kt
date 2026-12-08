package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.pulseDataStore: DataStore<Preferences> by preferencesDataStore(name = "pulsedeck_prefs")

enum class AppThemeMode {
    SYSTEM,
    AMOLED_BLACK,
    CRISP_WHITE;

    companion object {
        fun fromRaw(raw: String?): AppThemeMode =
            entries.firstOrNull { it.name == raw } ?: SYSTEM
    }
}

enum class SeasonalParticleMode(val label: String) {
    AUTO("Auto"),
    WINTER_SNOW("Snow"),
    SPRING_PETALS("Petals"),
    SUMMER_FIREFLIES("Fireflies"),
    AUTUMN_LEAVES("Leaves"),
    OFF("Off");

    companion object {
        fun fromRaw(raw: String?): SeasonalParticleMode =
            entries.firstOrNull { it.name == raw } ?: AUTO

        fun resolveSeasonForMonth(monthOneBased: Int): SeasonalParticleMode = when (monthOneBased) {
            12, 1, 2 -> WINTER_SNOW
            3, 4, 5 -> SPRING_PETALS
            6, 7, 8 -> SUMMER_FIREFLIES
            else -> AUTUMN_LEAVES
        }
    }
}

data class PlayerSettings(
    val offlineMode: Boolean = false,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = 0, // 0 = OFF, 1 = ALL, 2 = ONE
    val playbackSpeed: Float = 1.0f,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val minecraftTextMode: Boolean = false,
    val seasonalParticles: SeasonalParticleMode = SeasonalParticleMode.AUTO
)

class OfflinePreferences(private val context: Context) {
    private val keyOfflineMode = booleanPreferencesKey("offline_mode")
    private val keyShuffle = booleanPreferencesKey("shuffle_enabled")
    private val keyRepeat = intPreferencesKey("repeat_mode")
    private val keySpeed = floatPreferencesKey("playback_speed")
    private val keyThemeMode = androidx.datastore.preferences.core.stringPreferencesKey("theme_mode")
    private val keyMinecraftText = booleanPreferencesKey("minecraft_text_mode")
    private val keySeasonalParticles = androidx.datastore.preferences.core.stringPreferencesKey("seasonal_particles")

    val settingsFlow: Flow<PlayerSettings> = context.pulseDataStore.data.map { prefs ->
        PlayerSettings(
            offlineMode = prefs[keyOfflineMode] ?: false,
            shuffleEnabled = prefs[keyShuffle] ?: false,
            repeatMode = prefs[keyRepeat] ?: 0,
            playbackSpeed = prefs[keySpeed] ?: 1.0f,
            themeMode = AppThemeMode.fromRaw(prefs[keyThemeMode]),
            minecraftTextMode = prefs[keyMinecraftText] ?: false,
            seasonalParticles = SeasonalParticleMode.fromRaw(prefs[keySeasonalParticles])
        )
    }

    suspend fun setOfflineMode(enabled: Boolean) {
        context.pulseDataStore.edit { it[keyOfflineMode] = enabled }
    }

    suspend fun setShuffle(enabled: Boolean) {
        context.pulseDataStore.edit { it[keyShuffle] = enabled }
    }

    suspend fun setRepeatMode(mode: Int) {
        context.pulseDataStore.edit { it[keyRepeat] = mode }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        context.pulseDataStore.edit { it[keySpeed] = speed.coerceIn(0.5f, 2.0f) }
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.pulseDataStore.edit { it[keyThemeMode] = mode.name }
    }

    suspend fun setMinecraftTextMode(enabled: Boolean) {
        context.pulseDataStore.edit { it[keyMinecraftText] = enabled }
    }

    suspend fun setSeasonalParticles(mode: SeasonalParticleMode) {
        context.pulseDataStore.edit { it[keySeasonalParticles] = mode.name }
    }
}
