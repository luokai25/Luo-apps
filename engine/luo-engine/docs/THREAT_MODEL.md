# Luo Engine Threat Model

## Assets
- Browser UI integrity and user consent.
- User credentials, cookies, browsing history, downloads, and local files.
- Origin-partitioned DOM, script state, caches, and storage.
- OS account, device resources, and other applications.
- Integrity of engine updates and third-party dependencies.

## Adversaries and untrusted inputs
- Malicious websites and scripts.
- Compromised or malicious third-party resources and redirects.
- Malformed HTML, CSS, fonts, images, media, WebAssembly, and network responses.
- A compromised renderer or decoder.
- Malicious extensions, downloaded files, and dependency updates.
- Local network attackers and hostile captive portals.

## Primary attack paths
1. Crafted content exploits a parser, layout, script, codec, GPU, or font bug.
2. Origin confusion exposes data across tabs, frames, workers, or storage partitions.
3. Renderer compromise reaches browser UI, filesystem, credentials, or OS via excessive privileges or IPC.
4. Redirect, URL parsing, DNS, or TLS errors route privileged requests to attacker-controlled endpoints.
5. Resource exhaustion freezes the browser or exhausts memory, storage, CPU, or battery.
6. Update or dependency compromise injects malicious code into trusted builds.

## Security invariants
- Untrusted content never executes with browser-UI or OS privileges.
- Every cross-origin read/write is authorized by a standards-based policy decision.
- No network request bypasses URL policy, redirect policy, or TLS verification.
- Every privileged operation requires a narrowly scoped capability and user-consent policy.
- Every untrusted-input pipeline has bounded memory, bounded work, and cancellation.
- Renderer failure does not expose other sites' data or crash the privileged browser process.
- Build artifacts are traceable to pinned source and reviewed dependencies.

## Out of scope for the current prototype
The current tokenizer and DOM subset are not a secure browser boundary and have not been audited for hostile production traffic. A small parser test suite is not a substitute for fuzzing, standards conformance, sandboxing, or security review.
