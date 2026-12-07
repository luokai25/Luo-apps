# Luo Engine Security Model

Status: mandatory design requirements; implementation is incomplete. This document is not a claim that Luo Engine or Luo Browser is currently safe for arbitrary untrusted websites.

## Security baseline

Luo Engine must treat every remote document, script, stylesheet, image, font, media stream, archive, download, and IPC message as hostile input. A parser bug must not automatically become access to browser UI, local files, credentials, other origins, or the operating system.

### 1. Memory safety and native boundaries
- Prefer safe Rust for parsers, DOM, CSS, URL handling, policy, and IPC.
- Keep `unsafe` forbidden by default. Any future exception requires a narrowly scoped module, written safety invariants, independent review, and dedicated tests.
- Do not expose raw pointers or borrowed engine internals across FFI or process boundaries.
- Validate all lengths, indices, offsets, integer conversions, allocation sizes, recursion depth, and arithmetic before use.
- Use checked arithmetic for attacker-controlled sizes; impose explicit limits on input size, nesting, token count, node count, decoded media size, and execution time.
- Clear or initialize buffers before exposing them; never return uninitialized or stale memory.

### 2. Process and privilege separation
- Browser UI / privileged broker and web-content renderer must be separate trust domains.
- Renderers receive no ambient filesystem, credential-store, device, or unrestricted network authority.
- Use OS-enforced sandboxing on each platform, least-privilege identities, and deny-by-default system calls where supported.
- Use typed, versioned IPC messages with strict schema validation, message-size limits, sender identity checks, and capability-scoped requests.
- A compromised renderer must not be able to disable its sandbox, grant permissions, or command another origin's renderer.
- Isolate sites/origins and privileged browser surfaces; never render remote content in a privileged UI origin.

### 3. Web security boundaries
- Implement a standards-tested URL parser and canonicalization before network access or origin comparison.
- Enforce the same-origin policy across documents, frames, workers, storage, caches, service workers, and navigation.
- Model opaque origins explicitly. Do not use string-prefix or hostname-suffix checks as origin authorization.
- Revalidate policy after redirects and on every resource fetch; block unsafe scheme transitions and ambiguous URL forms.
- Enforce TLS certificate and hostname validation; no silent downgrade, invalid-certificate bypass, or insecure fallback.
- Implement CSP, mixed-content rules, CORS, CORP/COEP/COOP where applicable, and secure cookie attributes before claiming compatibility.
- Permissions are per-origin, user-mediated, revocable, and deny by default.

### 4. High-risk subsystems
- JavaScript JIT and WebAssembly: start with JIT disabled unless a vetted runtime and hardening strategy are approved; test bounds checks, type guards, deoptimization, GC interactions, and executable-memory policy.
- GPU, WebGPU, WebGL, image, font, audio, video, and WebRTC decoders: isolate behind restricted processes; validate dimensions, strides, formats, offsets, and resource quotas.
- Downloads and archives: prevent path traversal, symlink escapes, decompression bombs, MIME confusion, and automatic execution.
- Storage: enforce origin partitioning, quota limits, private-mode separation, and deletion semantics.
- Android integration: use explicit exported-component policy, immutable/update-safe intents where appropriate, scoped storage, and strict WebView/bridge separation if any platform WebView is ever used.

### 5. Resource-exhaustion resistance
- Every parser and decoder needs bounded work and memory.
- Bound nesting, token count, CSS selector complexity, DOM size, layout iterations, script execution, timers, network concurrency, redirects, decompression ratio, and per-origin storage. The initial layout tree caps node count at 100,000 and depth at 512; viewport and computed geometry must be finite.
- Cancellation must propagate through parsing, fetch, decode, layout, and script tasks.
- Renderer crashes or timeouts must be recoverable without taking down browser UI or other isolated sites.

## Security lessons from 2026 advisories

The following vulnerability classes appeared in public browser security advisories during 2026 and are treated as mandatory regression categories, not as a complete vulnerability inventory:
- Use-after-free and other memory-lifetime errors in DOM, GC, WebRTC, media, and widget code.
- Out-of-bounds access, integer overflow, and incorrect boundary conditions in parsers, codecs, graphics, and networking.
- Same-origin policy bypasses and origin confusion in navigation, HTTP, cookies, and networking.
- Renderer / sandbox escapes and privilege escalation through DOM, navigation, graphics, workers, and process boundaries.
- JIT and WebAssembly miscompilation or incorrect assumptions.
- Uninitialized-memory disclosure in storage, media, and graphics.
- Android UI spoofing and privilege-boundary mistakes.

Each newly disclosed browser CVE must be triaged against Luo components, dependencies, platform code, and design assumptions. Record affected component, exposure, mitigation, regression test, and upstream fix status. Do not copy exploit code or assume a CVE is irrelevant because it affects another engine.

## Required engineering gates

A subsystem handling untrusted input is not production-ready until it has:
1. A written threat model and explicit trust boundary.
2. Unit, property, negative, and malformed-input tests.
3. Coverage-guided fuzz targets for parsers and decoders.
4. Resource limits and cancellation tests.
5. A review of memory safety, origin boundaries, and privilege transitions.
6. Dependency and license review, pinned versions, and a software bill of materials.
7. A regression test for every confirmed security bug.

## Vulnerability intake and response
- Monitor vendor advisories for Chromium, Firefox, WebKit, Servo, Android, Rust, and all adopted dependencies.
- Monitor CVE/NVD and CISA KEV for vulnerabilities affecting shipped components.
- Triage critical/high issues immediately; block releases containing known exploitable vulnerabilities in reachable code.
- Patch or disable affected functionality until a fix is verified.
- Publish security fixes with a regression test and update the third-party component inventory.
- Never promise that a browser is "unhackable" or "fully secure".

## Current release restriction

Until process isolation, sandboxing, URL/origin enforcement, TLS validation, permissions, and resource quotas are implemented and tested, Luo Engine is experimental. Do not expose it as a general-purpose browser for arbitrary websites or use it for passwords, payments, or sensitive accounts.

## 2026 advisory references reviewed on 2026-12-07

These vendor advisories demonstrate why the regression categories above are release requirements. They are examples, not an exhaustive CVE list:

- [Mozilla Firefox 160 security advisory (2026-11-10)](https://www.mozilla.org/en-US/security/advisories/mfsa2026-125/) — graphics boundary errors, navigation privilege issues, and sandbox escapes.
- [Mozilla Firefox 157 security advisory (2026-09-29)](https://www.mozilla.org/en-US/security/advisories/mfsa2026-97/) — media boundary conditions, use-after-free, sandbox escape, and uninitialized storage memory.
- [Mozilla Firefox 153 security advisory (2026-07-21)](https://www.mozilla.org/en-US/security/advisories/mfsa2026-68/) — same-origin policy bypass, sandbox escapes, use-after-free, and WebAssembly JIT miscompilation.
- [Chrome 157 stable security update (2026-11-09)](https://chromereleases.googleblog.com/2026/11/stable-channel-update-for-desktop_018223192.html) — WebGL/GPU bounds and initialization errors, V8 type confusion, and use-after-free in XML.
- [Chrome 155 stable security update (2026-10-15)](https://chromereleases.googleblog.com/2026/10/stable-channel-update-for-desktop_01886704284.html) — use-after-free and memory corruption in prerendering, DOM, V8, SVG, compositing, and workers.

The engineering response is to harden whole vulnerability classes, not to blacklist only these CVE identifiers.
