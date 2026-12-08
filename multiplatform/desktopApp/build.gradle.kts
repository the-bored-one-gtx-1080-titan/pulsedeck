import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
}

compose.desktop {
    application {
        mainClass = "com.pulsedeck.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.AppImage, TargetFormat.Msi, TargetFormat.Exe)
            packageName = "PulseDeck"
            packageVersion = "1.0.0"
            description = "Open-source TikTok audio & offline music player"
            linux {
                packageName = "pulsedeck"
            }
            windows {
                menuGroup = "PulseDeck"
                upgradeUuid = "9d7b1e34-6d41-4c9a-9f88-2a7734f08188"
            }
        }
    }
}
