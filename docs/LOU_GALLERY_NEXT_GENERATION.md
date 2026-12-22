# Luo Gallery — Next-Generation Product & Engineering Plan

**Status:** Active implementation plan  
**Target:** Native Android inside Luo Apps  
**Baseline:** Kotlin, Jetpack Compose, MediaStore, Coil, AndroidX Media3 already present in the app

## Product objective

Luo Gallery is a complete media library and a professional creative studio, not merely a photo grid and not a thin wrapper around another editor. Everyday gallery tasks must remain immediate and familiar; advanced editing must open into focused workspaces with progressive disclosure. The app must preserve original media unless the user explicitly replaces it, and editing projects must be recoverable after process death or device restart.

The product should exceed the breadth of mainstream mobile editors such as InShot by combining a capable photo pipeline, a genuine multi-track video timeline, compositing, asset management, and reliable media-library behavior. Feature parity is not claimed until each capability is implemented and tested on-device.

## Non-negotiable interaction principles

1. **Clean viewer:** no filename, album, date, resolution, dimensions, file size, or metadata displayed over or persistently beside the media. The viewer is image/video-first. The three-dot menu owns Details and secondary actions.
2. **Details live in the overflow menu:** Details opens a dedicated sheet/page containing file name, album/path, MIME type, size, dimensions, dates, duration, location only when available and permission-appropriate, camera/EXIF information, and provenance signals with clear uncertainty labels.
3. **No destructive surprise:** editing is non-destructive by default. Save Copy is the default. Replace Original is a separate, explicit action with platform permission handling and a recoverable backup strategy where feasible.
4. **Progressive disclosure:** ordinary users see a small set of contextual actions; advanced controls appear inside the relevant editor workspace.
5. **Gesture actions always have visible alternatives:** swipe, pinch, drag, long-press and double-tap must not be the only way to invoke important operations. Gestures must not conflict with Android back navigation, video controls, or accessibility services.
6. **Responsive performance:** thumbnail browsing must not decode full-resolution assets; editor previews use bounded working copies/proxies; full-resolution rendering happens only for export.
7. **Truthful capability availability:** device- and format-dependent features are disabled or explained when unsupported, never represented as working when they are not.

## Workstream A — Everyday Gallery and media library

### Library and navigation
- Unified All, Photos, Videos, Albums, Favourites, Screenshots, Downloads, Recently Added, and Recently Deleted destinations.
- Album overview with representative cover, item count, last-updated information, and empty states.
- Folder/album distinction: MediaStore buckets are not silently treated as user-created albums. User collections are persisted separately.
- Timeline grouping by day/month/year, fast date-jump affordance, and configurable newest/oldest/name/size/type sorting.
- Search across filename, album/collection, MIME category, date range, and indexed metadata. Content recognition is opt-in and local-first where possible.
- Grid density control, pinch-to-resize with hysteresis, and remembered per-destination preferences.
- Refresh on MediaStore changes and lifecycle return; handle scoped-storage and Android 14+ selected-photo access correctly.

### Standard media operations
- Open, share, copy, move, rename where provider supports it, duplicate, set as wallpaper/contact image where supported, add/remove favourite, archive, hide, delete, restore, and multi-select batch operations.
- SAF import/export for cloud/document providers; persist URI grants only when appropriate.
- Android 11+ MediaStore consent flows for delete/trash/write operations; never bypass platform authorization.
- Recently Deleted should use a documented app-managed trash model only for files Luo Gallery actually controls. External provider deletion semantics must be explicit; never claim recovery if the provider does not support it.
- Slideshow with interval, transition, shuffle, repeat, and screen-awake controls.
- External viewer/editor handoff, Android Sharesheet, and Media3-based playback for supported video formats.
- Optional cast/output integration only after a real supported route is implemented.

### Viewer
- Edge-to-edge immersive viewer with tap-to-toggle minimal controls, swipe navigation between adjacent items, pinch zoom, double-tap zoom, pan while zoomed, and orientation-aware layout.
- Video viewer with Media3 playback, scrubber, playback speed, audio/subtitle track selection when available, rotation, and reliable lifecycle pause/resume.
- Bottom thumbnail filmstrip is optional and dismissible; no metadata panel is permanently attached to the media.
- Three-dot overflow contains Details, Share, Edit, Open With, Favourite, Move/Copy, Set As, and Delete/Trash where applicable.
- Details sheet contains all descriptive and technical information, copyable values, and a clear unavailable/not-recorded state.
- Respect secure/hidden album state and app lock policy without leaking previews into recents or screenshots where secure mode is enabled.

## Workstream B — Professional Photo Studio

### Core editing model
- Immutable source asset reference plus a serializable edit recipe; adjustments are non-destructive.
- Preview renderer and export renderer share the same operation graph so preview/export do not drift.
- Undo/redo history with grouped slider gestures, named checkpoints, reset-per-tool, and autosaved drafts.
- Crop/straighten, rotate/flip, perspective correction, freeform and fixed aspect ratios, canvas size, and output dimensions.
- Exposure, brightness, contrast, highlights, shadows, whites, blacks, temperature, tint, vibrance, saturation, hue, curves, levels, HSL and split toning/color grading.
- Sharpen, clarity/texture, denoise, grain, vignette, blur, selective focus, lens correction where metadata supports it.
- Filter browser with intensity, favourites, before/after compare, user presets, importable LUTs, and exportable presets.
- Selective edits: brush masks, linear/radial gradients, subject/sky masks where a supported segmentation model is available; feather, invert and refine mask.
- Healing/clone/object removal with explicit quality and compute constraints; avoid claiming generative fill without an actual model/service.
- Text, typography, stickers, shapes, borders, frames, overlays, layers, opacity, blend modes, transforms, alignment and snapping.
- Collage/layout workspace with templates, freeform placement, spacing, background, ratios and high-resolution export.
- Portrait/face-aware tools must be opt-in, privacy-conscious and never silently upload media.
- RAW decode/edit/export only for verified formats and supported devices; preserve embedded originals and color profiles where possible.

### Photo editor UX
- Canvas dominates the screen. Tool categories live in a compact, horizontally navigable rail; selected tool controls appear contextually.
- Gestures: pinch zoom, two-finger pan, rotate only in explicit rotate mode, tap to compare, press-and-hold before/after, drag crop handles, and undo/redo shortcuts where hardware supports them.
- No giant permanent button wall. Use compact iconography with labels on selected/expanded tools and accessible descriptions.
- Export panel: format, dimensions, quality, metadata preservation/removal, color profile, destination, and Save Copy/Replace Original.

## Workstream C — Professional Video Studio

### Timeline foundation
- Separate editor activity/workspace with Media3 playback and a real editable timeline model.
- Multi-track timeline: video, overlay, text, audio/music, voiceover, captions and effect tracks. Track count is bounded by device memory/performance rather than an arbitrary UI promise.
- Clip model supports source in/out, timeline start, duration, speed map, transform, volume, crop, effects and transition references.
- Frame-accurate seeking using source timestamps; use proxy media for responsive scrubbing on large/high-resolution clips.
- Timeline zoom, horizontal scroll, track height, snapping, ripple/roll edits, split at playhead, trim handles, reorder, duplicate, mute/lock/hide, undo/redo.
- Project autosave, recovery journal, missing-media relink, and export queue with cancellation/retry.

### Editing tools
- Trim, split, merge, reorder, crop, rotate, flip, fit/fill, canvas aspect ratios, background canvas, picture-in-picture, overlays and compositing.
- Transitions with duration and curve controls; keyframe animation for position, scale, rotation, opacity, crop and supported effect parameters.
- Speed control, reverse, freeze frame, speed ramps and interpolation only where technically supported.
- Color correction and grading, LUT application, filters, vignette, blur and sharpen.
- Chroma key with color picker, tolerance, spill suppression and edge controls.
- Text/titles, animated typography, stickers, shapes, lower thirds and reusable motion presets.
- Audio: multiple tracks, waveform, trim, split, fade, volume automation, ducking, voiceover capture, audio extraction, supported effects and sync.
- Captions/subtitles: import SRT/VTT, edit cues, style captions, and optional on-device speech recognition when a suitable runtime is integrated.
- Export: MP4 and other supported containers, codec selection when available, resolution, FPS, bitrate, audio settings, estimated size, free-space check, background progress and failure diagnostics.

### Video architecture constraints
- Media3 is the playback foundation; it is not by itself a full NLE renderer. Evaluate a dedicated rendering pipeline (MediaCodec/MediaMuxer, OpenGL/Vulkan effects, or a vetted compatible library) before promising advanced compositing.
- Keep rendering operations modular and license-audited. Record third-party notices and licenses before adding codecs, filters, fonts, LUT packs or ML models.
- Avoid decoding all source clips into memory. Use streaming, bounded buffers, proxy generation, cache eviction and thermal/battery-aware quality tiers.
- Preserve original audio/video streams when no transform requires re-encoding; make export trade-offs visible.

## Workstream D — Advanced creative and assisted tools

- Subject/background segmentation, object selection, background replacement and sky selection only after a real model is integrated, tested, licensed and evaluated for on-device RAM/latency.
- Object cleanup/healing and upscale are separately scoped capabilities; do not market them as present before implementation.
- Motion tracking and object-following text/stickers; keyframe tracking corrections.
- Auto captions/transcription with language/model availability disclosed and on-device-first processing where feasible.
- Batch photo operations, batch resize/convert, watermark, rename and metadata workflows.
- Reusable templates, project presets, saved looks, downloadable asset packs and user-imported fonts/LUTs with license checks.
- Optional creative automation recipes, fully previewable and reversible.

## Workstream E — Storage, privacy, reliability and performance

- Media access uses MediaStore/SAF and Android permission APIs; do not request MANAGE_EXTERNAL_STORAGE for ordinary gallery behavior.
- Explicit support matrix for Android 8+ baseline (minSdk 26), Android 13+ granular media permissions, Android 14+ selected media access, and future platform changes.
- Do not persist sensitive EXIF GPS in logs, analytics or share metadata unless the user explicitly chooses to preserve it.
- Local-only by default; any cloud/AI processing requires explicit opt-in and clear destination disclosure.
- Thumbnail cache is size-bounded and keyed by URI + modification metadata; invalidate on media changes.
- Use coroutine dispatchers for I/O and CPU-heavy work; never perform metadata extraction or bitmap export on the main thread.
- Handle revoked URI grants, removed SD cards, read-only providers, duplicate names, low storage, unsupported codecs, corrupt media and process death.
- Add crash-safe project writes, atomic exports, cancellation and cleanup of partial output.
- Accessibility: TalkBack labels, touch targets, contrast, dynamic font scaling, reduced motion and keyboard support.

## Workstream F — Visual system and interaction design

- Signature Luo black/silver surfaces with restrained electric-blue wave accents and subtle liquid-glass depth.
- Media content remains the visual focus; avoid permanent chrome over photos/videos.
- Compact contextual controls, bottom sheets, floating tool rails and fluid transitions; no oversized button grids.
- Consistent spacing, shape, elevation, typography, selected/pressed/disabled/loading states and haptics.
- Tablet/foldable landscape layouts use adaptive panes; editor timeline gains width rather than scaling controls excessively.
- Respect system dark/light contrast and system bars; avoid animation that causes dropped frames during media playback.

## Parallel delivery plan and dependency order

### Track 1 — Library fundamentals
Audit and implement albums/collections, folder semantics, sorting/filtering, favourites, selection, batch operations, trash semantics, MediaStore observers, SAF and permissions.

### Track 2 — Viewer and details
Immersive viewer, swipe navigation, zoom/pan, Media3 playback, overflow menu, details sheet, lifecycle and secure-preview behavior. This track owns the clean-viewer rule.

### Track 3 — Photo pipeline
Serializable edit recipe, preview/export parity, history/autosave, crop/transform, core light/color controls, filters, text/layers, masks and export.

### Track 4 — Video NLE
Project schema, timeline interaction model, proxy manager, playback synchronization, clip operations, multi-track audio/video, keyframes/effects, renderer and export queue.

### Track 5 — QA/performance/accessibility
Unit tests, instrumentation tests, device matrix, permission matrix, performance profiling, memory pressure, corruption/recovery and TalkBack.

Tracks can proceed independently after interfaces/data contracts are agreed. Integration points: MediaRepository, GalleryEntry/MediaAsset identity, EditProjectStore, PhotoRenderGraph, VideoProjectStore, TimelineEngine, ExportCoordinator and PermissionCoordinator. Do not have parallel contributors edit the same Kotlin file simultaneously; isolate files/modules and integrate through reviewed commits.

## Acceptance gates

### Gallery release gate
- All device photos/videos visible under granted permissions and limited-access states explained accurately.
- Grid scroll remains smooth with large libraries; thumbnails load incrementally.
- Albums, filters, search, sorting, favourites, selection, share, import and delete flows work.
- Viewer contains no persistent media metadata. Details is reachable only from the three-dot menu and contains file name and metadata.
- Rotation, lifecycle, revoked permissions, provider errors and empty states are tested.

### Photo studio release gate
- Core operations are non-destructive and export at source resolution without exhausting memory.
- Preview and export match within defined tolerance.
- Undo/redo, autosave/recovery, Save Copy, format/quality options and error handling pass tests.
- Each advertised tool has real behavior and accessibility labels.

### Video studio release gate
- Timeline supports multiple independently editable tracks and reliable clip trim/split/reorder.
- Scrubbing and preview stay synchronized; project recovers after process death.
- Export reports real progress, validates free space, handles cancellation and produces playable output.
- Codec/resolution/FPS support is tested on representative physical devices.

### Whole-app release gate
- CI debug/release builds pass; unit and instrumentation tests pass where runners permit.
- No regressions to Camera, Files, Notes, Paint, Mail, launcher or update flow.
- Dependency and license audit is complete; no unsupported feature claims.
- APK is published only after successful CI and explicit release validation.

## First implementation slice

1. Remove all persistent media-identifying text and metadata panels from the viewer; keep Details in the three-dot menu.
2. Add filename and album to the Details sheet rather than the viewer chrome.
3. Preserve the existing MediaStore, permissions, favourites, share and delete flows.
4. Establish regression tests for date grouping, origin analysis, media permissions and viewer behavior where testable.
5. Deliver the library/viewer and editor as separate reviewed workstreams; do not block the gallery refresh on unimplemented AI features.


## Implementation log — 2026-12-14 (project persistence)

- Added a versioned, bounded `LuoGalleryVideoProject` snapshot format. It stores the primary source URI and in/out points, ordered additional source URIs and their in/out points, and an update timestamp. Source video bytes are not duplicated into project files.
- Added per-primary-source project files under app-private storage, SHA-256 keyed by source URI. Writes use a synced temporary file and backup rotation; loading can fall back to the backup after an interrupted replacement.
- Video Studio restores saved trim ranges and clip order when the source is reopened. Missing sources remain as ordered timeline placeholders with their original duration and trim metadata; users can relink each one in place, with replacement duration validation. Added and replacement media are accepted only when Android grants persistent read access, preventing projects from saving temporary-only URIs. Autosave preserves missing-source metadata, preview skips unavailable media, and export stays disabled until missing clips are relinked or removed. Clip source duration is now tracked separately from the editable trim range so OUT can be extended again after trimming; primary and newly added clip metadata are read on an IO dispatcher. The visible Back control and Android system Back now flush the latest snapshot on an IO dispatcher before the editor closes; a failed flush keeps the editor open and shows an error. Load/save operations are serialized, backup fallback repairs the primary snapshot, and disk-level tests cover round-trip plus recovery after current and backup corruption. If both snapshots are unrecoverable or the source duration changes, autosave pauses rather than overwriting the previous project.
- Added round-trip, invalid-range, unknown-version and oversized-input tests.
- URI restoration depends on Android's persisted read grants for imported clips; if the user revokes access or a provider removes the source, the app must request the file again. This snapshot format is local to the device and is not cloud sync or a portable project package.

### Remaining work
- Verify project persistence and timeline scrubber behavior on CI and physical devices.
- Implement a real independently editable multi-track timeline, including clip move/split/reorder controls wired to project persistence, preview and export.
- Implement independent audio track editing, captions/overlays and renderer-backed transitions end-to-end after validating device support.


### Video Project Library implementation
- Added version-2 project identity and editable project names while retaining version-1 snapshot decoding.
- Added project enumeration, rename, duplicate, delete, and project-ID-based resume. Duplicate projects share original media references but own independent edit snapshots.
- Added a native Project Library screen reachable from the Gallery toolbar, with Continue, Rename, Duplicate, and Delete actions. Deleting a project removes only its edit snapshot/backup; original media is untouched.
- Direct Edit video launches remain compatible and resume the latest project for that source.
- Added unit coverage for project library operations and legacy version-1 decoding.
- Added primary-source recovery from the library: unavailable sources trigger a document picker, persistent read access is required, and replacement duration must match before the project is updated.


## Implementation checkpoint — timeline interaction core

The current editor still presents and exports the primary video plus extra video clips as a sequential sequence. It does **not** yet claim independent music, overlays, captions, keyframes, or crossfades. The pure timeline model now has deterministic snap-to-anchor behavior, safe move/remove operations, locked-track protection, and in-place split operations that preserve adjacent timing and avoid generated clip-ID collisions. These operations are covered by unit tests. The editor now also exposes a project-time scrubber wired to its actual ExoPlayer playlist: it maps the concatenated trimmed source ranges to/from source timestamps, seeks across clip boundaries, and reports the current project position. Unit tests cover both directions of this mapping and end clamping. This is synchronized sequential preview seeking, not yet an independently editable multi-track timeline.

The app currently pins AndroidX Media3 **1.6.1**. Its `Composition` API can combine a video sequence with a separate background-audio sequence, but export has important constraints: compositions do not support audio/video crossfades, audio items participating in a composition must produce compatible 16-bit PCM with matching channel counts, and the output is limited to one video and one audio track. Independent audio is therefore the next end-to-end slice: persisted audio source/range/offset/level, synchronized preview, and composition export must be implemented together before exposing a music-track control.

References checked against Android's Media3 documentation: [Composition guide](https://developer.android.com/media/media3/transformer/composition), [Transformer API](https://developer.android.com/reference/androidx/media3/transformer/Transformer), and [EditedMediaItemSequence API](https://developer.android.com/reference/androidx/media3/transformer/EditedMediaItemSequence).


## Living Gallery delivery notes

The first integrated Liquid Vision workspace is available from the Gallery overflow menu.

Delivered in the current implementation:
- Adaptive year / month / day timeline grouping over the MediaStore library.
- Memory Universe overview with connected time clusters and album groups.
- On-device SHA-256 exact duplicate grouping, perceptual-hash near-duplicate pair counts, and low-edge-detail candidates. These are review signals, not automatic deletion decisions.
- Screenshot, document and meme filename/folder clues, plus AI-software / EXIF provenance markers when metadata exists. These are explicitly heuristic and never presented as proof.
- Studio entry points into the existing photo editor, video editor and Luo Paint.
- Private-media handoff to Luo Vault, which owns encrypted storage and recovery. Gallery does not maintain a second private-media store.
- Photo-editor Save Copy exports render a new JPEG without copying the source EXIF block; the original remains unchanged.

Known capability boundaries:
- Location and people graph nodes require a privacy-aware local index and are not fabricated when metadata or recognition is unavailable.
- Full curve/HSL/mask/layer editing, RAW development, perspective correction, healing, object removal and background replacement still require their dedicated rendering/model pipelines; existing editor and Luo Paint capabilities are linked rather than falsely represented as full parity.
- Password-protected secure sharing from Vault is a separate workflow and is not claimed by this Gallery delivery.


## Integrated follow-up — local memory graph, real recipes, advanced pixel edits and encrypted sharing

Implemented in the follow-up Gallery/Vault batch:

- GPS memory clusters are opt-in and read from available image EXIF locally. Coordinates are rounded to two decimal places for grouping and display; there is no reverse geocoding or location upload. Photos without GPS metadata remain unlocated.
- People nodes are user-authored labels attached to selected moments. Luo does not claim automatic face identification. Labels are kept in app-private local preferences and excluded from cloud backup and device transfer.
- Editing recipes serialize the actual editor state and can be reapplied to another selected photo. Recipes include HSL channel adjustments, tone-curve anchors, radial-mask settings and adjustment-layer values.
- Photo rendering now applies per-channel HSL hue/saturation/luminance, a master RGB tone curve, feathered radial exposure/saturation masks, and an ordered adjustment-layer stack with visibility and opacity. The preview and full-resolution Save Copy use the same adjustment pipeline.
- Luo Vault sharing uses a portable LUOSHR01 envelope: PBKDF2-HMAC-SHA256 (310,000 rounds) derives an AES-256 key; AES-GCM authenticates the format header and encrypts both filename metadata and file bytes. The passphrase is not included in the share. The recipient imports the encrypted file in Vault and must enter the passphrase. The share is authenticated before it is re-encrypted under the recipient device's Android Keystore Vault key.
- The prior one-tap plaintext share action has been replaced by encrypted sharing. Explicit decrypt/export remains a separate user-initiated operation.
- Temporary encrypted share files are kept in the app cache and scheduled for cleanup; failed imports remove partial plaintext and encrypted staging files.

Validation coverage added for GPS cluster rounding/range checks, HSL behavior, curve bounds, recipe round-tripping, encrypted share round-tripping, wrong-passphrase rejection and ciphertext tampering.

Remaining capability boundaries: RAW development is not a dedicated RAW pipeline; object removal/background replacement still require a tested on-device segmentation/inpainting model; perspective correction and brush-painted arbitrary masks are not included in this pass. The current mask is a feathered radial adjustment mask, not a freehand selection mask.


### Memory Universe event nodes

The Memory Universe now includes user-authored event labels in addition to date, GPS, album and people nodes. A photo can be assigned to a named event such as a birthday, graduation or trip; matching photos become a connected event node. Event names are normalized and stored locally in app-private preferences. No automatic event inference is claimed.
