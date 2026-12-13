# Luo Apps — Engineering Execution Playbook

Status: Active engineering standard. Scope: Android apps, Files/PDF/Converter, Luo Share, Luo Engine and Browser. This playbook does not change Luo Mail or add speculative product features.

## Delivery loop

1. Read the app status, owning specification, security docs and implementation.
2. Record the base commit, branch and owned paths.
3. Write a task contract: user-visible behavior, non-goals, API/device range, failure behavior, resource limits and acceptance tests.
4. Add a regression test that fails before implementing the fix.
5. Make the smallest coherent change behind the existing app boundary.
6. Run focused tests, full owning-module tests and the build.
7. Run security/static checks for parsers, file handling, network code and dependencies.
8. Review lifecycle, cancellation, memory, permissions, accessibility and compatibility.
9. Open/update a draft PR with exact evidence. A build is not physical-device validation.
10. Keep release publication separate; require explicit approval before merge or release.

## Task contract

Every task states: problem, expected behavior, non-goals, constraints, failure behavior, deterministic acceptance tests, manual device matrix, security/privacy boundary and cleanup behavior. A task without observable acceptance conditions is not ready.

## Branch and repository discipline

- Feature work uses focused branches and reviewable PRs; do not combine unrelated redesigns, protocol changes and dependency upgrades.
- Never reformat unrelated files or commit credentials, signing keys, user data or local machine paths.
- Pin toolchains and dependencies. Dependency updates require changelog, license and security review.
- Keep Android and Rust CI independently path-filtered where practical.
- Report PR, CI, merge and release state accurately. An opened PR is not a completed feature.

## Test pyramid

### Pure logic
JUnit tests for parsers, arithmetic, ranges, route planning, state machines, limits and filename safety. Use deterministic fixtures and injected clocks. Test minimum, maximum and maximum-plus-one boundaries. Fuzz untrusted parsers where practical.

### Android integration
Instrumentation for SAF, MediaStore, permissions, lifecycle, Keystore and platform APIs. Cover API 26 minimum, representative API 29/30, API 33/34 and current target 35/36 as applicable. Test permission denial, partial media access, process recreation and low storage.

### Physical devices
Use at least one lower-memory/older Android device and one current device for camera, media, performance, Bluetooth and OEM-sensitive behavior. Record model, OS, build SHA, exact steps and results. Emulator success is not a substitute for hardware validation.

## Performance measurement

Record cold/warm startup, first interactive frame, screen transitions, Gallery/Files scroll jank, media indexing, thumbnail decode, PDF open/render/export, conversion throughput, peak memory, temporary storage and battery/thermal impact.

Use Macrobenchmark for startup and journeys, Microbenchmark for isolated hot paths, and Perfetto/Android Studio traces for diagnosis. Add Baseline Profiles only for measured critical journeys and verify profile generation and installation in CI. Compare the same device/API/build configuration. Do not publish universal performance promises from one device.

## Review checklist

- Work is cancellable and lifecycle-aware.
- Streams and buffers are bounded; arithmetic is overflow-checked.
- Limits are enforced before expensive allocation.
- Temporary outputs remain private, are cleaned on every exit path and are never published partially.
- Originals are preserved; destinations are not silently overwritten.
- MIME types, extensions and filenames are treated as untrusted.
- Permissions are requested just-in-time and only when required.
- Errors are actionable without exposing paths, secrets or stack traces.
- Touch targets, semantics, TalkBack labels and reduced-motion settings are respected.
- Third-party licenses and notices are accurate.

## Agent-assisted work

Parallelize only independent modules or non-overlapping files. Each workstream declares owned paths and acceptance tests. A coordinator integrates changes, challenges assumptions and runs the full validation set. Required report: changed paths, decisions, tests and exact results, known gaps and diff summary.

## Release gates

Green PR CI; no unresolved blocking security findings; status/roadmap updated; hardware validation recorded where required; signing/version/release workflow checked separately; explicit user approval before merge or public APK release.
