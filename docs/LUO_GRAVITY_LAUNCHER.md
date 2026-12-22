# Luo Gravity — interactive launcher physics

Luo Gravity turns the launcher into a touch- and motion-controlled spatial field while preserving the icon-first home screen and all existing app routes.

## Controls

- Phone tilt: the rotation-vector sensor shifts the world in pitch and roll. A missing sensor is handled gracefully; touch controls remain available.
- One-finger drag: pulls the app field through space and magnetically attracts nearby icons toward the finger.
- Release / throw: the field keeps moving briefly with damped momentum, then settles.
- Horizontal throw: advances or reverses the four-app window through the installed app collection.
- Pinch: changes world scale within a safe range.
- Two-finger rotation: rotates the whole world and winds up a vortex force.
- One-finger circle: tracing a circle around the screen center winds up the app vortex; icons orbit with bounded amplitude.
- Press / long press: app tiles tilt toward the contact, spring back, open the app, or expose installed-module management.

## Motion and performance safeguards

- Rotation-vector sensor registration is lifecycle-bound and always unregistered on disposal.
- Sensor values are clamped and spring-smoothed before affecting the world.
- Pan, zoom, rotation, magnetic attraction, vortex strength, and icon offsets are bounded.
- Inertia is damped and time-limited; it cannot accelerate without input.
- The background uses a small Canvas field rather than a continuous 3D renderer.
- No network resources or external 3D engine are required.

## Tests

LuoGravityGestureTest covers angular wraparound, vortex bounds, zoom bounds, and inertial damping. LuoSpatialLauncherTest covers page navigation and wraparound. Android CI additionally validates Kotlin compilation and emulator instrumentation.
