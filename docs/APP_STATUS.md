# Luo Apps — Application Status

## Verified implementation snapshot — 2026-12-21 (refreshed after v1.0.651)

This dated snapshot is the current reference for the areas below. Older milestone notes remain for history; where they say a feature is only planned, use this snapshot when newer code and tests are listed here.

### Build and release evidence

- Files/Notes update PR #19 is merged on `main` as `2b6de88`.
- Post-merge Android CI run `50688683544` passed the unit suite, Android 12 API 31 instrumentation, Android 15 API 35 instrumentation, debug APK build and artifact upload.
- Latest main revision `b86fad618f0c9f6ae68104da0bc4b6c433ab5daa` is published as signed release `v1.0.651`. Android CI run `50857308589` passed after the MD Scanner text-encoding correction; release workflow run `50859182489` completed successfully and published `Luo-Apps-1.0.651.apk` (86,699,817 bytes) and `Luo-Apps-1.0.651.apk.sha256`.

### Recently verified app capabilities

- **Luo MD Scanner:** offline OCR with bundled English/Arabic Tesseract models, image import, camera capture, page ordering, searchable PDF export and session recovery. Arabic OCR and progress/status labels were also corrected for UTF-8 display in `v1.0.651`. Instrumentation QA now covers three public-web image types (a public-domain 1837 printed page, a CC BY 4.0 shadowed document layout and a no-text landscape negative), synthetic Arabic/English OCR, JPEG/PNG/WEBP decode, EXIF orientation, sequential OCR batches of 1/2/5/10 pages, and decode/import batches up to 300 pages (493 persisted page copies total), plus deletion and recovery checks.
- **Luo Files:** conversion now plans mixed selections per file, rejects unsupported routes instead of silently copying/renaming, validates output signatures and uses bounded PDF rendering. DOCX/XLSX/PPTX preview parsing rejects unsafe XML constructs and limits extracted content.
- **Luo Notes:** PDF preview has bounded bitmap sizing, page navigation, zoom/pan and safe lifecycle cleanup. Office document preview is read-only and bounded; it is not a full Office editor.
- **Luo Gallery:** video editing is a Gallery feature, not a separate launcher app. The current Video Studio foundation includes multi-clip timeline editing, trim/reorder, an audio track, preview and export. Media-origin hints remain evidence-based; EXIF, folder/name and app signals are not proof that an image was AI-generated. The current main update includes playback-state-driven audio preview status so the UI does not remain stale while music is playing.
- **Luo Paint:** the current studio includes image import, eight local photo-to-painting styles (Oil, Watercolor, Sketch, Illustration, Anime, Pastel, Charcoal and Pixel Art), strength adjustment, original-image comparison, drawing layers, project save and PNG export. The photo processor currently enforces a 2-million-pixel input budget; high-resolution tiled processing remains a quality improvement, not an implemented capability.
- **Luo Browser:** the Android browser has secure WebView navigation, downloads, tabs, bookmarks/history and a curated directory of 230 unique HTTPS sites. The current main update adds local-first directory search with Arabic aliases and explicit source labels. The results renderer validates public HTTPS URLs again before creating clickable links. Full-page Luo Search still requires a configured first-party search API; the Rust Luo Engine crawler/search services remain a separate engine build and are not yet an embedded on-device full-web index.
- **Luo Network:** the dashboard samples connectivity, traffic and device-health metrics with guarded system-service access. The current main update adds an Android instrumentation smoke test that keeps the dashboard open across repeated system-service refreshes to protect against the previously reported activity-close crash.
- **Luo Mail:** local drafts and attachments are encrypted with Android Keystore-backed AES-GCM. Attachment decryption authenticates the complete bounded envelope before exposing plaintext and checks decrypted size against metadata. Android instrumentation now covers encrypted draft/attachment round trips, ciphertext tampering, legacy plaintext migration, filename/path safety, size mismatch and empty-import cleanup. Cross-user sending, discovery, store-and-forward and background delivery remain disabled; the Send control stays disabled until account trust, E2EE and transport are independently reviewed.
- **Luo Share:** QR invitation validation, endpoint checks, frame sequencing and staged-file primitives exist. There is no production transfer listener. Direct transfer remains gated on TLS 1.3 exporter runtime conformance and independent security review; no cloud file relay is part of the approved design.

### Remaining integration and evidence gates

- The supplied full Luo PDF/Converter source archive and build scripts were not accessible from the current project attachment store. The native PDF/conversion features above are available, but full source-feature parity cannot be claimed until those source files are reattached or made accessible through a connected folder.
- Continue app-by-app Android 12/15 instrumentation, physical-device interaction checks and low-memory/performance testing. A green build is not a substitute for physical-device validation.
- Keep Luo Mail and Luo Share network actions disabled until their explicit cryptographic and transport gates pass. Do not replace these gates with an improvised protocol or an unreviewed relay.


## Approved expansion — active implementation

The user approved Luo Home, Luo 3D, Luo Code, Luo Academy and Luo Maps as standalone apps, plus Luo Calculator as a standalone app and Luo Video Editing only as a feature inside Luo Gallery. Luo Calculator, Luo Code and Luo MD Scanner are now integrated; the remaining approved items are planned. The scope, product contracts, safety boundaries and delivery order are documented in `APP_EXPANSION_BATCH_01.md`. Luo Home, Luo 3D, Luo Academy, Luo Maps and Gallery video editing remain planned, not implemented or device-verified.

The production development branch is `main`, and all new implementation commits target `main`. Existing feature branches are legacy changesets under review; no new development is being done on them. Luo Apps currently contains seventeen native Android app experiences on `main`, including Luo MD Scanner. The former standalone Vault launcher entry has been removed; app locking is handled through Luo Settings. The scanner is registered in the icon-only launcher, declared as a non-exported activity and included in AppLock routing. Its row-wise image-normalization memory optimization passed Android 12 and Android 15 instrumentation CI and the debug APK build on commit `c22c26d`.

## Luo Motion Launcher

- Opens directly on an icon-only app field; no title, labels, page indicators or extra controls.
- Drag horizontally to rotate the app constellation.
- Drag vertically to change the field's viewing tilt.
- Pinch to zoom the app field.
- Icons respond with depth, scale, ambient motion, spring feedback and haptics.
- Safe drawing insets keep the field clear of system bars and display cutouts.
- Seventeen icons on `main`: Gallery, Camera, Music, Notes, Files, Planner, Settings, Recorder, Network, AI, Browser, Mail, Paint, Share, Calculator, Code and MD Scanner.

## Luo Home-screen Widgets

- Native Music widget provides track metadata and previous/play-next controls, with app-lock-aware behavior.
- Planner widget shows the next open task and outstanding-task count.
- Notes widget previews the most recent pinned/recent note only while AppLock is off.
- Quick Actions widget opens Camera and Recorder.
- All widget app launches use a non-exported allowlisted receiver that checks AppLock at tap time; no direct Activity PendingIntent bypass remains.
- When AppLock is enabled, Notes/Planner content and Music metadata are redacted, Music transport controls route to the lock screen, and Settings refreshes all installed widgets after PIN or lock changes. The Music playback indicator is also hidden while locked so the widget does not reveal whether audio is playing. The latest main security follow-up is covered by Android CI run `50847501409` (success).
- Notes and Planner SQLite reads run on a dedicated worker; system widget-update broadcasts remain active until the background update finishes.
- Widget pinning is available from Settings on Android 8+ when supported by the home-screen launcher, with the system Widgets menu as fallback.
- Unit tests cover the widget target allowlist, rejection of unknown targets and private-preview redaction policy.




## Luo Code

- Added as the sixteenth launcher app, registered as a non-exported activity and included in AppLock target routing.
- Uses Android's Storage Access Framework: the user explicitly chooses a project folder and Luo Code persists only that folder permission.
- Project explorer supports directory navigation, create file/folder, open, rename and delete through the selected storage provider.
- Multi-tab source editor with lexical syntax coloring for common languages, line-number gutter, in-file search, undo/redo and debounced auto-save.
- Text files are bounded to 1.5 MB per editor buffer and the project list is bounded to 1,200 entries to protect low-memory phones.
- Restricted JavaScript execution uses Rhino with Java interop denied, safe standard objects, a source-size limit, bounded console output and an instruction budget to stop runaway loops. It runs in-process and is not an OS-level sandbox.
- Other languages currently have editing/highlighting only; compilers, language servers, debugger, terminal, Git integration, build tools and full project templates are not yet implemented.
- Unit tests cover search, highlighting, JavaScript output, Java class-access denial, runaway-loop stopping and source-size rejection. CI and physical-device validation are pending.


## Luo Code Agents — active implementation

- /claude and /claude <instruction> are recognized by the Luo Code command parser. Unknown commands are rejected, not executed.
- Android now has an Agent setup dialog for HTTPS host URL, per-user host token and user-owned Anthropic API key. Credentials are encrypted using Android Keystore-backed AES-GCM. The health test sends no API key.
- Android now collects a bounded SAF project snapshot, excluding common secrets, signing keys, VCS and generated folders; creates a Claude session; streams events; displays tool-approval requests; supports plan/execute follow-ups, cancellation and change-list refresh.
- Reviewed changes can be applied back to the selected folder only after explicit confirmation. The apply path checks the uploaded baseline hashes and skips locally modified files; users must close editor tabs first to prevent stale-buffer overwrites. Binary files are transferred as base64 with output size limits.
- Added services/claude-agent-host/: per-user authenticated control plane, one Docker worker and internal network per session, unmodified Claude Code CLI through the Agent SDK, SSE events, plan/execute modes, tool approvals, cancellation, project file validation and temporary workspaces.
- Worker isolation: non-root user, read-only root filesystem, dropped capabilities, no-new-privileges, 2 GiB memory, 1 CPU, 256 PID cap, bounded tmpfs workspace and allowlisted egress proxy. Docker socket control plane must run on a dedicated Linux VM.
- The real API key is held only in host control-plane memory and injected by a private Docker-only Anthropic relay. Worker/CLI receives a random per-session relay token, never the real key. Direct worker egress to Anthropic domains is blocked. V1 uses a user-owned Anthropic API key, not Claude.ai subscription/OAuth credentials.
- Production startup is gated on reviewing and satisfying Anthropic's applicable commercial terms. The environment flag is not itself legal approval.
- Agent Host CI passed Node policy tests, syntax checks and builds for the worker, control-plane and egress-proxy Docker images.
- Android connection UI changes are in Android CI. No live Claude session has been started, no host is deployed, and no APK release containing this work has been published.
- Luo App Module v1 now has a strict manifest, bounded installer, staged replacement, launcher registration, app-lock routing and an offline WebView runtime. Publish is available from the Claude session after all reviewed changes are applied.
- Module limits: 300 files, 3 MB per file, 15 MB total; HTML/CSS/JS and local assets only; no Android permissions, native bridge, remote navigation or network requests.
- Next: complete Android CI/device validation, test against a deployed Agent Host using a user-owned Anthropic API key, add richer diff/conflict resolution and module management/update/removal UI.

## Luo Calculator

- Added as the sixteenth launcher app and registered as a non-exported Android activity.
- Decimal-safe arithmetic using BigDecimal with bounded precision and deterministic formatting.
- Recursive-descent expression parser supports operator precedence, parentheses, unary signs and postfix percentages.
- Standard keypad, backspace, clear, calculation history and history recall.
- JVM tests cover precedence, parentheses, unary signs, percentages, repeating decimals, division by zero, incomplete expressions and trailing invalid input.
- CI compilation/test status and physical-device interaction/accessibility validation are pending; scientific functions, constants, unit conversion and graphing are not yet implemented.

## Luo Gallery + Photo Studio

- Reads device photos and videos through MediaStore after permission is granted.
- All/Photos/Videos/Favourites filters, albums, search, date-grouped timeline and video duration labels.
- Thumbnail grid, full-screen image preview and in-app video playback.
- Persistent favourites and newest/oldest/name sorting.
- Multi-select, select-all, bulk sharing and bulk favourite management.
- Android 14+ selected-media access support and permission refresh on foreground return.
- Import media through Android's document picker.
- Photo Studio opens from Gallery; there is no standalone Editor app or launcher icon.
- Integrated editing: Original/Mono/Warm looks, exposure, contrast, saturation, rotation, crop presets, draggable crop framing, undo/redo and JPEG export.
- Edited photos are saved into Pictures/Luo Apps and returned to the Gallery view.

## Luo Motion

- Added a shared Jetpack Compose gesture foundation in `LuoMotion.kt`: directional swipes, long press, tap/double tap, pinch and circular-gesture recognition.
- Luo Camera uses tap-to-focus, double-tap zoom reset, pinch zoom, swipe up/down for advanced controls, swipe left/right for front/rear camera selection, long press for advanced controls, and circular gestures for zoom adjustment.
- Camera's default view has been simplified: lens emulation, flash, zoom presets, OEM photo modes, document scan and advanced settings are now in one scrollable contextual panel opened by swipe-up, long-press or the compact top control. The main surface keeps the preview, capture, gallery review and photo/video mode switch.
- Luo Gallery supports pinch-to-adjust grid density (2–6 columns), long-press to enter multi-select, and left-swipe to reveal share/more actions with right-swipe dismissal.
- Luo Files supports left-swipe to reveal favorite/share/select actions, right-swipe to dismiss the contextual row, and long-press to select; vertical list scrolling is not consumed by the horizontal-only gesture mapping.
- Luo Notes cards reveal their contextual action menu on left-swipe or long-press; right-swipe dismisses it. The visible More control remains as an accessible alternative.
- Luo Music left-swipe reveals share, playlist and favourite actions; right-swipe dismisses them; long-press shares a track. A compact More control remains available.
- Luo Planner long-presses a task to share its title, details, due date and priority.
- Scroll surfaces do not consume one-finger drags when no swipe action is configured; this keeps normal gallery scrolling intact.
- Added a shared, restrained open/close window-animation theme for Luo activities: short fade, slight scale and subtle translation. Android's system animation settings remain authoritative.
- CameraX zoom limits remain authoritative; camera switching is blocked during recording and uses the existing capability-aware bind/fallback flow.
- JVM tests cover angle normalization and circular-gesture classification; device-level touch behavior still requires verification.
- Android CI and physical-device gesture validation are still required; this milestone is not yet declared device-verified.

## Luo Share — unified Android sharing milestone

- Added one shared `LuoShare` API for provider-backed content URIs and plain text.
- Routed Camera photo review, Gallery single/multi-select, Files multi-select, Notes text sharing, Recorder audio sharing, Music track sharing, Planner task sharing and Browser page sharing through the shared API.
- Multi-item sharing includes every URI in ClipData and grants temporary read access; file paths and `file://` URIs are rejected. URI count is bounded and duplicate items are removed.
- MIME types are normalized and malformed values fall back to `application/octet-stream`.
- Added JVM tests for MIME normalization and malformed input handling.
- This milestone hands content to Android's Sharesheet. It does **not** yet implement QR pairing, discovery, Luo-to-Luo network transfer, resumability or a desktop receiver. Those remain separate milestones with security review gates.

## Luo Share — standalone transfer app milestone

- Added Luo Share as its own launcher icon and native activity.
- Added a multi-file Storage Access Framework picker that accepts arbitrary MIME types and preserves provider-backed content URIs.
- Added a bounded-memory stream copier using 64 KiB chunks, incremental SHA-256 and byte-count verification; callers own stream cleanup and partial-output cleanup.
- Added filename normalization and unit tests for multi-chunk payloads, length mismatch and unsafe path-like names.
- The screen separates Nearby, Anywhere and Receive flows and labels unavailable transports honestly.
- Added ZXing Core 3.5.4 (Apache-2.0), QR encoder/decoder, CameraX Y-plane analyzer and a native CameraX live preview in the Receive tab.
- Scanned payloads are decoded as strict Luo Share invitations and checked for expiry, private LAN addresses and membership in the active Wi-Fi/Ethernet subnet. Invalid codes are rejected; a valid code is reported as validated only.
- Scanning does not start a socket, authenticate a peer or transfer files. TLS pairing/handshake, Bluetooth, direct internet P2P, resume persistence and two-device integration tests remain non-operational. Luo Share must never use a file relay, TURN, cloud object storage or hosted file proxy; if direct connectivity fails, it reports the limitation and offers a nearby transport. See `LUO_SHARE_PROTOCOL_V1.md`, `LUO_SHARE_PAIRING_HANDSHAKE_DRAFT.md` and `LUO_SHARE_TRANSPORT_ROADMAP.md`.

## Luo Camera

- CameraX live viewfinder with photo and video capture.
- Photos and videos are saved into Luo Apps media folders.
- Front/rear switching, photo flash modes, video torch, tap-to-focus and device-supported zoom/exposure.
- Pinch-to-zoom, double-tap zoom reset, zoom presets and a zoom slider.
- Collapsible Pro Controls with exposure compensation.
- Capture timer, composition grid, latest-photo thumbnail and full-screen photo review.
- Source now includes direct photo sharing from the review screen.
- Camera hardware behavior, lens-specific capability ranges and sharing targets still require physical-device verification.

## Luo Document Scan

- Native Compose/CameraX scanner is already integrated into Luo Apps; it does not use the supplied legacy WebView host.
- Capture pages with CameraX or import an existing image, then auto-detect page edges using the Kotlin `LuoDocumentEdgeDetector`.
- Adjust all four page corners manually, re-run detection, and apply Original, Magic, Gray, B&W or Adaptive filters before adding a page.
- Multi-page sessions support up to 12 pages, per-page removal, clearing the session, and PDF export to Documents/Luo Apps/Scans.
- Output dimensions are capped at 2,200 px on the longest edge and 4 million pixels per page; a session is capped at 24 million retained pixels to reduce memory pressure.
- Page thumbnails now expose explicit left/right reorder controls; the exported PDF follows the displayed page order.
- Added a bounded, offline sharpness estimate (maximum 900 px analysis edge) for captured and imported pages. Low-confidence blank/low-detail pages are left unclassified; likely blur produces a non-blocking retake suggestion.
- Added an on-demand processed-page preview before adding a page, with Original/Processed comparison tabs. The preview runs perspective crop and the selected filter off the UI thread, shows the actual output in a dismissible modal, and releases its temporary bitmap on dismissal. Page replacement/addition is disabled while the preview is rendering.
- Added a Paper enhancement filter with bounded per-channel white-balance correction and low-frequency illumination flattening. It operates in place on the already bounded scan pixel buffer and uses a 48×48 maximum luminance grid rather than a full-resolution integral image. JVM regression tests cover yellow-cast reduction, broad lighting differences, and invalid buffers; CI validation is pending.
- Added deterministic JVM coverage for crisp edges, softened edges, blank pages, and invalid sharpness input. Android CI run #386 passed unit tests, emulator crypto instrumentation, debug APK build, and artifact upload; physical-device blur-threshold validation remains outstanding.
- Remaining source parity work: before/after comparison, advanced illumination/white-balance cleanup, finger/edge removal, document classification, book-spread splitting with RTL/LTR order, OCR, annotations, and true curved-page dewarping.
- Scanner detector accuracy still needs dedicated deterministic native test fixtures and physical-device validation.

## Luo MD Scanner

- **Integrated on `main` as the seventeenth launcher app.** The scanner activity is declared non-exported and included in the app-lock routing.
- Captures pages with the camera or imports existing images in batches. A session supports up to 300 pages; imported pages are persisted in app-private storage, originals remain untouched, deleted pages clean up only their own persisted copies, and page-level OCR checkpoints support recovery after interruption.
- OCR modes: bundled offline Tesseract Arabic + English, and fast English ML Kit recognition. Recognition runs sequentially one page at a time to limit peak memory. Extracted text can be reviewed/edited and exported as Markdown.
- Image handling covers JPEG, PNG and WebP, large photos and EXIF orientation. Regression coverage includes public web photos, document/landscape images, ordinary scenery rejection, Arabic and English text, rotation, and distinct mixed-format batches of 1, 2, 5, 10, 25 and 50 images (96 persisted inputs in the mixed-batch test).
- The latest image-normalization change processes pixels row-by-row rather than allocating a full-frame temporary pixel array. Android 12 and Android 15 instrumentation tests and the debug APK build passed for commit `c22c26d`. Physical-device validation remains separate from emulator CI.

## Luo Music

- Device music library, search and document-picker import; imported document URIs are remembered across launches.
- Persistent favourites with All Music/Favourites filtering and star controls in the library and now-playing panel.
- Native playback, seek, repeat-one and track navigation.
- Playback completion and previous/next controls follow a persisted queue of track URIs.
- Playlist creation and playlist filtering; playlist contents persist locally.
- Shuffle order persists across launches; repeat modes cycle through Off, Repeat All and Repeat One.
- Queue, playlists, shuffle and repeat state are stored locally; missing/unavailable tracks are skipped when rebuilding the active queue.
- Media3 ExoPlayer is owned by LuoMusicService; MusicActivity connects through MediaController and does not own or release the service player.
- MediaSession publishes track metadata to Android media controls; ExoPlayer manages audio focus and becoming-noisy route changes.
- Queue reorder, removal, clear and shuffle synchronize the service playlist while preserving the active track, playback position and playing/paused state.
- Repeat Off/All/One maps to the Media3 player; the active session URI and position are restored when the library reconnects.
- Imported document URIs are remembered only when Android confirms persistable read access; inaccessible stale imports are removed instead of shown as playable tracks.
- Lock-screen/notification visibility, Bluetooth/headset controls, interruptions and OEM background restrictions still require physical-device verification.

## Luo Notes

- Offline-first SQLite storage; notes persist across restarts without an account or network connection.
- Search across titles, note content and tags.
- Note and checklist modes, tappable task completion, inline task editing, completed-task strike-through and live completion counts.
- Editable folders, folder filters, tags, colour labels, pinning, archive, trash, restore and permanent deletion.
- Backward-compatible database migration for legacy notes.
- Automatic local saving while writing and manual save on leaving the editor.
- Share notes through Android's share sheet.
- Export notes and checklists as paginated PDF or editable Word (.docx) through Android's document picker.
- Future quality passes: richer formatting, attachments, reminders, widgets, encrypted backup/import and optional sync.

## Luo Files

- User-granted folder access through Android's Storage Access Framework.
- Folder navigation, folder creation, import, search, sorting, multi-select, rename, delete, share and ZIP creation.
- Previews for common image, video, audio, text and PDF formats where Android support is available.
- Basic text extraction from common Office Open XML documents; this is not a full-fidelity Office editor or renderer.
- ZIP browsing and guarded extraction with path traversal checks, duplicate/destination collision rejection, entry/file/total size limits, and rollback of every item created by a failed or canceled extraction; pre-existing destination content is left untouched.
- Large imports, recursive copy/move and ZIP extraction stream data in bounded buffers and check coroutine cancellation between chunks; failed imports and canceled/failed tree copies clean up their partial destination where the storage provider permits it. A failed move also attempts to roll back its copied destination instead of leaving an unexpected duplicate.
- Android-compatible apps are used for formats that are better handled externally.
- Android cannot execute Windows/macOS desktop applications; unsupported formats require a compatible Android viewer, conversion or remote-computing workflow.
- Global recent/favourites behavior and robust paging for very large folders remain quality targets.

## Luo Planner (Planner + Calendar)

- Offline-first SQLite task storage.
- Today boundaries advance by calendar day rather than fixed 24-hour intervals, avoiding daylight-saving transition errors.
- Today, Upcoming, All and Done views; task completion, due dates, optional notes and priority levels.
- Daily progress overview and local date selection.
- Month/week calendar surfaces, reliable reminders, recurring tasks, habits, goals, subtasks and backup remain planned.

## Luo Settings + app lock + updater

- Dedicated Settings activity with a compact-screen-friendly layout.
- Biometric and password/PIN app-lock options are available through Settings.
- Update prompt displays Luo Apps and release version, never raw GitHub URLs.
- Download completion, checksum, package/version/signature validation and Android installer handoff.
- Retains the verified APK until the installed package version is confirmed.
- Preserves pending update state if the installer is canceled or cannot open, with a resume-install action.

## Luo Recorder

- Native audio recording saved to the device's Music/Luo Recorder location.
- Safe cleanup of failed or invalid recordings.
- Asynchronous playback preparation, completion/error cleanup, pause/resume, rename and delete.
- Playback preparation state is surfaced in the recording list to prevent duplicate preparation taps.
- Recording rows use left-swipe to reveal share, rename and delete actions; right-swipe dismisses the action row, long-press shares, and a compact More control remains available.
- Background recording and playback behavior require physical-device validation.

## Luo Network

- Live connection state, transport, Android internet validation and metered-network status.
- Download/upload rates derived from total device traffic and elapsed sample time.
- Device diagnostics for battery percentage/temperature, memory use and Android thermal status where exposed.
- Polling follows the activity lifecycle and pauses while the screen is stopped.
- System diagnostics are sampled on an IO dispatcher so periodic reads do not block Compose rendering; speed calculations guard unavailable/reset counters and elapsed-time edge cases.
- Each system-service read is isolated so unavailable diagnostics can degrade gracefully.
- Battery temperature is not CPU temperature; some devices do not expose detailed thermal readings.
- The previously reported app-close/crash still needs a real crash trace and device reproduction before its root cause can be confirmed.

## Luo AI

- Dedicated L-U-O character identity and contextual app/tool entry points.
- Intended as a device-side helper, not a general-purpose cloud LLM chatbot.
- Continue expanding contextual actions while keeping app-lock rules and explicit user control intact.

## Shared translation capability

- Luo Translate is planned as a cross-app capability rather than a separate app.
- Integration targets include supported text/document workflows and future transcription/subtitle flows.
- Luo Scanner and Luo Finance are intentionally deferred.

## Luo PDF + Luo Converter source integration

- Audited the supplied Luo PDF source, its roadmap, and the Luo Converter build source.
- Added `docs/LUO_PDF_CONVERTER_INTEGRATION.md` with the source-derived feature inventory, existing Luo Files coverage, security gates, validation results, and staged integration plan.
- Luo PDF geometry and Phase 1 image-processing tests pass. The source archive omits complete detector fixtures; a regenerated combined stress suite currently produces corner-error failures, so detector parity is not verified.
- Converter and PDF JavaScript modules pass syntax checks. The supplied legacy WebView hosts are not to be copied unchanged; secure local asset serving, a restricted bridge, SAF storage, resource limits, and license inventory are required first.
- The scanner and PDF subset are already native features in Luo Apps; the supplied full scanner feature set is only partially ported. Files already has native image/PDF/video-frame conversions. A new explicit conversion planner now handles mixed selections and reports unsupported/skipped inputs instead of silently ignoring them; CI #389 is validating that change. The full universal-conversion engine has not yet been imported.

## Engineering and verification

- Kotlin and Jetpack Compose remain the Android UI and platform-integration layer.
- CameraX, MediaStore, Android lifecycle, permissions, document access and package installation use native Android APIs.
- Every main-branch push triggers a signed release build and GitHub Release publication.
- A successful CI build proves compilation and packaging only. Physical-device validation remains required for camera hardware, media permission states, playback, storage access, biometric flows, network diagnostics and Android package installation.
- Never describe a feature as device-tested unless it has actually been exercised on a physical device.

## Cross-device compatibility policy

Luo Apps is designed for the full declared Android support range, not one handset. The current Gradle configuration declares Android 8.0 (API 26) as the minimum and targets API 35. Every new feature and fix must preserve that range unless a documented product decision intentionally changes it.

### Required compatibility coverage

- **Android versions:** API 26, 28/29, 30/32, 33, 34 and 35; include newer Android releases as they become part of the supported test fleet.
- **Device vendors:** validate stock Android/Pixel behavior and vendor-modified builds from Samsung, Xiaomi/Redmi/POCO, Motorola, OPPO/OnePlus and other available test devices. Vendor-specific behavior must not be assumed identical.
- **Form factors:** compact phones, tall/narrow phones, large phones, tablets/foldables where layouts support them, landscape and portrait, display cutouts, gesture navigation and three-button navigation.
- **Hardware variation:** no camera, front-only/back-only cameras, camera flash absent, limited zoom/exposure ranges, microphones unavailable or occupied, no biometric hardware, different audio codecs, and unavailable thermal/traffic diagnostics.
- **Permission variation:** deny, permanently deny, grant selected photos only, revoke while app is backgrounded, and return from Android Settings.
- **System variation:** low memory, process recreation, battery saver, Doze/background restrictions, storage provider differences, metered/offline networks, interrupted downloads, and installer permission denied/canceled.
- **Accessibility:** font/display scaling, TalkBack labels, contrast, touch target size, keyboard/IME behavior and right-to-left layout.

### Cross-device implementation guardrails

- Treat optional hardware and system sensors as optional; detect capabilities before using them and provide a usable fallback.
- Do not assume every device has front and rear lenses, flash, biometrics, hardware zoom, thermal status or traffic counters.
- Avoid hard-coded screen dimensions, fixed 24-hour day arithmetic, synchronous file/media work on the UI thread, and unbounded media/folder loading.
- Handle permission revocation and lifecycle transitions without crashes or stale UI state.
- Keep all device-specific limitations explicit in the UI instead of reporting fabricated zero values or silently failing.

### Current compatibility fixes and remaining gates

- **Camera:** source now checks whether the requested lens exists and falls back to the other available lens; devices with no compatible camera show a graceful unavailable state instead of relying on a failed bind.
- **Gallery:** Android 14+ limited photo/video access is surfaced with a Manage action; permission state is refreshed when returning to the app.
- **Network:** unavailable system readings remain unavailable; sampling is lifecycle-aware and runs off the UI thread.
- **Verification:** CI compilation is not a substitute for emulator/physical-device testing. Maintain a device/API test matrix and record the exact model, Android API, permission state and reproduction steps for every hardware-specific defect.

## Luo Vault — initial encrypted-storage implementation

- Added an icon-only launcher entry and a dedicated Vault screen.
- Imports files through Android's system document picker; no broad storage permission is requested.
- Encrypts actual file contents using AES-256-GCM with a non-exportable Android Keystore key.
- Ciphertext is stored in app-private no-backup storage; the original source file is never silently deleted or modified.
- Authenticated decryption detects modified or corrupted ciphertext.
- Includes search, per-file decrypt-and-export through Android's save picker, and permanent deletion of encrypted copies.
- **Security boundary:** this first implementation is device-local encryption, not cloud backup or portable recovery. Clearing app data, uninstalling, some device resets, or loss/invalidation of the Android Keystore key can make stored ciphertext unrecoverable. Do not promise recovery until a separately designed, user-controlled recovery-key/export format is implemented and tested.
- Vault imports are now integrated into Luo Camera (captured photo and video), Gallery (multi-select media), Files (selected documents) and Notes (encrypt a private text copy).
- Handoffs preserve the source item: the Vault stores an encrypted copy and never silently deletes the original.
- When an app password is configured, direct Vault launches and cross-app handoffs route through the existing password/biometric lock even if the global all-app lock switch is off.
- Vault and Password Vault re-authenticate when the user returns from the background. The Vault temporarily suppresses this re-authentication for Android's document picker round trips so import/export results are not lost.
- The AppLock target router explicitly recognizes VaultActivity and forwards the approved import payload after successful authentication.
- The current Vault still does not provide portable recovery-key export, independent biometric-per-session controls, or encrypted note editing in place.
- Large-file stress testing, key invalidation recovery UX, security review and Android-version/device matrix validation remain required.

### Luo Vault ecosystem integration — source pushed

- Shared `VaultIntents` handoff API routes app-originated file URIs or private note text into Vault.
- Camera: dedicated Private Photo and Private Video modes capture to private temporary files and encrypt directly into Vault without publishing the media to MediaStore/Gallery. Temporary plaintext is deleted only after encryption and the Vault index are durably committed; failed or interrupted captures remain available for retry.
- Camera: regular photos can be encrypted from photo review, and the most recently completed regular video can be encrypted from the capture controls. These regular-capture actions create an encrypted copy; the original remains in the media library.
- Vault scans for orphaned private Camera captures on launch and offers an explicit retry action after an interrupted handoff.
- Gallery: multi-select photos/videos and encrypt them in one handoff.
- Files: encrypt selected non-folder files; folders are deliberately excluded because a folder URI is not a readable file stream.
- Notes: encrypt a private text copy containing title, tags and body without changing or deleting the original note.
- Security routing: configured app PIN/biometric gate is applied to Vault even when the optional global lock toggle is disabled; AppLock forwards the handoff payload only after successful authentication.
- Privacy hardening: Vault sets Android FLAG_SECURE to block screenshots and recent-task previews; Vault index and app-lock preferences are excluded from cloud backup and device transfer.
- Crash recovery: stale plaintext verification temp files are cleaned when Vault starts. Decryption authenticates AES-GCM completely before exporting any plaintext. Private capture retries remain available while the temporary file exists.
- All these actions create encrypted copies. They do not remove or alter the original media, documents or notes.
- Required verification: test photo/video and multi-file imports, file-provider URI access, large files, interrupted imports, PIN and biometric flows, corrupted ciphertext, and key loss across supported Android API levels. A successful CI build is not physical-device validation.

### Luo Vault — password manager extension

- Added an integrated Password Vault screen reachable from the main Vault; it is not a separate launcher app.
- Stores service name metadata in a private app preference index; usernames, passwords, website URLs and private notes are encrypted as AES-256-GCM records under the same Android Keystore key used by Vault files.
- Add, reveal, edit and permanently delete credential records.
- Password and username copy actions use the Android clipboard and attempt to clear the copied value after 30 seconds if it is still the active clip.
- Password Vault blocks screenshots and recent-task previews.
- Password metadata index is excluded from cloud backup and device transfer; encrypted records live under no-backup app-private storage.
- Clipboard clearing is best-effort because Android and keyboard/clipboard providers can vary. Never treat it as a guaranteed remote wipe.
- Device-bound key loss still makes credentials unrecoverable; portable recovery remains a required next security milestone.

### Luo Vault — password manager and secure sharing

- Password Vault is integrated inside Luo Vault (not another launcher icon). Service title metadata is indexed locally; usernames, passwords, website URLs and private notes are stored in authenticated AES-256-GCM encrypted records.
- Credential records can be added, opened, edited and permanently deleted. Password reveal is opt-in in the detail view.
- Username/password clipboard copies are cleared after 30 seconds when the copied value is still the current clipboard item. This is best-effort; Android and other apps can retain clipboard content.
- Password manager and Vault activities set FLAG_SECURE and re-authenticate after returning from the background when a Luo password is configured. Password metadata is excluded from Android backup and device transfer; encrypted record files are in no-backup app-private storage.
- Secure file sharing decrypts to an app-private temporary cache file only after GCM authentication succeeds, shares it with a read-granted FileProvider URI, and schedules local cleanup after 15 minutes. Recipients can still copy or retain the shared content; this is not end-to-end encrypted messaging or a remote wipe.
- Temporary shared plaintext is cleaned on next Vault start when older than one hour if the scheduled cleanup did not run.
- Failed private-camera capture retries are tied only to the exact failed capture path; Vault no longer guesses by selecting an unrelated stale cache file.

### Luo Vault — portable recovery milestone (source implementation)

- Added a dedicated Recovery screen from the main Vault.
- Exports all indexed Vault file contents and encrypted Password Vault records into one portable `.lvr` archive.
- The complete archive is encrypted with AES-256-GCM using a key derived from a user-chosen passphrase via PBKDF2-HMAC-SHA256 (250,000 iterations, random salt and IV).
- The passphrase is never stored by Luo. Users must keep it separately; a lost passphrase cannot be recovered.
- Restore decrypts and authenticates the complete archive before staging or importing any record. It validates archive paths, record IDs, duplicate entries, manifest size and a 512 MB uncompressed payload ceiling.
- Restored records are re-encrypted under the destination device's Android Keystore key. Existing records are retained; colliding IDs are reassigned, including rewriting the encrypted password-record ID.
- Temporary plaintext staging files are kept in app-private cache and deleted in a finally path; stale recovery workspaces older than one hour are cleaned when the Recovery screen starts.
- Recovery screens block screenshots and require re-authentication after background return when a Luo password is configured. System document-picker round trips are explicitly exempted so the result is not lost.
- Vault indexes and app-lock preferences are excluded from both cloud backup and Android device transfer. The manual recovery archive is the supported migration path, avoiding orphaned metadata without its device-bound encryption key.
- **Verification gate:** CI compilation, archive round-trip tests, wrong-passphrase tests, corrupted/truncated archive tests, large-backup stress tests, cross-device restore tests and physical-device validation are still required.
- Recovery now rejects malformed Vault indexes instead of silently treating them as empty, and requires the staged archive payload set to match the manifest exactly. Source implementation is not yet a verified recovery workflow.

### Luo Vault — private browser

- Added an isolated WebView browser reachable from Vault tools; it is not a separate launcher icon.
- JavaScript is disabled by default and can be enabled for the current session only.
- Third-party cookies are disabled; cookies, WebView cache, browsing history, form data and website storage are cleared when the browser leaves the foreground or closes.
- DOM storage, database storage, file/content access, mixed content and multiple windows are disabled. Only HTTP/HTTPS navigation is allowed; unsupported URI schemes are blocked.
- Downloads are deliberately disabled in this first browser iteration rather than writing unencrypted downloads outside Vault.
- FLAG_SECURE blocks screenshots and recent-task previews; background return requires re-authentication when a Luo password is configured.
- This is a privacy-hardened session browser, not an anonymity network. Websites and network operators can still observe connections and IP metadata; HTTP pages are not encrypted.

### Vault reliability hardening

- Vault, Password Vault and Recovery now share one synchronized Android Keystore key provider.
- The provider tests whether an existing AES-GCM key can still initialize encryption; if Android has invalidated it, the unusable alias is removed and a fresh local key is generated so a recovery restore can proceed.
- Existing ciphertext encrypted under a lost/invalidated key still requires a previously created recovery backup. Creating a new device key does not decrypt old data.
- Password Vault now includes a 24-character cryptographically random password generator that guarantees at least one uppercase, lowercase, digit and symbol character.

### Vault durability and interruption handling

- Vault file and password metadata indexes now use synchronous commits before the UI reports success.
- Private Camera captures remain in private cache until both encryption and the Vault index commit succeed; on an index-write failure the encrypted partial import is removed and the private capture is retained for retry.
- Encrypted-file deletion uses a same-directory tombstone rename, commits the index change, then removes the tombstone. On startup, interrupted tombstones are restored or deleted according to the committed index state.
- Recovery restore keeps its two metadata indexes rollback-aware and deletes newly encrypted payloads if either index commit fails.

### Luo AI ↔ Vault access boundary

- Luo AI now offers an explicit “Open private Vault” action.
- The user must tap the action; Vault authentication is enforced when a Luo password is configured, even if the global all-app lock switch is off.
- Luo AI does not silently enumerate, decrypt or read Vault files/passwords. Any future AI-assisted access must be separately selected and confirmed per item.

### December 6 — Vault reliability, network diagnostics and Music queue

- Vault no longer auto-imports an abandoned private Camera capture just because the user opened Vault. Only the exact private capture passed by Camera can be imported or retried; stale capture files are cleaned after 24 hours.
- Password Vault now validates its index IDs/titles instead of silently presenting a corrupt index as an empty vault. Clipboard clearing uses a per-copy token, so an older 30-second timer cannot clear a newer copied password.
- Password Vault saves use a staged encrypted file and rollback path; deletion uses a recoverable tombstone. Interrupted save/delete operations are reconciled at next launch.
- Luo Network now declares Android's `ACCESS_NETWORK_STATE` permission so Android can provide active network and validation diagnostics. The screen still gracefully handles devices that do not expose particular readings.
- Luo Music shuffle now keeps the current song playing while reshuffling the remaining queue. Repeat All wraps manual Previous/Next as well as automatic track completion.
- Added a persistent Up Next dialog: users can inspect, reorder and remove queued tracks. The queue order is saved.
- Build/release verification for these latest commits is pending; the previously published v1.0.311 does not include these changes.

### Luo Music — queue and playlist controls

- The Up Next queue is editable: tracks can move up/down, be removed, or the queue can be cleared. Queue customization persists, including an intentionally empty queue.
- Toggling shuffle preserves the current song and randomizes only the remaining queue. Disabling shuffle restores the library order while keeping the current track at the front.
- Repeat All wraps manual Previous/Next as well as automatic playback completion. Repeat One remains an automatic end-of-track behavior.
- Tracks can be added to existing playlists or used to create a new playlist. Duplicate playlist names are rejected rather than replacing existing content.
- Playlist management supports rename, delete (playlist only; source audio remains untouched), and removing a track from the selected playlist.
- Verification still required: full release build of the newest commit, playback tests across API 26–35, missing media permission/removed URI tests, audio-focus interruptions, process death, Bluetooth/headset routing, and background playback lifecycle. The current player is still activity-owned; a proper media playback service with notification and lock-screen controls remains a separate milestone.

### Vault metadata-corruption safety

- Main Vault and Password Vault metadata indexes now validate entry IDs and display names instead of treating malformed metadata as a genuinely empty vault.
- Main Vault will not delete or roll back deletion tombstones when its index cannot be parsed; this avoids destroying encrypted content after an interrupted deletion plus metadata corruption.
- New imports are stopped and staged encrypted files are removed if the existing Vault index is unreadable. The app does not overwrite the damaged index with a misleading empty list.
- Recovery remains the manual recovery route. A corrupt index without a recovery backup may require a dedicated index-repair/reconciliation tool; automatic file discovery is intentionally not used to silently rebuild trusted metadata.

### Activity recreation and in-flight Vault operations

- Vault no longer deletes every verified-export temporary file on each Activity creation. It only cleans stale abandoned exports, so a configuration change cannot interrupt a currently running export.
- Password Vault serializes save, delete and startup-recovery file transactions under one process lock. Recreating the Activity while an encrypted credential is being staged can no longer mistake that in-flight transaction for a crash and delete its temporary/previous file.

## Luo Mail — initial native implementation and next architecture

- Added a dedicated native MailActivity and launcher entry using the shared dark/silver design language.
- Added Inbox, Sent, Drafts, Archive, Spam and Trash mailbox surfaces.
- Added compose form and persistent local draft save/edit/delete.
- The Send control remains disabled; no account, network transport or cross-user delivery is implemented.
- Local drafts now use AES-256-GCM authenticated encryption with a non-exportable Android Keystore key; ciphertext is stored under `noBackupFilesDir` and written atomically. Existing SharedPreferences JSON drafts are migrated only after encrypted persistence succeeds, then the plaintext preference is removed. Corrupt ciphertext or key invalidation is surfaced without silently replacing the drafts with an empty list. This is device-local draft protection, not yet the reviewed end-to-end messaging protocol.
- **Selected product behavior:** when a recipient is unavailable, offer **Send when active** or **Don't send**. The first retains a pending message and retries when the device can run and a verified delivery route is available; the second leaves the composition as a draft.
- Delivery must not depend on direct P2P always being possible. NAT/CGNAT, carrier firewalls and Android background limits make direct delivery best-effort. A privacy-preserving wake-up hint can improve reachability; a future store-and-forward relay may hold only end-to-end encrypted ciphertext and minimal routing/expiry metadata.
- **Preferred E2EE library candidate:** stable OpenMLS 0.9.2 / MLS 1.0 (RFC 9420), for a controlled integration spike only. It is Rust-based and MIT-licensed. Host tests prove two-client group creation, encrypted message exchange in both directions, and rejection of modified ciphertext and duplicate-message replay. The isolated Android native probe now runs the same two-client exchange and negative checks. Luo CI compile-checks the Rust harness for arm64, armv7 and x86_64, links native `.so` files for all three with NDK 27.2/API 26, and packages a separate API 35 JNI instrumentation app. CI #406 passed Rust formatting, Clippy, workspace tests, Linux/Windows builds, all three Android ABI native links, Android probe APK build, and the x86_64 API 35 emulator JNI instrumentation test. Probe artifacts are not included in Luo Apps. This remains a test harness, not production app integration or an independent cryptographic audit.
- Signal libsignal was not selected as the default candidate because its repository is AGPLv3 and explicitly says external use is unsupported; vodozemac remains a comparative reference, not the primary Luo protocol candidate.
- OpenMLS has an independent SRLabs security assessment, but that audit excluded its crypto providers, storage providers and production delivery service. Public security advisories must be checked against the exact pinned version; Luo must add parser size/rate limits and crash-safe ratchet persistence.
- Begin with a registered RFC 9420 ciphersuite only. Post-quantum MLS suites remain draft-gated and must not be enabled in production until standardized, registered and reviewed.
- **Implemented local security:** Keystore-backed encrypted draft file with AES-256-GCM, atomic writes, bounded reads, legacy plaintext migration and fail-closed handling for unreadable data; device-local P-256 signing identity, self-signed identity record, freshness challenge helper and encrypted one-time replay ledger; deterministic genesis account-ID helper.
- **Design-only:** account-root lifecycle, mutual device enrollment ceremony, recovery, revocation, root rotation, checkpoints/transparency, production MLS runtime integration, AS/DS service implementation and offline encrypted delivery.
- **Not implemented yet:** cross-user E2EE, account-root key generation/storage, root-signed enrollment certificates, encrypted multi-message database/outbox, network transport, discovery, WorkManager retry, push wake-up hints, store-and-forward relay and attachments.
- **Verification required:** current release CI, Android Keystore behavior and migration on API 26–35, key invalidation, corrupted/truncated ciphertext, interrupted atomic writes, app reinstall/backup behavior, replay/rollback, two-client MLS tests, Doze/OEM background behavior and metadata privacy. CI compilation is not a cryptographic audit or physical-device test.
- **Release gates:** pin OpenMLS and all transitive dependencies in Cargo.lock; verify advisories/licenses; add Android ABI and device tests; review crypto/storage providers, AS/DS, crash-safe persistence, multi-device state, downgrade/replay and independent protocol implementation review.
- Product contract: [apps/luo-mail/PRODUCT_SPEC.md](../apps/luo-mail/PRODUCT_SPEC.md).
- Architecture decision: [LUO_MAIL_ARCHITECTURE.md](LUO_MAIL_ARCHITECTURE.md).
- Cryptographic library evaluation: [LUO_MAIL_CRYPTO_LIBRARY_EVALUATION.md](LUO_MAIL_CRYPTO_LIBRARY_EVALUATION.md).


### Luo Mail device identity — first implementation milestone

- Added `LuoDeviceIdentityStore` using an Android Keystore P-256 ECDSA signing key. The private key is generated by Android Keystore and is not exported to app storage.
- A stable device identifier is derived from the SHA-256 fingerprint of the DER-encoded public key (`luo1:<fingerprint>`). The public-key fingerprint is displayed in the Luo Mail service/details panel for future out-of-band verification.
- Added a bounded SHA256withECDSA challenge-signing primitive and a public-key verification helper. Added a versioned self-signed device identity record with deterministic binary canonicalization, a seven-day maximum lifetime, strict identity/public-key/signature bounds, public-key-derived ID validation, and overflow-safe freshness checks. This record proves key possession only; it is not account authentication or peer trust.
- The app queries Android Keystore's `KeyInfo.isInsideSecureHardware` and displays whether this key is hardware-backed, software-backed, or unknown. It does not assume hardware protection.
- This key is a per-installation device signing identity, not a Luo account root key and not an encryption/key-agreement key. Multi-device account enrollment, recovery, revocation, and a separate reviewed E2EE key agreement remain unimplemented.
- The new identity code and UI have not yet been validated on physical API 26–35 devices. Hardware-backed status is queried and displayed as hardware-backed, software-backed, or unknown; it is never assumed. Key invalidation/reinstall behavior and Android Keystore provider compatibility require tests before release.


### Luo Mail signed device identity record — implementation milestone

- Added `LuoSignedDeviceIdentityRecord`, a version-1 self-signed record binding the device ID, encoded public key, issue time and expiry time.
- Signature input uses a stable, length-prefixed binary encoding with a protocol domain separator; the signature itself is excluded from the signed payload.
- Verification checks the record version, lowercase hexadecimal ID shape, that the ID matches SHA-256(public key), bounded decoded key/signature sizes, ECDSA signature validity, expiry and a small future-clock tolerance.
- Record lifetime is capped at seven days. Time validation avoids overflow at extreme timestamp values.
- Added JVM tests for deterministic encoding, field binding, oversized identity rejection and time-validation edge cases.
- Important trust boundary: a self-signed record is not automatically trusted. It must be anchored by a separately verified fingerprint or authenticated account/device enrollment. The record format is not yet wired to a network exchange or a peer-verification UI.
- Latest implementation commit at time of this note: `67ec06cb6666b6fcfdb42857ec326fc293533704`. CI for that commit is queued; no build/test success is claimed yet.


### Luo Mail — account trust protocol design

- Added `docs/LUO_MAIL_ACCOUNT_TRUST_PROTOCOL.md` defining account-root identity, device enrollment certificates, trusted-device approval, user-controlled recovery, revocation, root rotation, transparency/checkpoint requirements and trust UI states.
- Linked the protocol from the Luo Mail architecture and product specification.
- **Design only:** no account-root key, enrollment/recovery/revocation implementation or network handshake is claimed. Cryptographic profile selection and independent review remain blockers.


### Luo Mail — account identifier primitive

- Added `LuoAccountIdentity` with domain-separated SHA-256 account-ID derivation, strict versioned ID validation and display fingerprint.
- Added JVM unit tests for determinism, changed-key separation, canonical ID shape and input bounds.
- This is only a deterministic helper; no account-root keypair generation, storage, enrollment, recovery or account authentication is implemented.

### Luo Mail — identity and challenge verification tests

- Added a deterministic versioned account-ID helper with strict format validation and display fingerprint; no account-root key lifecycle is implemented.
- Migrated signed device identity record Base64 handling to the standard JVM codec and required canonical encoded public keys/signatures.
- Added JVM-generated P-256 tests for valid signed device records and possession challenge responses, plus tampering, expiry, malformed encoding and alternate-padding rejection.
- These tests cover cryptographic primitives only; account enrollment, recovery, revocation, authenticated transport and E2EE remain unimplemented.

## Luo Paint — first drawing studio milestone

- Added a dedicated native drawing activity and icon-only launcher entry.
- Touch/stylus drag drawing on a white canvas with rounded strokes.
- Brush and eraser tools, adjustable brush width and opacity.
- Full 0–360° hue selection with saturation and value variation swatches.
- Multiple independently selectable layers with visibility toggles.
- Per-layer undo and redo.
- PNG export through Android's document picker at 1600 × 2200 pixels, scaling the current canvas drawing to the export dimensions.
- This is the first usable drawing foundation, not yet a complete professional digital-art suite. Pressure-sensitive brush dynamics, pencil/ink/airbrush presets, blend modes, selection/transforms, shapes, text, gradients, symmetry, reference images, animation, project files and stylus-button support remain future milestones.
- Export, drawing performance, stylus behavior and memory use still require emulator and physical-device testing across the API 26–35 support range.

## Luo Mail — ongoing server security work

- The witness service exposes separate public and internal routers; the internal evidence route is intentionally absent from the public router.
- Internal operator authentication is an injected boundary and the trusted-proxy adapter requires a single allowlisted identity with account-scoped authorization. The deployment must still enforce mTLS at a trusted edge and isolate the internal listener from direct public access.
- A PostgreSQL-backed principal rate limiter is implemented with fail-closed behavior; production must wire it into every service replica and provide concrete identity, trust-context, policy, signer and quorum-freshness providers.
- Added a real TCP listener route-isolation integration test for the public and internal endpoints. The latest CI run exposed Rust formatting differences before Clippy/tests could execute; the route-isolation test is not yet verified green.
- Cross-user messaging remains disabled. The existing native app still provides encrypted local drafts and device identity primitives only; production E2EE, account enrollment, peer discovery, authenticated transport and delivery acknowledgements remain release blockers.
