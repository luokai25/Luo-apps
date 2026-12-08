# Luo Apps

**Luo Apps by Luo's Creations** is a collection of native Android experiences inside one app, with Luo Mail now entering its first implementation milestone. The launcher opens directly to an icon-only app field; each icon opens its own full-screen experience.

## The ten apps

1. **Luo Gallery** — device photo and video library with albums, timeline, search, favourites, full-screen viewing, in-app video playback and an integrated Photo Studio. Editing includes looks, exposure, contrast, saturation, rotation, crop framing, undo/redo and export. There is no separate Editor app.
2. **Luo Camera** — native CameraX photo and video capture, front/rear lens switching, tap-to-focus, pinch zoom, exposure compensation, flash/torch, timer, composition grid and captured-photo review with sharing.
3. **Luo Music** — searchable local music library with native playback, seek, repeat, persistent favourites and remembered file imports.
4. **Luo Notes** — offline-first notes and checklists with folders, search, tags, pinning, colour labels, autosave, archive, trash, restore, sharing, PDF export and editable Word (.docx) export.
5. **Luo Files** — phone-first file management and preview for common media, text and document formats, folder navigation, import, rename, share, delete, ZIP creation, archive browsing and guarded ZIP extraction. Desktop-only executables are not run by Android; unsupported formats are opened only when a compatible Android viewer or conversion path exists.
6. **Luo Planner** — the combined planner and calendar experience, with offline task storage, due dates, priorities, completion tracking and planning views.
7. **Luo Settings** — app preferences, permission overview, biometric/password app lock options and the signed in-app updater.
8. **Luo Recorder** — native audio recording, saved recording library, asynchronous playback, rename and delete.
9. **Luo Network** — live network traffic rates and device diagnostics for connection state, battery, memory and Android thermal status where the device exposes it.
10. **Luo AI** — a contextual, device-side helper and app launcher with the L-U-O character identity. It is not presented as a cloud LLM chatbot.

## Shared capabilities

- **Luo Translate** is a cross-app capability, not a separate launcher app. It can be integrated into supported text and media workflows as those surfaces are developed.
- Luo Scanner and Luo Finance are intentionally not part of the current build scope.
- The launcher is icon-only, with no title, labels, page indicators or extra controls.
- Apps share a dark, silver Liquid Glass visual language while retaining controls suited to each task.

## Platform

- Application ID: `com.luo.apps`
- Minimum Android: API 26
- Target Android: API 35
- Build JDK: 17
- Main development branch: `main`

## Updates

The updater displays the Luo Apps name and available version number instead of raw GitHub URLs. After approval, it downloads the matching release APK, validates the completed download and checksum, checks package identity/version/signature, then hands the APK to Android's package installer. If Android requests permission to install apps from Luo Apps, the pending download is retained and installation resumes when the user returns.

## Automatic GitHub Releases

Changes to Android app or build files on `main` start the Build and Publish Luo Apps Release workflow. Documentation-only and standalone engine changes do not publish a new Android APK. The workflow builds a signed release APK and publishes the versioned APK plus SHA-256 checksum to GitHub Releases. Release versions are generated as `1.0.<GitHub workflow run number>`. Pull requests build debug APKs only. The workflow explicitly requests `contents: write`; the repository's GitHub Actions settings must also allow read-and-write workflow permissions. If APK assembly succeeds but release creation returns `403 Resource not accessible by integration`, check **Settings → Actions → General → Workflow permissions** and enable read/write permissions for `GITHUB_TOKEN` (or have a repository/organization administrator review the enforced policy).

## Build and verification

Open the repository in Android Studio with JDK 17 and Android SDK 35 installed, then run the app configuration.

See [docs/APP_STATUS.md](docs/APP_STATUS.md) for the current feature inventory and verification status, and [docs/ENGINEERING_ROADMAP.md](docs/ENGINEERING_ROADMAP.md) for the quality strategy and remaining work.

A successful signed APK build proves compilation and packaging only. It does not prove physical-device behavior; camera hardware, media permissions, playback, thermal readings and installer recovery still require real-device validation.

## Luo Engine and Luo Browser (in development)

Luo Browser is part of the Luo Apps product family. Its web engine is being developed in the same repository as an independently buildable Rust workspace:

- `engine/luo-engine/` — engine architecture, Rust crates, and engine-specific tests.
- `apps/luo-browser/` — browser product design contract and staged host plan; the Android app now contains the first working browser host.
- `docs/LUO_ENGINE_INTEGRATION.md` — repository integration rules and staged embedding plan.

The engine is experimental and is not yet the page renderer. The first Luo Browser build uses the Android System WebView renderer so users can open real HTTPS websites while Luo Engine is developed independently. This is an incremental product milestone, not a claim that the custom engine or a production-grade browser security architecture is complete.

Engine CI runs independently when engine files change. See `engine/luo-engine/docs/ROADMAP.md` for the full development plan.


## Luo Mail (initial implementation)

Luo Mail is being built as a first-party mail network inside Luo Apps. The first product milestone adds a native mailbox experience and persistent local drafts. Cross-user sending is intentionally not enabled until the independent Luo Mail service, account system, durable delivery pipeline, and owned address domain are deployed and security-tested. See [apps/luo-mail/PRODUCT_SPEC.md](apps/luo-mail/PRODUCT_SPEC.md) for the product contract, API, security gates and release milestones.
