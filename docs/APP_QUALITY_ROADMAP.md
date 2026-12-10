# Luo Apps — Product Quality & Feature Roadmap

This roadmap is based on a source-level audit of the current Android modules. It is a working engineering plan, not a claim that every listed feature already exists. All work stays on `main`, is tested in CI, and is released only after signed APK publication is verified.

## Platform-wide quality gates

1. **Reliability:** no activity may crash the launcher; isolate optional Android service/API failures; handle permission denial and partial media access; restore state after process death.
2. **Security:** honor AppLock on every entry route (including exported intents); validate file types and archive paths; keep private data encrypted; verify APK signatures and SHA-256 before install.
3. **Interaction consistency:** standardize three-dot overflow menus for contextual actions, predictable back navigation, accessibility labels, touch targets, loading/empty/error states, and undo where destructive actions are involved.
4. **Performance:** keep disk, media metadata, image decoding, network, and database work off the main thread; paginate large libraries; avoid repeated full-library scans; test low-memory devices.
5. **Design system:** shared liquid-glass surfaces, consistent typography, icon sizing, motion, contrast, and responsive layouts across every app.
6. **Testability:** pure logic gets unit tests; storage/permission flows get Android instrumentation; releases use the exact tested commit and a signed APK asset.

## App-by-app upgrade tracks

### Luo Gallery
- Current foundation: local photo/video library, albums, filtering, search, favourites, selection, playback, editing handoff.
- In progress: external image/video open-with support, contextual overflow actions, full metadata details, conservative source-origin hints.
- Next: swipe between adjacent media, pinch-to-zoom/pan, richer video controls, duplicate detection, smart album grouping, batch actions with undo, optional local OCR/search.
- Provenance rule: distinguish app attribution, EXIF clues, folder/name hints, and unknown. AI-generation labels must remain qualified unless a verifiable signed provenance manifest is validated. Social apps often strip metadata.

### Luo Camera
- Current foundation: CameraX photo/video capture, private capture recovery, zoom and exposure-compensation controls.
- Next: device-capability-aware manual exposure/focus/white balance, lens switching, grid/level, timer/burst, histogram/focus peaking where supported, capture quality profiles, stabilization and metadata display. Never show controls the hardware cannot honor.

### Luo Files
- Current foundation: Storage Access Framework, folder browsing, paginated PDF preview, text editing, audio preview, ZIP listing/extraction and file transfer helpers.
- Next: stronger document previews (DOCX/XLSX/PPTX/EPUB/text/code), archive create/extract for more formats, batch rename/move/copy, duplicate finder, storage analyzer, checksum/metadata panel, safer file association handling. Arbitrary executable files must never run unsandboxed.

### Luo Music
- Current foundation: Media3 playback, local audio library, queue, favourites, playlists and playback-position persistence.
- Next: gapless playback, crossfade, sleep timer, audio focus/resume reliability, metadata editor, lyrics, queue persistence, optional equalizer only where Android audio effects are supported.

### Luo Notes
- Current foundation: SQLite notes, folders/search, tags, checklists, templates, on-device autosave, PDF and DOCX export.
- Next: crash-safe autosave/recovery, revision history, richer formatting, attachments, tags, handwriting/drawing, checklist templates, better document import, export previews and accessibility.

### Luo Planner / Calendar
- Current foundation: local tasks, month calendar, priority, repeat rules and calendar handoff.
- Next: scheduled reminders/notifications, all-day events, recurrence exceptions, time-zone/DST correctness, ICS import/export, calendar permission UX, widgets and agenda view.

### Luo Recorder
- Current foundation: recording, playback, rename and delete.
- Next: waveform and scrubber, bookmarks, trim/split, format/quality options, recording recovery, tags/folders, share/export, optional offline transcription with clear privacy and language limits.

### Luo Network + Monitor
- Current foundation: active network transport/validation, total traffic and rates, battery, RAM and Android thermal status.
- In progress: system CPU-load and storage-usage metrics with tested `/proc/stat` parsing.
- Next: latency/DNS/TLS diagnostics, Wi-Fi signal/link details when Android exposes them, historical graphs, thermal/battery trends, and safe refresh/pause controls. No invasive per-app traffic claims where Android blocks access.

### Luo AI
- Current foundation: animated Luo avatar and local quick-action launcher; intentionally no LLM/cloud chatbot.
- Next: a local intent/command router, contextual shortcuts, voice-triggered actions only with explicit permissions, smart suggestions based on on-device app state, and transparent confirmation for destructive actions.

### Luo Browser + Luo Engine
- Current foundation: tabs, navigation history, download/resume/storage lifecycle and independent engine crates.
- Next: origin/process isolation, permission controls, safe browsing/download validation, cookie/storage controls, certificate and redirect policy tests, sandbox boundaries, engine integration tests, and a strict license boundary for any third-party engine components.

### Luo Mail
- Current foundation: local drafts and encrypted local attachment storage.
- Not yet available: actual inbound/outbound mail transport. A complete service needs an explicit provider/backend, identity and domain setup, SMTP/IMAP or supported provider APIs, SPF/DKIM/DMARC, abuse controls, key management and end-to-end tests. The UI must not imply messages were sent until a server confirms acceptance.
- Next: finalize the service architecture and account onboarding before enabling Send/Inbox.

### Luo Paint
- Current foundation: multi-layer projects, photo stylization presets, project persistence, before/after comparison, EXIF orientation handling and adjustable stroke stabilization.
- Next: zoom/pan/rotate canvas, pressure/tilt-aware brushes where stylus hardware supports them, selection and transform, blend modes, masks/groups, shapes/text/gradients, autosave/recovery and richer export.

### Luo Settings + Launcher
- Current foundation: app lock, permissions, manual signed updater, icon-only animated launcher.
- In progress: Settings remains the only update entry point; startup update prompts are removed.
- Next: backup/restore, per-app permissions and privacy controls, diagnostics/export logs, storage cleanup, accessibility/motion controls, and consistent app lock coverage for external intents.

## Suggested delivery order

1. Finish Gallery open-with, AppLock forwarding, provenance details, and viewer interaction; validate on Android 12 and newer.
2. Complete Luo Network/Monitor CPU and storage metrics, then add diagnostics with explicit privacy boundaries.
3. Upgrade the smallest/least mature surfaces: Luo AI local action router, Planner reminders/ICS, Recorder waveform/editing.
4. Deepen Files, Notes, Camera and Music with tested workflows, not just extra buttons.
5. Advance Paint's canvas/layer engine and Browser/Engine security architecture.
6. Design and validate Luo Mail's real mail backend before enabling communication.

## Provenance and AI-image detection limitations

A file may be copied, edited, re-encoded, or stripped of metadata. `OWNER_PACKAGE_NAME` identifies the app recorded by Android as inserting a media item; it does not prove the original creator. EXIF software, folder names and filenames are hints. A text marker such as “Stable Diffusion” is not a cryptographic proof. Strong claims require validating a signed Content Credentials/C2PA manifest and its trust chain. When evidence is absent or conflicting, show “Unknown source” and explain why.
