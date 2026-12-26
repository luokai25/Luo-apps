# LUO Apps

![LUO chrome wordmark](brand/luo-social-preview.jpg)

**LUO Apps** is a collection of native Android experiences inside one app. Its visual identity uses the supplied liquid-chrome LUO wordmark, deep graphite surfaces and restrained silver detailing. The launcher opens directly to an icon-only app field; each icon opens its own full-screen experience.

## The seventeen apps

1. **Luo Gallery** — device photo and video library with albums, timeline, search, favourites, full-screen viewing, in-app video playback and an integrated Photo Studio. Editing includes looks, exposure, contrast, saturation, rotation, crop framing, undo/redo and export. There is no separate Editor app.
2. **Luo Camera** — native CameraX photo and video capture, front/rear lens switching, tap-to-focus, pinch zoom, exposure compensation, flash/torch, timer, composition grid and captured-photo review with sharing. Its integrated Document Scan workflow captures/imports pages, detects and manually adjusts corners, applies scan filters, organizes multi-page scans and exports PDFs.
3. **Luo Music** — searchable local music library with native playback, seek, repeat, persistent favourites and remembered file imports.
4. **Luo Notes** — offline-first notes and checklists with folders, search, tags, pinning, colour labels, autosave, archive, trash, restore, sharing, PDF export and editable Word (.docx) export.
5. **Luo Files** — phone-first file management and preview for common media, text and document formats, folder navigation, import, rename, share, delete, PDF preview/toolbox, image/PDF conversion, ZIP creation, archive browsing and guarded ZIP extraction. The broader Luo Converter format catalog is still being integrated. Desktop-only executables are not run by Android; unsupported formats are opened only when a compatible Android viewer or conversion path exists.
6. **Luo Planner** — the combined planner and calendar experience, with offline task storage, due dates, priorities, completion tracking and planning views.
7. **Luo Settings** — app preferences, permission overview, biometric/password app lock options and the signed in-app updater.
8. **Luo Recorder** — native audio recording, saved recording library, asynchronous playback, gesture-revealed share/rename/delete actions, and long-press sharing.
9. **Luo Network** — live network traffic rates and device diagnostics for connection state, battery, memory and Android thermal status where the device exposes it.
10. **Luo AI** — a contextual, device-side helper and app launcher with the L-U-O character identity. It is not presented as a cloud LLM chatbot.
11. **Luo Browser** — search-first Android browser with a LUO-branded, Google-inspired home layout, unified search/address field, quick-access directory, tabs, history, bookmarks and resumable downloads. Real websites still use Android System WebView while the independent Luo Engine is developed.
12. **Luo Mail** — private Luo-to-Luo messaging in development. Encrypted local drafts and device identity foundations exist; cross-user sending is not enabled.
13. **Luo Paint** — an early digital drawing studio with touch/stylus drawing, editable brush size and opacity, full hue/saturation/value color selection, shade variations, multiple layers, undo/redo, eraser and PNG export. Advanced brush engines and professional art tools remain in development.
14. **Luo Share** — a standalone universal file-transfer app with multi-file selection, a bounded-memory streaming core and SHA-256 integrity foundation. QR/LAN, Bluetooth and worldwide internet transports are being implemented in stages; they are not yet advertised as operational.
15. **Luo Calculator** — a decimal-safe standard calculator with operator precedence, parentheses, percentages and calculation history. Scientific functions and graphing remain future extensions.
16. **Luo Code** — mobile source-code workspace with SAF project-folder access, file/folder management, tabs, syntax highlighting, search, undo/redo, autosave and a restricted JavaScript runner. It recognizes /claude, stores Agent Host credentials with Android Keystore, syncs selected project folders, streams Claude sessions with per-tool approvals, and can apply reviewed changes with local conflict checks. The isolated Luo App Module runtime is still in development.
17. **Luo MD Scanner** — batch photo-to-Markdown workspace. Capture pages or import up to 300 images, arrange page order, run on-device OCR, edit the extracted Markdown and export a `.md` file. OCR offers bundled offline Arabic + English recognition through Tesseract 5 and a fast English mode through ML Kit. Processing is sequential to keep memory bounded for large batches.

## Shared capabilities
 - **Luo Home-screen Widgets** provide Music controls, Planner task previews, Notes previews and Camera/Recorder quick actions. Private widget details are redacted while App Lock is enabled, and widget launches pass through the same lock gate as the launcher.

- **Luo Motion** is the shared gesture foundation for contextual swipes, long press, pinch and circular actions. Camera uses gestures to reveal advanced controls, switch lenses and adjust zoom; Gallery uses pinch to change grid density, long-press to enter multi-select and horizontal swipes to reveal media actions; Files uses horizontal swipes to reveal contextual actions and long-press to select; Notes uses swipe/long-press to reveal contextual note actions; Music uses swipe/long-press to reveal track actions and share; Planner uses long-press on a task to share its details and schedule. Additional app-specific mappings are being added progressively. A shared low-amplitude fade/scale/translation transition now applies when moving between Luo activities.
- **Luo Share** now provides a shared Android sharing API, multi-file picker, bounded-memory streaming and SHA-256 foundation. ZXing-backed QR generation/decoding and a CameraX live preview scanner are connected to short-lived invitation validation, including active Wi-Fi subnet checks. Scanning validates an invitation only; no transfer connection is started yet. Nearby TLS transfer, Bluetooth and direct internet P2P (reachable IPv6 or explicitly exchanged endpoints) remains in development; no file relay is permitted and are not advertised as operational.
- **Luo MD Scanner** is the dedicated image-to-editable-Markdown workflow; it complements rather than replaces Camera's existing multi-page PDF scanner.
- **Luo Translate** is a cross-app capability, not a separate launcher app. It can be integrated into supported text and media workflows as those surfaces are developed.
- Luo Scanner and Luo Finance are intentionally not part of the current build scope.
- The launcher is icon-only, with no title, labels, page indicators or extra controls. It contains seventeen native app experiences; Vault is not a separate launcher app.
- Apps share a dark, silver Liquid Glass visual language while retaining controls suited to each task.

## Platform

- Application ID: `com.luo.apps`
- Minimum Android: API 26
- Target Android: API 35
- Build JDK: 17
- Main development branch: `main`

## Updates

The updater displays the Luo Apps name and available version number instead of raw GitHub URLs. After approval, it downloads the matching release APK, validates the completed download and checksum, checks package identity/version/signature, then hands the APK to Android's package installer. If Android requests permission to install apps from Luo Apps, the pending download is retained and installation resumes when the user returns.

## Single APK releases

Every published release provides one signed update APK: `Luo-Apps-<version>.apk`. It includes `arm64-v8a`, `armeabi-v7a`, and `x86_64` native libraries, so users install the same Luo Apps update without choosing a device-specific download. A SHA-256 checksum and an exact APK composition/size report accompany it. The APK is larger than an architecture-specific build because it contains native libraries for all supported architectures.

## Automatic GitHub Releases

Every successful Android CI run caused by a push to `main` automatically starts the signed release workflow. It checks out the exact tested commit, validates the Luo Engine, runs Android release unit tests, builds the signed APK, and publishes a versioned APK plus SHA-256 checksum to GitHub Releases. The release version auto-increments the patch number from the latest `vMAJOR.MINOR.PATCH` release; a manual **Build and Publish Luo Apps Release** run can supply an explicit version or leave it blank for automatic increment. Pull requests build and test debug APKs but do not publish public releases. The release job alone requests `contents: write`; Android, Luo Engine and CBOR validation workflows retain `contents: read`, and the repository-wide `GITHUB_TOKEN` default remains read-only.

Automatic signed publishing requires these repository Actions secrets to be configured once with the same persistent signing key: `LUO_KEYSTORE_BASE64`, `LUO_KEYSTORE_PASSWORD`, `LUO_KEY_ALIAS`, and `LUO_KEY_PASSWORD`. Never rotate the signing key for normal updates, because Android requires updates to be signed by the same certificate as the installed app.

## Build and verification

Open the repository in Android Studio with JDK 17 and Android SDK 36 installed, then run the app configuration.

See [docs/APP_STATUS.md](docs/APP_STATUS.md) for the current feature inventory and verification status, and [docs/ENGINEERING_ROADMAP.md](docs/ENGINEERING_ROADMAP.md) for the quality strategy and remaining work. Luo Files conversion routes are governed by [docs/LUO_CONVERTER_ENGINE.md](docs/LUO_CONVERTER_ENGINE.md); shared PDF/DOCX viewing and import behavior is documented in [docs/LUO_DOCUMENT_VIEWING_AND_IMPORT.md](docs/LUO_DOCUMENT_VIEWING_AND_IMPORT.md). The scanner/converter source audit and secure integration plan is in [docs/LUO_PDF_CONVERTER_INTEGRATION.md](docs/LUO_PDF_CONVERTER_INTEGRATION.md).

A successful signed APK build proves compilation and packaging only. It does not prove physical-device behavior; camera hardware, media permissions, playback, thermal readings and installer recovery still require real-device validation.

## Luo Engine and Luo Browser (in development)

Luo Browser is part of the Luo Apps product family. Its web engine is being developed in the same repository as an independently buildable Rust workspace:

- `engine/luo-engine/` — engine architecture, Rust crates, and engine-specific tests.
- `apps/luo-browser/` — browser product design contract and staged host plan; the Android app now contains the first working browser host.
- `docs/LUO_ENGINE_INTEGRATION.md` — repository integration rules and staged embedding plan.

The engine is experimental and is not yet the page renderer. The first Luo Browser build uses the Android System WebView renderer so users can open real HTTPS websites while Luo Engine is developed independently. This is an incremental product milestone, not a claim that the custom engine or a production-grade browser security architecture is complete.

Engine CI runs independently when engine files change. See `engine/luo-engine/docs/ROADMAP.md` for the full development plan.

## Luo Mail

Luo Mail is being designed as a private Luo-to-Luo messaging network, not public email and not a wrapper around another mail provider. The selected direction is device-centric, end-to-end encrypted delivery: encrypted pending messages stay in the sender's local Outbox, direct device-to-device delivery is preferred, and signed discovery/presence helps peers find one another.

If a recipient is unavailable, users can choose **Send when active** (encrypted local queue with opportunistic background retries) or **Don't send** (keep as a Draft). Android background execution and direct P2P reachability are not guaranteed, so internet connectivity alone cannot guarantee immediate delivery. If direct delivery is unavailable, keep the message encrypted in the local Outbox and retry only when a peer is reachable. No message relay or hosted store-and-forward service is part of the serverless mode.

The cryptographic target is a reviewed, crypto-agile hybrid classical/post-quantum E2EE protocol using standardized components such as X25519, NIST ML-KEM and ML-DSA, with vetted AEAD encryption. No custom cipher and no "unbreakable" claim. The current app still has a native mailbox shell and local drafts. A per-device P-256 identity foundation backed by Android Keystore now exists and is shared with Luo Share, but account enrollment, recovery, rotation, revocation, encrypted message storage, discovery, transport and the end-to-end messaging protocol are not yet production-ready. See [apps/luo-mail/PRODUCT_SPEC.md](apps/luo-mail/PRODUCT_SPEC.md) and [docs/LUO_MAIL_ARCHITECTURE.md](docs/LUO_MAIL_ARCHITECTURE.md).

## GitHub account access through Composio

Repository maintenance can be performed through the hosted Composio GitHub integration. Authorize the GitHub toolkit in ChatGPT/Composio, then explicitly select the connected account that owns this repository (`luokai25`) whenever an operation is run. If multiple GitHub accounts are connected, do not rely on the default account: pass the intended account selection for each operation and verify the repository owner/name (`luokai25/Luo-apps`) and target branch (`main`) before making changes.

Composio uses the user's authorized GitHub connection; repository credentials and access tokens must not be committed to this repository, README, source files, or GitHub Actions logs. Revoke or manage the connection from the Composio connected-app settings when access is no longer needed.


## Approved expansion — next development batch

The approved scope is recorded in [docs/APP_EXPANSION_BATCH_01.md](docs/APP_EXPANSION_BATCH_01.md). Luo Calculator is now integrated as the sixteenth launcher app with a decimal-safe expression engine and calculation history. Luo Code is integrated; Luo Home, Luo 3D, Luo Academy and Luo Maps remain approved but not yet implemented. Luo Video Editing remains approved only as an integrated Gallery feature, not a separate app.

## Luo Code — Claude Code Agent integration

The first Agent Host implementation lives in services/claude-agent-host/README.md. It runs an unmodified Claude Code CLI through the official Agent SDK in per-session Docker workers, with isolated workspaces, bounded resources, a restricted egress proxy, plan-first operation and user-approved tool execution. Android stores host credentials using Android Keystore, syncs the selected project, streams agent sessions, supports tool approvals/cancellation and applies reviewed file changes with conflict checks. The real Anthropic API key is kept in host memory and injected by a private Docker-only relay, not exposed to worker shell tools. Claude can now generate a validated offline Luo App Module, which users can publish into the launcher after reviewing and applying file changes. Modules run in a restricted WebView with no native bridge or network access. Production hosting is gated on Anthropic's applicable commercial terms and requires a dedicated Linux Docker host. Do not commit the .env file or user API keys.
