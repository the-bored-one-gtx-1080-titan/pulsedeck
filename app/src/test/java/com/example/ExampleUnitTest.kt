package com.example

import com.example.data.local.AppThemeMode
import com.example.data.local.SeasonalParticleMode
import com.example.data.remote.SyncedPlaylist
import com.example.data.remote.SyncedTrack
import com.example.data.remote.TrackSourceType
import com.example.player.isExternalSpotifyLink
import com.example.ui.components.formatDuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
  @Test
  fun formatDuration_formatsMinutesAndSeconds() {
    assertEquals("0:00", formatDuration(0L))
    assertEquals("0:09", formatDuration(9_500L))
    assertEquals("3:05", formatDuration(185_000L))
  }

  @Test
  fun trackSourceType_parsesWithSafeFallback() {
    assertEquals(TrackSourceType.TIKTOK, TrackSourceType.fromRaw("TIKTOK"))
    assertEquals(TrackSourceType.DISCOVERY, TrackSourceType.fromRaw("DISCOVERY"))
    assertEquals(TrackSourceType.SPOTIFY, TrackSourceType.fromRaw("SPOTIFY"))
    assertEquals(TrackSourceType.LOCAL, TrackSourceType.fromRaw("UNKNOWN"))
    assertEquals(TrackSourceType.LOCAL, TrackSourceType.fromRaw(null))
  }

  @Test
  fun appThemeMode_parsesWithSystemFallback() {
    assertEquals(AppThemeMode.AMOLED_BLACK, AppThemeMode.fromRaw("AMOLED_BLACK"))
    assertEquals(AppThemeMode.CRISP_WHITE, AppThemeMode.fromRaw("CRISP_WHITE"))
    assertEquals(AppThemeMode.SYSTEM, AppThemeMode.fromRaw("INVALID"))
    assertEquals(AppThemeMode.SYSTEM, AppThemeMode.fromRaw(null))
  }

  @Test
  fun seasonalParticles_resolvesMonthsAndFallbacks() {
    assertEquals(SeasonalParticleMode.WINTER_SNOW, SeasonalParticleMode.resolveSeasonForMonth(12))
    assertEquals(SeasonalParticleMode.SPRING_PETALS, SeasonalParticleMode.resolveSeasonForMonth(4))
    assertEquals(SeasonalParticleMode.SUMMER_FIREFLIES, SeasonalParticleMode.resolveSeasonForMonth(7))
    assertEquals(SeasonalParticleMode.AUTUMN_LEAVES, SeasonalParticleMode.resolveSeasonForMonth(10))
    assertEquals(SeasonalParticleMode.AUTO, SeasonalParticleMode.fromRaw("UNKNOWN"))
  }

  @Test
  fun externalSpotifyLink_identifiesDeepAndWebUrlsOnly() {
    assertTrue(isExternalSpotifyLink("https://open.spotify.com/track/123"))
    assertTrue(isExternalSpotifyLink("spotify:track:123"))
    assertFalse(isExternalSpotifyLink("https://p.scdn.co/mp3-preview/abc"))
    assertFalse(isExternalSpotifyLink(null))
  }

  @Test
  fun syncedModels_enforceFieldFallbacksAndBounds() {
    val trackMap = SyncedTrack(userId = "u1", title = "", artist = "", durationMs = -50L).toCreateMap()
    assertEquals("Untitled Audio", trackMap["title"])
    assertEquals("Unknown Creator", trackMap["artist"])
    assertEquals(0L, trackMap["durationMs"])

    val playlistMap = SyncedPlaylist(userId = "u1", name = "", categoryTag = "").toCreateMap()
    assertEquals("My Playlist", playlistMap["name"])
    assertEquals("General", playlistMap["categoryTag"])
  }
}

