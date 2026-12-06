# Luo Apps — Application Status

All work is kept on `main`.

## Launcher
- Dark silver Liquid Glass visual language
- Animated five-app orbital layout
- Drag horizontally to rotate the icon constellation
- Tap an orb to open its app panel

## First five apps

### Luo Gallery
- Pick images and videos from Android's document picker
- Preview selected media in the app panel
- Open the selected item using the matching Android viewer

### Luo Editor
- Native in-app image editor
- Original, monochrome, and warm looks
- Exposure, contrast, and saturation sliders with live preview
- 90-degree rotation controls
- Undo/redo history and reset-all control
- High-quality JPEG export
- Image decoding is downsampled to a 2048-pixel longest edge to limit memory use

### Luo Camera
- Uses Android's camera capture contract
- Android 10+ saves directly to Pictures/Luo Apps through MediaStore
- Older Android versions use app-specific Pictures storage

### Luo Music
- Select audio files and hand them to the Android audio player
- A native in-app library, queue, equalizer, and playback engine remain planned

### Luo Settings
- Manual GitHub release check
- Update status feedback
- Consent-based update prompt with Update Luo Apps and No thanks

## Update safety
- Only published, non-draft, non-prerelease GitHub Releases are considered
- Download starts only after the user taps Update Luo Apps
- APK package ID and signing certificate are checked before handing off to Android
- GitHub's SHA-256 asset digest is verified when available
- Android's package installer performs the final installation with user approval

## Next development targets
1. Automatic signed GitHub Releases on every main-branch push; pull requests build debug APKs only. Release publication requires the one-time persistent signing secrets documented in README.md
2. Upgrade Gallery to a native album/timeline browser with thumbnails and video playback
3. Expand Editor with crop, precision adjustments, richer looks, and export quality controls
4. Build Luo Camera's own capture UI, zoom, timer, flash, and front/rear camera controls
5. Build a native Luo Music player with library scanning, queue, background playback, and notifications
6. Add settings for theme, privacy, storage, and update preferences
7. Add modular app registration so future Luo apps can be installed or enabled independently
