# Luo Engine — Standards, Compatibility and Security Gates

Status: Required engineering gates. Current product truth: Android System WebView remains the real-page renderer. Luo Engine is experimental and is not a production browser engine.

## Standards-first development

Implement one bounded standards slice at a time. Each feature identifies the relevant standard section, expected behavior, negative cases and tests.

- HTML: WHATWG HTML parsing and tree construction.
- CSS: CSS Syntax, Selectors, Cascade and property-specific layout specifications.
- JavaScript: a maintained runtime adapter; do not create a partial interpreter and present it as browser-compatible.
- DOM/Web APIs: explicit support matrix; unsupported APIs fail predictably.

## Test suites

- Curated Web Platform Tests subset for each implemented HTML/CSS/DOM feature.
- Test262 only after a JS runtime is selected and its license/runtime boundary is documented.
- Minimized regression fixtures for every parser/layout bug.
- Deterministic unit tests on every engine change.
- Fuzz tokenizer, parser, selector, style and layout boundaries with strict time/memory limits.
- Compare geometry and serialization with reference browsers only for the subset Luo Engine claims to support.

A small curated subset passing does not mean full WPT or web compatibility.

## Security boundary

Do not load arbitrary remote content in a privileged Android process while the engine lacks a strict origin model, URL parser, verified TLS/redirect policy, cookie/storage isolation, permission mediation, renderer/process isolation and typed IPC, quotas, CSP/sandbox behavior, crash containment and safe recovery.

Keep network loading disabled in the experimental engine until the security model is implemented and reviewed. Never bridge untrusted page content directly to privileged Android APIs.

## Third-party intake

Record upstream URL, exact commit/tag, license, modifications, transitive dependencies, advisories, reproducibility and removal strategy for every component. Keep imported source separate from original Luo code. Do not copy proprietary browser-engine code.

## Browser-host policy

The existing WebView host remains the user-facing renderer until the custom engine passes compatibility and security gates. Keep WebView settings restrictive; use AndroidX WebViewAssetLoader for local assets where a local origin is required. Disable file/content access and universal access from file URLs unless a narrowly reviewed feature requires them. Use SAF and a narrow typed bridge. Handle renderer process termination. Do not advertise custom-engine rendering or site isolation until implemented and tested.

## Milestones

1. HTML tree-construction subset with WPT fixtures.
2. CSS parser and computed-style conformance subset.
3. Layout geometry and paint tests against reference engines.
4. Runtime selection and Test262 harness.
5. Origin/URL/TLS/storage/permission security review.
6. Sandboxed renderer and typed IPC prototype.
7. Media pipeline and resource budgets.
8. Real-site compatibility matrix and independent security review.

Update the engine roadmap with test counts and unsupported behavior. Compilation alone never completes a milestone.
