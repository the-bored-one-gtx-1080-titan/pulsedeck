package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.example.data.media.TikTokAudioResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}

