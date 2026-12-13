# Luo Core — Shared Platform Foundations

Status: Architecture contract for incremental implementation. Scope: reusable native foundations for existing Luo Apps. This document does not add a launcher app, cloud backend, general AI layer, new motion product or Luo Mail changes.

## Design rule

A shared component is justified only when at least two existing app flows need the same behavior and the abstraction removes duplicated policy without hiding Android lifecycle or permissions. Product-specific UI and workflows stay in their owning app.

Kotlin remains the Android application language and Compose remains the UI layer. Rust is introduced only after profiling proves a meaningful benefit and a Kotlin fallback exists.

## Foundation boundaries

### Storage and document access
- SAF and document-picker access remains URI-based; never assume provider URIs map to filesystem paths.
- Shared helpers may provide bounded stream copying, cancellation, digest calculation, safe display names and private staging.
- The calling feature owns consent, destination selection and publication.
- Never silently overwrite a destination or delete a user-owned source.

### Document and media processing
- Keep PDF operations, image conversion and scanner processing behind narrow operation interfaces.
- Each operation declares supported input/output MIME types, resource limits, lossiness and metadata behavior.
- Decode images at target dimensions for previews; avoid full-resolution bitmap allocation for thumbnails.
- Process large documents one page at a time.

### Lifecycle and diagnostics
- Long-running work exposes progress, cancellation and a recoverable terminal state.
- Do not retain Activity references in long-lived work.
- Use foreground services only where Android policy requires and the user can understand the ongoing task.
- Never log document contents, file paths, invitation secrets, tokens, personal media metadata or cryptographic material.

## Extraction criteria

Do not create a Gradle module merely to reorganize files. Extract only when two production call sites exist, the API is stable and UI-independent, deterministic tests exist, resource ownership is explicit, and extraction reduces coupling. Until then, use package-level boundaries and internal APIs in the existing app module.

## Compatibility

Minimum Android API remains 26. Respect granular media permissions, Android 14 selected-media access, scoped storage and SAF. Avoid all-files access for ordinary user-selected operations. Treat process death, permission revocation, provider failure, low storage and unsupported codecs as normal states.

## Delivery sequence

1. Inventory duplicate behavior and tests.
2. Harden existing stream and temporary-file helpers.
3. Define typed operation results and cancellation.
4. Migrate one existing Files/PDF workflow at a time.
5. Measure startup, memory and throughput before/after.
6. Extract a Gradle module only after the API and dependency graph stabilize.

This foundation does not authorize broad rewrites or speculative user-facing products. Existing app behavior remains the source of truth until each migration passes tests.
