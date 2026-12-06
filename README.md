# Luo Apps

Luo Apps by Luo's Creations is a collection of seven purpose-built Android experiences inside one app—not a row of shortcuts to external apps.

## The five apps
- **Luo Gallery** — device photo and video library with album browsing, a date-grouped timeline, search, favourites, full-screen viewing and in-app video playback. Its built-in Photo Studio includes filters, exposure, contrast, saturation, rotation, adjustable crop framing, undo/redo and high-quality export.
- **Luo Camera** — native CameraX photo and video capture, last-photo review, tap-to-focus, device-supported zoom and exposure, flash/torch, timer and composition grid.
- **Luo Music** — searchable local music library with native playback, seek, repeat, persistent favourites and remembered file imports.
- **Luo Notes** — offline-first notes and checklists with editable folders, folder-aware search, tags, pinning, colour labels, auto-save, archive, trash, restore and sharing.
- **Luo Files** — a permission-scoped file manager with folder navigation, search, sorting, import, rename, delete, sharing and ZIP creation.
- **Luo Planner** — an offline-first daily planner with due dates, priorities, task completion and progress tracking.
- **Luo Settings** — app information, permission overview and a consent-based signed update system.

## Launcher and app experience
Opening Luo Apps shows only the five app icons. Tapping an icon opens its own full-screen app interface directly. The apps share a dark silver Liquid Glass visual language. The icon-only launcher now contains seven app icons.

## Platform
- Application ID: com.luo.apps
- Minimum Android: API 26
- Target Android: API 35
- Build JDK: 17

## Updates
The updater displays Luo Apps and the available version number instead of raw GitHub links. After approval, it downloads the matching release APK, validates the completed download and checksum, checks package identity/version/signature, then hands the APK to Android's package installer. If Android requests permission to install apps from Luo Apps, the pending download is retained and installation resumes when the user returns.

## Automatic GitHub Releases
Every push to main starts the Build and Publish Luo Apps Release workflow. It builds a signed release APK and publishes the versioned APK plus SHA-256 checksum to GitHub Releases. Release versions are generated as 1.0.<GitHub workflow run number>. Pull requests build debug APKs only.

## Build and status
Open the repository in Android Studio with JDK 17 and Android SDK 35 installed, then run the app configuration.

See docs/APP_STATUS.md for the current feature inventory, verification checklist and remaining development work.
