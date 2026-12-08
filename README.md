# PulseDeck

Open-source TikTok audio & local music player with full offline mode, categorized playlists, Dynamic Material You artwork theming, Google Sign-In + Firebase Firestore cross-device sync, and multi-platform Web/Desktop targets.

## Platforms & Build Targets

- **Android (Primary)**: Native Jetpack Compose + Media3 ExoPlayer + Room offline cache + Firebase (Auth, Firestore, AI Logic, App Check).
  - Build: `./gradlew :app:assembleDebug`
  - Test: `./gradlew :app:testDebugUnitTest`
- **Desktop (Linux & Windows)** (`multiplatform/desktopApp`): Compose Multiplatform Desktop packaging `.deb` / `.AppImage` (Linux) and `.msi` / `.exe` (Windows).
- **Web PWA** (`multiplatform/webApp`): Compose Multiplatform WasmJS Progressive Web App with offline Service Worker support.

## GitHub Actions CI/CD

Workflows in `.github/workflows/`:
- `android-ci.yml`: Runs Android unit/Robolectric tests, builds Debug APK, and runs Firestore Security Rules emulator tests (`firestore.test.js`).
- `desktop-linux-windows.yml`: Runs JVM tests and builds native Linux (`.deb`) and Windows (`.msi`) installers.
- `web-pwa.yml`: Compiles the WasmJS Web PWA distribution and deploys to GitHub Pages.
- `release-all.yml`: Triggered on `v*` tags to build and publish Android, Linux, Windows, and Web release artifacts to GitHub Releases.
