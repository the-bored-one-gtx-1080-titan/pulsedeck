package com.pulsedeck.web

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import com.pulsedeck.shared.PulseDeckSharedApp

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    ComposeViewport(viewportContainerId = "ComposeTarget") {
        PulseDeckSharedApp(platformLabel = "Web PWA")
    }
}
