# Luo Apps — Application Status

All work stays on the main branch. Luo Apps is a collection of dedicated Android app experiences inside one application.

## Luo Motion Launcher
- Opens on an icon-only, watch-inspired kinetic app field
- Drag horizontally to rotate the app constellation
- Drag vertically to change the field's viewing tilt
- Pinch to zoom the app field in and out
- Icons respond with depth, scale, soft ambient motion and haptic feedback
- App positions are generated from the app collection rather than fixed row layouts; up to eight icons occupy each concentric orbit, allowing future collections to expand across multiple rings
- Safe drawing insets keep the icon field clear of status bars, navigation areas and display cutouts
- Pressing an app icon produces a spring-based compression/rebound response
- No visible title, captions, page indicators, search field or extra launcher controls
- Tapping an icon opens its dedicated full-screen app interface

## Luo Gallery
- Reads device photos and videos through MediaStore after permission is granted
- Aggregate external media volume query on Android 10+; all/Photos/Videos filters
- Album filters and search, date-grouped timeline and video duration labels
- Three-column thumbnail grid, full-screen image preview and in-app video playback
- Persistent favourites, favourites filter, and newest/oldest/name sorting
- Refreshes media index and permission state on return to foreground
- Android 14+ selected-media access support; visible items reflect granted access
- Document-picker import and image handoff to Luo Editor

## Luo Editor
- Dedicated image editing studio with Original, monochrome and warm looks
- Exposure, contrast and saturation adjustments
- Rotation, crop presets and adjustable crop framing
- Undo/redo and reset controls
- High-quality JPEG export to Pictures/Luo Apps
- Downsampled image decoding to reduce memory pressure

## Luo Camera
- CameraX live viewfinder, photo and video capture
- Photos and videos saved into Luo Apps media folders
- Front/rear switching, flash/torch, tap-to-focus and device-supported zoom/exposure
- Timer and composition grid; last-photo review

## Luo Music
- Device music library, search and document-picker import
- Native playback, seek, repeat-one and track navigation
- Playback completion now reads the latest queue and repeat setting; the local library refreshes when the app resumes
- Background service, notification/lock-screen controls and persistent queue remain planned

## Luo Settings and updater
- Dedicated Settings activity
- Update prompt displays Luo Apps and release version, never raw GitHub URLs
- Download completion, checksum, package/version/signature validation and Android installer handoff
- Retains the verified APK until the installed package version is confirmed
- Preserves pending update state if the installer is canceled or cannot open, with a resume-install action

## Next quality passes
- Launcher: dynamic app registry, multi-ring navigation for large collections, velocity-based inertial motion, focus magnification, accessibility semantics and reduced-motion support
- Gallery: favourites, multi-select, share/delete, richer video controls and robust permission recovery
- Editor: non-destructive edit model, interactive crop overlay, text/markup, curves and export sizing
- Camera: manual-control capability detection, aspect ratios, stabilization and capture settings
- Music: foreground playback service, notification/lock-screen controls, queue, playlists and album art
- Settings: storage overview, privacy shortcuts, preferences and resilient update recovery

## Engineering direction
- Kotlin/Jetpack Compose remains the Android UI and platform-integration layer
- Rust is being evaluated for isolated performance-critical image/media processing, gated by benchmarks and a Kotlin fallback
- Cross-device layout, permissions, memory and hardware capability handling are explicit quality requirements
- See docs/ENGINEERING_ROADMAP.md for the Rust adoption gates and product-wide quality strategy

## Verification
Every main-branch push must pass the signed release build. Physical-device validation is still required for camera hardware, media permission states and Android package installation.
