package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.example.data.media.TikTokAudioResolver
import com.example.data.remote.PkceHelper
import com.example.data.remote.SpotifyRepository
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @get:Rule
  val composeTestRule = createAndroidComposeRule<MainActivity>()

  @Test
  fun `main activity renders auth screen without crashing`() {
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("PulseDeck").assertIsDisplayed()
    composeTestRule.onNodeWithTag("google_sign_in_button").assertIsDisplayed()
  }

  @Test
  fun `read app name and firestore database id from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    val dbId = context.getString(R.string.firestore_database_id)
    assertEquals("PulseDeck", appName)
    assertTrue(dbId.isNotBlank())
  }

  @Test
  fun `tiktok url validator accepts valid public share links and rejects others`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val resolver = TikTokAudioResolver(context)
    assertTrue(resolver.isTikTokUrl("https://www.tiktok.com/@creator/video/7390000000000000000"))
    assertTrue(resolver.isTikTokUrl("https://vm.tiktok.com/ZMr12345/"))
    assertTrue(resolver.isTikTokUrl("https://vt.tiktok.com/ZSr99999/"))
    assertFalse(resolver.isTikTokUrl("https://example.com/audio.mp3"))
    assertFalse(resolver.isTikTokUrl("not-a-url"))
  }

  @Test
  fun `spotify parser extracts track metadata cleanly`() {
    val json = JSONObject(
      """
      {
        "id": "track42",
        "name": "Nightfall",
        "duration_ms": 210000,
        "preview_url": "https://p.scdn.co/mp3-preview/sample",
        "external_urls": { "spotify": "https://open.spotify.com/track/track42" },
        "artists": [ { "name": "Artist One" }, { "name": "Artist Two" } ],
        "album": { "name": "Nocturne", "images": [ { "url": "https://i.scdn.co/image/cover" } ] }
      }
      """.trimIndent()
    )
    val parsed = SpotifyRepository.parseTrackObject(json)
    assertNotNull(parsed)
    assertEquals("track42", parsed!!.id)
    assertEquals("Nightfall", parsed.title)
    assertEquals("Artist One, Artist Two", parsed.artist)
    assertEquals(210000L, parsed.durationMs)
    assertEquals("https://p.scdn.co/mp3-preview/sample", parsed.preferredPlayableOrExternalUrl())
  }

  @Test
  fun `pkce helper generates valid verifier and S256 challenge`() {
    val verifier = PkceHelper.generateCodeVerifier()
    val challenge = PkceHelper.computeCodeChallenge(verifier)
    assertEquals(64, verifier.length)
    assertTrue(challenge.length in 43..44)
    assertNotEquals(verifier, challenge)
    assertFalse(challenge.contains('='))

    val pkce = com.spotify.sdk.android.auth.PKCEInformation.sha256(verifier, challenge)
    val request = com.spotify.sdk.android.auth.AuthorizationRequest.Builder(
      "test_client_id",
      com.spotify.sdk.android.auth.AuthorizationResponse.Type.CODE,
      "pulsedeck://spotify-callback"
    )
      .setScopes(arrayOf("user-read-private", "playlist-read-private"))
      .setPkceInformation(pkce)
      .build()
    assertEquals("test_client_id", request.clientId)
    assertEquals("pulsedeck://spotify-callback", request.redirectUri)
  }
}

