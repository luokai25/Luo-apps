# Luo Apps — Product Quality & Feature Roadmap

## Verified work and next engineering wave — 2026-12-21 (refreshed after v1.0.651)

### Completed and CI-verified

- Files/Notes conversion and preview hardening merged in PR #19. The post-merge main CI passed unit tests plus Android 12/API 31 and Android 15/API 35 instrumentation and built the debug APK. Signed release publication is tracked separately and must be verified by its APK and checksum assets.
- Scanner multi-format and batch-size regression tests and row-wise image normalization are included in the published `v1.0.646` baseline.
- The existing Paint photo-to-painting pipeline and 230-site Browser catalog were confirmed in source; do not rebuild these foundations unnecessarily.

### CI runtime maintenance — 2026-12-21

- The Android CI and signed-release workflows now use current Node 24-capable action releases for checkout, Java, Android SDK setup, Gradle setup, artifact upload and GitHub release publication. Validate both workflows on the next main build before treating the action migration as complete.
- Android CI push filters now include every `engine/luo-engine/**` source and every `.github/workflows/**` file, so Rust crate or release-workflow changes cannot silently bypass the release gate.

## Current main integration — Browser, Gallery, Network, widgets and scanner QA (published in v1.0.650; scanner text fix in v1.0.651)

- Adds local-first search over the existing 230-site catalog when the first-party API is not configured, with Arabic alias matching, source labels, bounded query input and stale-search cancellation on navigation/tab close.
- Makes Gallery audio preview status track buffering, ready, playing and ended states.
- Adds an Android instrumentation smoke test for repeated Network dashboard refreshes.
- Scanner instrumentation adds three public-web photo fixtures, Arabic/English OCR, JPEG/PNG/WEBP + EXIF coverage, 1/2/5/10-page OCR batches and 1/2/5/10/25/50/100/300-page decode/import stress runs. Keep main’s row-wise image enhancement path; the stale scanner branch reintroduced a full-frame IntArray and is not safe to merge.
- Validates public HTTPS result URLs again at the Search HTML renderer boundary and adds an unsafe-scheme regression test.
- Adds native Music, Planner, Notes and Camera/Recorder quick-action widgets. The AppLock hardening is now on main: every widget launch/control is routed through the allowlisted receiver, private previews and playback state are redacted while locked, and Notes/Planner SQLite reads run off the launcher thread. Unit tests cover target allowlisting and privacy policy.
- Updates the app status snapshot with verified implementation boundaries and security gates. The latest main revision `b86fad61` is published as signed release `v1.0.651`; Android CI run `50857308589` passed and release workflow run `50859182489` passed APK signing, checksum generation and publication.

### Next implementation order

1. **Luo Mail:** local-storage regression coverage is now in place for encrypted draft/attachment round trips, ciphertext tampering, legacy migration, filename/path safety, metadata-size mismatch and failed empty imports. Continue independent account-trust, E2EE and transport review; keep network sending disabled until those gates pass.
2. **Luo Paint:** benchmark the current 2-million-pixel photo processor and design bounded tiled processing before raising export resolution. Preserve edge continuity across tile boundaries.
3. **Luo Share:** complete TLS 1.3 exporter runtime conformance on supported Android API levels, then obtain independent security review before enabling a direct listener. No cloud relay.
4. **Luo Engine:** keep crawler/indexer and search API work separate from the Android shell. A full-page index needs a deliberate, polite crawl budget, robots handling, deduplication and a hosted/static distribution plan.


This roadmap is based on a source-level audit of the current Android modules. It is a working engineering plan, not a claim that every listed feature already exists. All work stays on `main`, is tested in CI, and is released only after signed APK publication is verified. Latest verified release: `v1.0.651`.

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
- Next: scheduled reminders/notifications, all-day events, recurrence exceptions, time-zone/DST correctness, ICS import/export, calendar permission UX, widget resizing/configuration and agenda view.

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
