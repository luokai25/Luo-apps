# Luo Apps — Future Technology and Quality Roadmap

## Product principle

Luo Apps should feel like a cohesive, future-facing mobile environment: quick to understand, comfortable with one hand, visually expressive without hiding core actions, and dependable across Android phone sizes, vendors and OS versions. Every app must remain a complete native experience rather than a decorative shell.

## Cross-device engineering baseline

- Respect safe drawing insets, display cutouts, gesture navigation and three-button navigation.
- Scale layouts from available window constraints rather than assuming one phone resolution or aspect ratio.
- Keep core actions reachable on compact screens and allow wider layouts to use additional space on tablets and foldables.
- Use lazy/paged loading for large media collections and avoid decoding full-resolution media just to draw thumbnails.
- Detect hardware capabilities before exposing camera controls; never promise HDR, stabilization, manual focus or a lens that the device does not provide.
- Handle permission denial, partial media access, process recreation, rotation and low-memory conditions as normal states.
- Prefer platform APIs and graceful fallbacks over vendor-specific assumptions.
- Measure cold start, interaction latency, memory use, battery use and media throughput on both low-end and high-end devices.

## Rust adoption strategy

Rust is a valid option for performance-critical components, but replacing Android's UI and platform integration with Rust would add complexity without a clear benefit. Keep Kotlin/Compose for Android screens, lifecycle, permissions, CameraX, MediaStore, notifications and package installation.

Introduce Rust only behind a small, testable Kotlin interface when profiling proves a real bottleneck. Best candidates:
1. Luo Gallery Photo Studio pixel-processing pipeline: filters, curves, color transforms and batch operations.
2. Media analysis helpers: hashing, metadata parsing or thumbnail preprocessing if profiling shows CPU pressure.
3. Future local indexing/search algorithms where predictable performance and memory safety matter.

Adoption gates:
- Establish a Kotlin baseline with representative images/media and repeatable benchmarks.
- Implement one isolated Rust prototype, initially the Photo Studio pixel pipeline.
- Compare output correctness, latency, peak memory, APK size, startup impact and battery use.
- Keep a Kotlin fallback and test parity across supported ABIs.
- Integrate Rust into release builds only if it produces a measurable net win and does not reduce device coverage or build reliability.

Do not add native binaries merely to claim Rust support. The goal is a faster, safer product—not a more complicated toolchain.

## Product-wide quality targets

### Luo Motion Launcher
- Keep the icon-only, gesture-first field discoverable and tappable as the suite grows.
- Add velocity-based inertial movement, deliberate snap/focus behavior and optional reduced motion.
- Validate touch targets and gesture behavior on compact phones, landscape phones, tablets and foldables.
- Preserve accessibility labels without adding visual clutter.

### Luo Gallery + Photo Studio
- Fast paged media indexing, albums, multi-select, share and safe delete/restore flows.
- Strong support for Android 13+ granular permissions and Android 14+ selected-media access.
- Smooth video playback, image detail information and resilient handling of cloud-backed document URIs.
- Non-destructive edit state, accurate crop geometry after rotation, markup/text and richer color controls.
- Export presets, quality/size controls and safe memory use for high-resolution photos.

### Luo Camera
- Capability-aware resolution, aspect ratio, zoom, exposure, focus, flash and stabilization controls.
- Reliable capture across front/rear cameras and vendor-specific CameraX implementations.
- Clear capture feedback, fast review, sharing and predictable save destinations.
- Validate pinch gestures, focus metering, torch rebinding, exposure range and recording finalization on real devices.

### Luo Music
- Background playback service, media notification, lock-screen controls, audio focus and headset actions.
- Persistent favourites, remembered imports, queue, playlists, album art and playback recovery after process recreation.
- Respect battery restrictions and audio focus changes.

### Luo Notes
- Rich text formatting and inline checklist controls.
- Attachments and drawing canvas.
- Reminders, widgets and calendar integration.
- Encrypted export/import backup and optional cross-device sync.

### Luo Files
- Safe copy/move between folders and conflict handling.
- Broader archive support such as RAR/7z only when a secure, maintained implementation is available.
- Storage usage analytics, true global recent/favourites, robust paging and local indexing for very large folders.
- Improve document previews without claiming desktop-app execution on Android.

### Luo Planner (Planner + Calendar)
- Calendar month/week/day views.
- Reliable reminders with reboot recovery and Android notification permission handling.
- Recurring tasks, habits, goals and subtasks.
- Export/import backup and optional cross-device sync.

### Luo Settings and updater
- Clear privacy/permission controls, storage overview, diagnostics and accessible preferences.
- Resumable, integrity-checked updates with clear version information and recovery from installer cancellation.
- Test biometric and password lock recovery and accessibility paths.

### Luo Recorder
- Add recording pause/resume, waveform navigation and trim/export workflows.
- Improve background recording controls and interruption recovery.
- Validate microphone permission denial, audio focus, headset changes, storage exhaustion and process lifecycle.

### Luo Network
- Capture reproducible crash traces and verify behavior across Android versions and OEM network stacks.
- Add optional per-network diagnostics where Android exposes them without requesting unnecessary permissions.
- Keep sampling lifecycle-aware and avoid implying that battery temperature is CPU temperature.
- Add historical usage graphs only with clear sampling windows and privacy-conscious local storage.

### Luo AI and shared Luo Translate
- Expand contextual, on-device actions without presenting Luo AI as a cloud LLM.
- Integrate Luo Translate into supported text, document, transcription and subtitle workflows instead of adding a separate app.
- Preserve app-lock checks and explicit consent before accessing or changing user content.

## Deferred scope

- Luo Scanner is deferred until its separate product direction is supplied.
- Luo Finance is not part of the current development scope.

## Verification policy

A successful signed APK build proves compilation and packaging only. It does not prove camera hardware behavior, media permissions, playback in the background, installer recovery or layout quality on every device. Keep CI builds mandatory and maintain a real-device matrix before declaring a feature fully validated.
