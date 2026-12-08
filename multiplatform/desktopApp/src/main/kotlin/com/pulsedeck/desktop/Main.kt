package com.pulsedeck.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.pulsedeck.shared.PulseDeckSharedApp

fun main() = application {
    val osName = System.getProperty("os.name").orEmpty()
    val label = if (osName.contains("win", ignoreCase = true)) "Windows" else "Linux"
    Window(
        onCloseRequest = ::exitApplication,
        title = "PulseDeck",
        state = rememberWindowState(width = 980.dp, height = 680.dp)
    ) {
        PulseDeckSharedApp(platformLabel = label)
    }
}
