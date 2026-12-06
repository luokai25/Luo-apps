# Luo Engine Integration in Luo Apps

Luo Engine is developed in this repository but remains an independent Rust workspace under `engine/luo-engine`. Luo Browser will live under `apps/luo-browser` and consume the engine through a deliberately stable embedding API.

## Repository rules

- Keep all work on `main`, as requested for Luo Apps.
- Do not change the existing Android application module while establishing the engine.
- Keep Rust CI path-filtered so normal Android-only changes do not require Rust work.
- Do not add Rust binaries or Android NDK dependencies to the existing app until a real integration milestone requires them.
- Keep engine tests independent of Android UI tests.

## Integration sequence

1. Establish and test the Rust workspace.
2. Define a narrow engine host API.
3. Prototype a headless renderer/test harness.
4. Create the Android Luo Browser shell.
5. Integrate through JNI/UniFFI only after API and ABI needs are understood.
6. Keep the current Luo Apps application stable throughout.
