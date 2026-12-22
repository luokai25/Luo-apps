# Luo Living Liquid Universe Launcher

The launcher is a four-space navigation environment built around the existing native app routes and the animated black/silver liquid-glass backdrop.

## Spaces

- **Universe** — a central Luo Core surrounded by two responsive orbits. All seventeen built-in apps are visible together; horizontal swipes rotate the field. App names, page labels, headers and gesture instructions are intentionally absent from the primary field. Tapping an orb opens its existing native activity. Long-pressing an installed module opens its management actions.
- **Constellation** — groups experiences by Create, Work, Connect, System, and Installed.
- **Spaces** — filters the app collection into focused workspaces without duplicating app installations.
- **Core** — exposes Calm, Dynamic, and Extreme motion profiles and a route back into the Singularity interaction.

## Interaction model

- Horizontal swipe in Universe rotates the visible orbit.
- Horizontal swipe in the other spaces changes launcher space.
- Vertical swipe jumps between Universe and Core.
- Tap an orb to open its app; long-press an installed module to manage it.
- Tap the central core to trigger the Singularity pulse and rotate the orbit.
- The primary Universe remains icon-only. Swipe vertically to reach Core; horizontal swipes in the secondary spaces move between Constellation and Spaces.

## Motion and performance

The visual field uses lightweight Compose Canvas paths and bounded app-orb rendering. Universe renders all built-in app orbs in two responsive rings, while the other spaces use compact rows. Calm reduces motion amplitude and lengthens the wave cycle; Dynamic is the default; Extreme increases the wave cadence. The launcher does not require network access or upload user data.

## Validation

LuoLivingLauncherTest covers forward/reverse space navigation, wraparound, and invalid space counts. Android UI/device validation remains part of the Android CI workflow; gesture feel and frame pacing should also be checked on physical devices.
