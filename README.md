# SweetLauncher

SweetLauncher is an Android home-screen launcher built with Kotlin and Jetpack Compose.

## Download

The latest APK is published on the [Releases](../../releases) page and is built automatically by GitHub Actions on every push to `main`.

## Build

Open the project in Android Studio, or build from the command line with Gradle:

```bash
gradle :app:assembleDebug
```

The APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

## Tech stack

- Kotlin
- Jetpack Compose / Material 3
- Android Gradle Plugin 8.5.2
- compileSdk / targetSdk 34, minSdk 24
