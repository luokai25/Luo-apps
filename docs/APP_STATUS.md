# Luo Apps — Application Status

All development stays on `main`. Luo Apps is a collection of real applications inside one Android app—not a launcher that forwards every action to another app.

## Unified shell
- Dark silver Liquid Glass visual language
- Animated five-app orbital launcher
- Drag horizontally to rotate the app constellation
- Tapping an app opens its own full-screen workspace
- Each workspace has its own header, controls, content area and return navigation

## Luo Gallery
- Native in-app gallery screen
- Reads device photos and videos through MediaStore with Android-version-aware media permissions
- All / Photos / Videos filters
- Three-column thumbnail browser
- Full-screen image/video-item preview
- Import individual media from the Android document picker
- Handles Android 14 selected-media access and partial image/video permissions

## Luo Editor
- Native in-app image editor
- Original, monochrome, and warm looks
- Exposure, contrast, and saturation adjustments with live preview
- 90-degree rotation controls
- Undo/redo history and reset-all control
- High-quality JPEG export to Pictures/Luo Apps on modern Android
- Image decoding is downsampled to a 2048-pixel longest edge to limit memory use

## Luo Camera
- Dedicated CameraX capture interface and live viewfinder
- Quality-priority still photo capture
- Front/rear lens switching
- Flash Auto / On / Off
- 0.6× / 1× / 2× / 4× zoom presets (subject to hardware support)
- Exposure compensation controls
- Rule-of-thirds composition grid
- 3-second and 10-second capture timer
- Saves photos into Pictures/Luo Apps on Android 10+

## Luo Music
- Dedicated in-app listening interface
- Native MediaPlayer playback; does not hand selected tracks to another music app
- Import local audio through the document picker
- Play/pause, seek, elapsed/total time, and 10-second skip controls
- Background playback, notification controls, playlist management and audio effects remain future work

## Luo Settings
- Full-screen settings workspace
- Manual GitHub release check
- Update status feedback
- Consent-based update prompt with Update Luo Apps and No thanks
- Privacy and app collection information

## Update safety
- Only published, non-draft, non-prerelease GitHub Releases are considered
- Download starts only after the user taps Update Luo Apps
- APK package ID and signing certificate are checked before handing off to Android
- GitHub's SHA-256 asset digest is verified when available
- Android's package installer performs the final installation with user approval
- Automatic signed releases are built from pushes to main; PRs build debug APKs only

## Remaining first-version hardening
1. Verify the current CameraX / Gallery / Music release build on CI and resolve every compile or packaging issue
2. Test camera lens, zoom, flash, exposure and save behavior on the Poco X3 NFC and other supported Android devices
3. Add gallery video playback, album grouping, sorting, and multi-select actions
4. Add editor crop, text, markup, and export quality controls
5. Add Music background playback service, notification/lock-screen controls, playlists, queue and audio effects
6. Add settings for appearance, storage, privacy permissions and app preferences
7. Run end-to-end checks for opening/closing every workspace, returning to the launcher, permission denial/retry, media import, save, and update installation
