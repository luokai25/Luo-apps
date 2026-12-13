# Approved App Expansion — Batch 01

This document records the user's approved scope for the next Luo Apps expansion. It is a product and engineering contract, not a claim that these features are implemented.

## Approved scope

Six new standalone launcher apps and one integrated Gallery capability are approved:

1. Luo Home — standalone smart-home control hub.
2. Luo 3D — standalone 3D workspace.
3. Luo Code — standalone mobile coding workspace.
4. Luo Academy — standalone learning platform.
5. Luo Maps — standalone maps and navigation experience.
6. Luo Calculator — standalone calculator.
7. Luo Video Editing — an integrated feature inside Luo Gallery, never a separate launcher app.

No other suggestions from the proposal batch are approved. In particular, do not add Luo Password, Luo Wallet or Luo Automate as part of this batch.

## Product contracts and implementation boundaries

### Luo Home

- Provide a unified dashboard for compatible smart-home devices, rooms, groups and scenes.
- Device support must be based on real protocols or integrations (for example, Matter where supported, and explicitly configured local hubs); do not display fake connected devices or pretend unsupported devices can be controlled.
- Include device discovery/onboarding, connection status, room assignment, controls appropriate to device capability, scenes, schedules and clear offline/error states.
- Keep credentials and local network details private. Ask before pairing, changing device state or creating automations.
- If no compatible integration is configured, show a useful setup/onboarding state rather than simulated controls.

### Luo 3D

- Provide a mobile-first 3D workspace with a viewport, orbit/pan/zoom camera controls, object selection, transform tools, hierarchy/scene outline, materials, lighting and project save/open.
- Establish supported import/export formats explicitly; never imply support for formats that are not implemented.
- Use adaptive quality and bounded asset sizes for low-memory phones. Long-running import/render operations must be cancellable and must not block the UI.
- Treat untrusted model files as input: validate file sizes, dimensions, archive paths and parser failures.

### Luo Code

- Provide a mobile coding workspace with project/file navigation, syntax-aware editing, search, tabs, undo/redo, save/recovery and clear encoding/line-ending behavior.
- Support language tooling only where a real parser, formatter, compiler or runtime is available. Clearly distinguish editing from execution.
- Any terminal or code execution must be opt-in, isolated, resource-bounded and never silently execute a project on open. Do not run arbitrary downloaded executables with Android app privileges.
- Integrate with Luo Files through Android document providers where practical, without bypassing storage permissions.

### Luo Academy

- Provide course catalog, lesson reader, structured modules, progress tracking, bookmarks, quizzes and offline access for downloaded course content.
- Persist progress locally and recover safely after process death.
- Distinguish bundled/demo lessons from user-imported or remotely sourced courses. Do not fabricate instructor credentials, certificates or completion claims.
- Support accessible typography, captions/transcripts when supplied, and low-bandwidth downloads with explicit storage controls.

### Luo Maps

- Provide interactive map browsing, search, saved places, route planning and turn-by-turn guidance only when a real routing/location source is integrated.
- Request location permission only when the user invokes a location-dependent feature; retain useful manual search and browsing without location access.
- Clearly identify map-data/provider attribution and licensing. Offline maps must be explicitly downloaded and managed by the user.
- Show uncertainty and unavailable states for GPS, routing, network and map tiles; do not invent ETAs or navigation instructions.

### Luo Calculator

- Provide a reliable standard calculator with decimal-safe arithmetic, operator precedence, parentheses, percentage semantics, sign toggle, backspace, clear and calculation history.
- Add scientific functions, constants, angle mode, unit conversion and graphing only as independently tested capabilities.
- Handle division by zero, overflow, invalid expressions and locale-specific decimal separators without crashing or silently changing a result.
- Support keyboard, screen readers, large touch targets and compact phone layouts.

### Luo Video Editing inside Luo Gallery

- Entry point belongs inside Gallery's video viewing/selection workflow; do not create a separate app icon or standalone Video Editing activity entry in the launcher.
- Initial editing workflow should prioritize trim/split, clip ordering, crop/rotate, mute/volume, basic transitions, text/title overlays and export with selectable resolution/quality where the device supports it.
- Preserve originals; export to a new media item and report success only after the output is finalized and readable.
- Use Android media APIs or a vetted, license-compatible media pipeline. Do not load full-resolution source videos into memory. Bound concurrency, temporary storage and export duration; support cancellation and cleanup.
- Clearly communicate unsupported codecs, resolution limits, low storage and export failures. Add deterministic tests for timeline math and export planning.

## Shared engineering requirements

- Integrate each standalone app into the icon-only Luo launcher, activity routing, manifest and AppLock entry path.
- Keep the Liquid Glass visual system, but use task-specific compact controls and responsive layouts rather than oversized button grids.
- Add loading, empty, permission-denied, offline, error and recovery states.
- Keep disk, decoding, rendering, network and database work off the main thread.
- Add pure JVM tests for deterministic business logic and Android instrumentation for permission, storage, lifecycle and platform integrations.
- Update README and APP_STATUS only when implementation status is accurate. Mark planned, in progress, implemented and device-verified separately.
- A successful CI build is not proof of physical-device behavior. Do not publish a release until the tested commit, CI result and signed release artifact are verified.

## Delivery order

Implement in reviewable milestones, not empty launcher shells:
1. Luo Calculator (self-contained logic and UI; establish the new-app integration pattern).
2. Luo Academy (offline data model and lesson/progress workflow).
3. Luo Home (integration architecture and a real compatible-device onboarding path).
4. Luo Code (editor, project persistence and explicit execution boundary).
5. Luo 3D (renderer/import pipeline and memory-safe scene workflow).
6. Luo Maps (provider, attribution, map display, search and routing).
7. Luo Video Editing inside Gallery (timeline model, preview and safe export).

The user approved all seven scope items above. The user explicitly selected Luo Code as the next active implementation priority and approved up to approximately 40 MB of additional app size for meaningful functionality; do not add dependencies merely to consume this allowance. The first Luo Code milestone is integrated, with CI and device verification pending. Do not ask for approval again for these items. After this batch is implemented and verified, propose the next ten new-app ideas and wait for approval before implementing them.
