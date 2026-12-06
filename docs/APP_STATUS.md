# Luo Apps — Application Status

All development stays on `main`. Luo Apps is a collection of real applications inside one Android app—not a launcher that forwards every action to another app.

## Unified shell
- Dark silver Liquid Glass visual language
- Animated five-app orbital launcher
- Drag horizontally to rotate the app constellation
- Tapping an app opens its own full-screen workspace
- Shared app-switching dock lets users move between Gallery, Editor, Camera, Music and Settings

## Luo Gallery
- Native in-app media library
- Reads device photos and videos through MediaStore with Android-version-aware media permissions
- All / Photos / Videos filters
- Three-column thumbnail browser
- Full-screen image preview and in-app video playback
- Import media through Android's document picker
- "Use this in Luo Apps" returns the selected item to the shared workspace and makes it available to Luo Editor
- Handles Android 14 selected-media access and partial image/video permissions

## Luo Editor
- Native in-app image editing studio
- Original, monochrome and warm looks
- Exposure, contrast and saturation adjustments with live preview
- 90-degree rotation controls
- Center-crop presets: Original, 1:1, 4:5 and 16:9
- Undo/redo history and reset-all control
- High-quality JPEG export to Pictures/Luo Apps on modern Android
- Image decoding is downsampled to a 2048-pixel longest edge to limit memory use

## Luo Camera
- Dedicated CameraX capture interface with live viewfinder
- Photo mode with quality-priority still capture
- Video mode with quality-selected CameraX recording
- Video saves to Movies/Luo Apps; photos save to Pictures/Luo Apps
- Front/rear lens switching
- Photo flash Auto / On / Off
- Video torch control
- 0.6× / 1× / 2× / 4× zoom presets (subject to device camera capability)
- Tap-to-focus metering
- Exposure compensation
- Rule-of-thirds composition grid
- 3-second and 10-second photo timer
- Optional microphone permission for video; silent video remains available if microphone access is declined

## Luo Music
- Dedicated in-app listening interface
- Native MediaPlayer playback; does not hand selected tracks to another music app
- Import local audio through the document picker
- Play/pause, seek, elapsed/total time and 10-second skip controls
- Background playback, notification/lock-screen controls, playlists and audio effects remain future work

## Luo Settings
- Full-screen settings workspace
- Manual GitHub release check
- Update status feedback
- Consent-based update prompt with Update Luo Apps and No thanks
- App collection and privacy information

## Update safety
- Only published, non-draft, non-prerelease GitHub Releases are considered
- Download starts only after the user taps Update Luo Apps
- APK package ID and signing certificate are checked before handing off to Android
- GitHub's SHA-256 asset digest is verified when available
- Android's package installer performs the final installation with user approval
- Automatic signed releases are built from pushes to main; PRs build debug APKs only

## First-version verification still required on physical devices
1. Test camera photo and video capture, microphone permission and silent fallback, zoom, torch and tap-to-focus on the Poco X3 NFC
2. Test Gallery media access on Android 12, Android 13 and Android 14/15, including partial permissions and denied/retry flows
3. Verify Gallery-to-Editor handoff, crop exports, image rotations and adjustment quality
4. Test Music import, playback, seek, completion and activity lifecycle behavior
5. Test update discovery, user consent, APK download, signature verification and installation
6. Check memory usage with large photos, long videos and repeated app switching

## Next improvements after first-version validation
- Camera: manual focus/exposure refinements, capture history thumbnail, aspect ratio controls, stabilization capability checks
- Gallery: album grouping, sorting, multi-select, delete/share and richer video controls
- Editor: interactive crop framing, text, markup, additional color tools and export sizing
- Music: foreground playback service, notification controls, playlists, queue and audio effects
- Settings: appearance controls, storage overview, privacy-permission shortcuts and app preferences
