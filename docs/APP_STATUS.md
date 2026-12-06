# Luo Apps — Application Status

All work stays on the main branch. Luo Apps is a collection of five separate Android app experiences inside one application.

## Launcher
- Opens to five app icons only: Gallery, Editor, Camera, Music and Settings
- No title, captions, version label, cards or extra launcher controls
- Selecting an icon opens that app's full-screen activity directly
- Shared dark silver Liquid Glass visual language

## Luo Gallery
- Reads device photos and videos directly through MediaStore after permission is granted
- Queries the aggregate external media volume on Android 10+ so removable/external volumes are included
- All / Photos / Videos filters
- Album filters and search by file or album name
- Date-grouped timeline with Today / Yesterday / calendar-date sections
- Video duration displayed directly on video thumbnails
- Three-column thumbnail grid with video indicators
- Full-screen image preview and in-app video playback
- Refreshes the media index and permission state whenever the Gallery returns to the foreground
- Android 14+ selected-media access is supported; the library only shows media the user has granted access to
- Import media from the system document picker
- Can return a selected image to Luo Editor

## Luo Editor
- Dedicated in-app image editing studio
- Original, monochrome and warm looks
- Exposure, contrast and saturation adjustments
- 90-degree rotation controls
- Crop presets: Original, 1:1, 4:5 and 16:9
- Adjustable horizontal or vertical crop framing after choosing a ratio
- Undo/redo history and reset-all control
- High-quality JPEG export to Pictures/Luo Apps
- Image decoding is downsampled to a 2048-pixel longest edge to reduce memory pressure

## Luo Camera
- Dedicated CameraX live viewfinder
- Photo mode with quality-priority still capture
- Video mode with quality-selected CameraX recording
- Photos save to Pictures/Luo Apps; videos save to Movies/Luo Apps
- Last-captured photo thumbnail with instant full-screen review
- Front/rear camera switching
- Photo flash Auto / On / Off and video torch
- 0.6× / 1× / 2× / 4× zoom choices are limited to the actual camera's reported zoom range
- Tap-to-focus and focus metering
- Exposure compensation slider follows the device's supported EV range
- Rule-of-thirds composition grid
- 3-second and 10-second photo timer
- Optional microphone permission for video; silent video remains available when microphone access is declined

## Luo Music
- Dedicated local music library built from MediaStore audio on external volumes
- Requests audio-library access before reading device tracks
- Search by track, artist or album
- Native MediaPlayer playback
- Play/pause, seek, elapsed/total time, 10-second skip and repeat-one
- Import individual audio files through the document picker
- Background playback service, notification/lock-screen controls, persistent queue and playlists remain future work

## Luo Settings and updater
- Dedicated full-screen Settings activity
- Update prompt shows the product name Luo Apps and the available version number, not raw GitHub URLs
- Downloads only after the user chooses Update Luo Apps
- Selects the APK matching the release version and downloads into the FileProvider-shared cache/updates directory
- Uses a temporary .part file and validates the completed byte count
- Verifies GitHub's SHA-256 digest, or the release checksum sidecar when asset digest metadata is unavailable
- Verifies APK package ID, release version and signing certificate before installation
- If Android requires permission to install unknown apps, the downloaded APK path is persisted and installation resumes when the user returns
- Android's package installer performs the final installation with user approval
- Release builds are signed with the persistent key; workflow concurrency is serialized so new pushes do not cancel an active release build

## Physical-device validation still required
1. Verify the launcher shows only five icons and each opens its full app interface on the Poco X3 NFC
2. Test Gallery full and partial permission states, external storage volumes, albums, video playback and refresh
3. Verify Editor crop framing, rotation, adjustments, undo/redo and export quality
4. Test Camera photo/video, microphone denial fallback, flash, torch, supported zoom and EV limits
5. Test Music library indexing, playback, repeat, seek and media formats
6. Test the complete updater flow: release detection, download, checksum, signature, unknown-source permission, package installer and final installed version
7. Check memory use with large photos, long videos and repeated app switching

## Remaining product work
- Gallery: favourites, multi-select, share/delete actions, richer video controls and album artwork
- Editor: interactive crop overlay, text, markup, curves, selective edits and export sizing
- Camera: capture review thumbnail, aspect ratio controls, stabilization capability checks, manual focus and more device-specific controls
- Music: foreground playback service, notification/lock-screen controls, persistent queue, playlists, album art and audio effects
- Settings: appearance controls, storage overview, privacy-permission shortcuts and app preferences
