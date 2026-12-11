# Luo Engine Architecture

**Status:** Draft 0.1. Architecture is a target, not a claim of implemented capability.

## Product boundary

Luo Engine is a reusable web-platform runtime. Luo Browser is the Android-first host experience inside the Luo Apps Android application (`app/src/main/java/com/luo/apps/BrowserActivity.kt`). It currently delegates web content execution to Android System WebView; it does not yet embed Luo Engine. Browser chrome, tabs, bookmarks, downloads UI, profiles, and settings belong to the browser. Parsing, DOM, CSS, script execution, networking contracts, rendering, and web security belong to the engine.

## Target process model

- **Browser process:** navigation policy, profile/session ownership, permissions, host API, lifecycle.
- **Renderer process:** isolated site execution context; markup parsing, style/layout, script, paint.
- **Network service:** HTTP(S), certificate validation, redirects, cache and resource loading outside renderer privilege.
- **GPU/compositor process:** isolated graphics work where platform support justifies it.
- **Utility processes:** media decoding and other crash-prone subsystems.

IPC must be typed, versioned, bounded, and validated. A renderer must not receive ambient filesystem or unrestricted operating-system privileges.

## Subsystem boundaries

1. Platform abstraction: Android, Windows, Linux.
2. Core: lifecycle, task scheduling, memory accounting, diagnostics.
3. Networking: URL, HTTP, TLS, fetch, cache, cookies, proxy.
4. HTML: decoding, tokenizer, tree construction, DOM.
5. CSS: tokenizer, parser, cascade, computed values, layout.
6. JavaScript adapter: replaceable interface to a selected JS runtime.
7. Rendering: display list, raster, compositor, GPU integration.
8. Web APIs: events, timers, storage, workers, messaging, media.
9. Security: origin model, site isolation, sandbox, CSP, permissions.
10. Embedding API: stable host interface for Luo Browser and future Luo products.

## Engineering constraints

- No unsafe Rust without a reviewed, documented boundary.
- Avoid global mutable state; make ownership and lifecycle explicit.
- Use capability-oriented APIs; give subsystems only the resources they need.
- Pin imported components to immutable revisions and record per-component SPDX license, notices, modifications, and redistribution obligations.
- Never claim standards compliance based on the current fragment parser.
- Do not enable production browsing of untrusted pages before origin isolation, sandboxing, certificate validation, network policy, and resource limits exist.

## First implementation sequence

1. Limited fragment parser and document tree (present).
2. Explicit-state HTML tokenizer.
3. Standards-aligned HTML tree construction and DOM mutation/events.
4. CSS tokenizer/parser/cascade.
5. Layout and paint pipeline.
6. JavaScript runtime selection and adapter.
7. Networking, process isolation, sandbox, and host embedding.
