# Luo Motion — Shared Interaction System

## Product intent

Luo Motion is the shared interaction language for Luo Apps. It reduces visible controls without hiding capability. Each app keeps its own task-specific layout, but gestures use consistent semantics and retain visible, accessible alternatives.

## First implementation milestone

The first reusable Compose implementation lives in:

- `app/src/main/java/com/luo/apps/LuoMotion.kt`

It provides a small gesture API for:

- Directional swipes.
- Long press.
- Tap and double tap.
- Pinch scale changes.
- Circular gestures around the gesture surface's center.

The recognizer keeps the latest callbacks without restarting pointer input on every recomposition. Circular gestures require a stable radius and a minimum angular travel; a straight drag should remain a swipe.

## Luo Camera mapping

The Camera preview is the first adopter:

| Gesture | Action |
|---|---|
| Tap | Meter focus at the tapped point |
| Double tap | Reset zoom to 1× |
| Pinch | Adjust zoom within CameraX-reported limits |
| Swipe up | Reveal advanced camera controls |
| Swipe down | Dismiss advanced camera controls |
| Swipe left | Switch to the front camera when available |
| Swipe right | Switch to the rear camera when available |
| Long press | Reveal advanced camera controls |
| Circular clockwise | Increase zoom |
| Circular counter-clockwise | Decrease zoom |

Existing CameraX capture, video recording, flash, OEM extensions, exposure, private capture and save/review paths remain in place. Camera switching remains disabled while recording. Unsupported lens changes continue through the existing capability-aware camera binding and fallback path.

## Interaction and safety rules

1. Gestures must not trigger destructive actions without explicit confirmation.
2. Every important gesture action needs a visible alternative and an accessibility path.
3. Gestures should only be attached to deliberate surfaces; avoid intercepting normal scrolling, text selection or system navigation.
4. Pinch and zoom must always use hardware-reported CameraX bounds.
5. A gesture must not bypass app lock, permission checks or recording safeguards.
6. Provide reduced-motion behavior and avoid decorative animations that delay task completion.
7. Use haptics only as brief confirmation, never as the only feedback.
8. Validate touch behavior with TalkBack, large font/display scaling, RTL, landscape and compact devices.

## Reusable adoption plan

1. Camera: prove the gesture vocabulary on a large preview surface.
2. Gallery: swipe for contextual media actions, long press for selection, pinch for grid density.
3. Files: swipe for contextual file actions, long press for multi-select, pinch for presentation density.
4. Notes: swipe for formatting/context actions and long press for advanced editing.
5. Music: swipe for track actions and use a bounded radial/circular control for playback.
6. Browser: swipe for tab/navigation actions and long press for page actions.

Each adopter must define app-specific mappings and avoid assigning the same gesture to conflicting actions on the same surface.

## Verification

- JVM tests cover angle normalization and circular-gesture classification.
- Android build and unit-test CI must pass before release.
- Physical-device verification remains required for preview touch routing, camera focus, pinch zoom, lens switching, recording lockout and gestures on devices with different aspect ratios.
