# Luo Apps — Application Status

All work stays on the main branch. Luo Apps is a collection of seven dedicated Android app experiences inside one application.

## Luo Motion Launcher
- Opens on an icon-only, watch-inspired kinetic app field
- Drag horizontally to rotate the app constellation
- Drag vertically to change the field's viewing tilt
- Pinch to zoom the app field in and out
- Icons respond with depth, scale, soft ambient motion, spring feedback and haptics
- Safe drawing insets keep the icon field clear of system bars and display cutouts
- No visible title, captions, page indicators, search field or extra launcher controls
- Seven app icons: Gallery, Camera, Music, Notes, Files, Planner and Settings

## Luo Gallery + Photo Studio
- Reads device photos and videos through MediaStore after permission is granted
- All/Photos/Videos/Favourites filters, albums, search, date-grouped timeline and video duration labels
- Three-column thumbnail grid, full-screen image preview and in-app video playback
- Persistent favourites and newest/oldest/name sorting
- Multi-select mode with select-all, bulk sharing across photos/videos, and bulk add/remove from Favourites
- Android 14+ selected-media access support and refreshes permissions on return to foreground
- Import media through Android's document picker
- Photo Studio opens directly from an image inside Gallery; there is no standalone Editor app or launcher icon
- Integrated editing: Original/Mono/Warm looks, exposure, contrast, saturation, rotation, crop presets, draggable crop framing, undo/redo and JPEG export
- Edited photos are saved into Pictures/Luo Apps and returned to the Gallery view

## Luo Camera
- CameraX live viewfinder, photo and video capture
- Photos and videos saved into Luo Apps media folders
- Front/rear switching, flash/torch, tap-to-focus and device-supported zoom/exposure
- Timer and composition grid; switching capture modes cancels an active photo countdown; last-photo review

## Luo Music
- Device music library, search and document-picker import; imported document URIs are remembered across app launches
- Persistent favourites with All Music/Favourites filtering and star controls in the library and now-playing panel
- Native playback, seek, repeat-one and track navigation
- Playback completion reads the latest queue and repeat setting; local library refreshes when the app resumes
- Background service, notification/lock-screen controls and persistent queue remain planned

## Luo Notes
- Native offline-first notes database using SQLite; notes persist across app restarts without an account or network connection
- Fast search across titles, note content and tags
- Note and checklist modes, with tappable task completion, inline task editing, completed-task strike-through and live completion counts
- Editable folders with horizontal folder filters, folder-aware search, tags, colour labels, pinning, archive, trash, restore and permanent deletion
- SQLite schema migration preserves existing notes and assigns legacy notes to the Personal folder
- Automatic local saving while writing and manual save on leaving the editor
- Share notes through Android's share sheet
- Export individual notes and checklists as paginated PDF or editable Word (.docx) files through Android's document picker
- Future quality passes: richer formatting, attachments, reminders, widgets, encrypted backup/import and optional sync

## Luo Files
- Scoped Storage Access Framework folder access; users explicitly choose the root folder and grant read/write access
- Folder navigation, folder creation, import, search, name/recent/size sorting, multi-select, rename, delete, sharing and ZIP creation
- Opens files through Android's compatible apps; does not request broad all-files access

## Luo Planner
- Offline-first SQLite task storage
- Today, Upcoming, All and Done views; task completion, due dates, optional notes and priority levels
- Daily progress overview and local date selection
- Reminders, recurring tasks, calendar views and backup remain planned

## Luo Settings and updater
- Dedicated Settings activity with a scrollable small-screen layout and accurate five-app inventory
- Update prompt displays Luo Apps and release version, never raw GitHub URLs
- Download completion, checksum, package/version/signature validation and Android installer handoff
- Retains the verified APK until the installed package version is confirmed
- Preserves pending update state if the installer is canceled or cannot open, with a resume-install action

## Engineering direction
- Kotlin/Jetpack Compose remains the Android UI and platform-integration layer
- Rust is being evaluated for isolated performance-critical image/media processing, gated by benchmarks and a Kotlin fallback
- Cross-device layout, permissions, memory and hardware capability handling are explicit quality requirements
- See docs/ENGINEERING_ROADMAP.md for the Rust adoption gates and product-wide quality strategy

## Verification
Every main-branch push must pass the signed release build. Physical-device validation is still required for camera hardware, media permission states, photo editing/export and Android package installation.
