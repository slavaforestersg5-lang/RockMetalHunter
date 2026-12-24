# RockMetal Hunter

Android 11+ music discovery player focused on rock and metal.

## First build

This repository is being set up as an Android Studio / GitHub Actions project. The first MVP will search the iTunes catalog and play preview clips where available, with background playback support.

## Important limits

- Search results and playable preview availability depend on the iTunes Search API.
- Previews are short samples, not full tracks.
- The app does not download copyrighted tracks. Offline downloads require a provider that explicitly licenses downloads.
- Equalizer availability depends on the Android device and audio effects implementation.

## Build

The GitHub Actions workflow will build a debug APK and attach it to workflow artifacts.
