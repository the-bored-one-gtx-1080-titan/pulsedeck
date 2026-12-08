package com.pulsedeck.shared

import kotlin.test.Test
import kotlin.test.assertTrue

class PlaylistCategorizerTest {
    @Test
    fun defaultCategoriesIncludeCoreMoods() {
        assertTrue("Phonk" in DEFAULT_CATEGORIES)
        assertTrue("Lo-Fi" in DEFAULT_CATEGORIES)
        assertTrue("Workout" in DEFAULT_CATEGORIES)
    }
}
