# Luo Spatial Liquid-Chrome Launcher

The home screen is an icon-first spatial field. It no longer uses orbiting dots as the primary app controls.

## Visual system

- Individual app controls are sculpted 3D tiles with a dark extruded sidewall, beveled chrome rim, reflective top edge, inner glass well, and raised glyph.
- Tile silhouettes alternate between rounded-square, circular, clipped-corner, and asymmetric rounded forms so app icons are not interchangeable generic circles.
- The palette stays black, silver, graphite, and restrained ice-blue. A subtle liquid-wave field and sparse chrome glints create depth behind the controls.
- The compact Luo Core mark sits above the app field. The home field itself remains icon-only.

## Touch and movement

- Touching an icon tracks the contact point and tilts the tile in 3D perspective toward the finger.
- Pressing lifts the tile with a spring response; releasing returns its tilt and depth smoothly.
- Each tile has independent slow float and chrome-shimmer motion with bounded amplitude.
- A horizontal flick advances or reverses the four-icon window through the installed apps.
- A vertical flick triggers a restrained field pulse. The launcher uses haptics for navigation and activation.
- Installed modules retain their custom icons, open behavior, and long-press uninstall management.

## Layout and performance

- A responsive four-column field keeps the app collection legible on phone-sized screens and scrolls when additional modules exceed the available height.
- The background uses a small number of Canvas paths and bounded particle glints. No network access, remote assets, or continuous high-cost 3D renderer is required.
- Every built-in app still opens its existing native activity; app-lock routing remains in MainActivity.

## Validation

- LuoSpatialLauncherTest validates swipe rotation, wraparound, empty app collections, and one-item collections.
- Android CI validates Kotlin compilation, unit tests, and the existing API 31/API 35 instrumentation suites.
- Physical-device validation should still check touch tracking, perceived depth, and frame pacing on the target Poco-class hardware.
