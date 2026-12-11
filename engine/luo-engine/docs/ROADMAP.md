# Luo Engine + Luo Browser Roadmap

## Phase 0 — Foundation
- [x] Establish repository location inside Luo Apps.
- [x] Define independent engine/browser boundaries.
- [x] Create third-party source and license intake policy.
- [x] Add initial DOM/parser crate and tests.
- [x] Confirm Rust CI passes on GitHub.

## Phase 1 — HTML and DOM
- [x] Initial explicit-state HTML-like tokenizer (limited subset; not HTML Living Standard complete).
- [x] Limited fragment-parser recovery: implied paragraph/list/heading closures, closing a matching open ancestor with its descendants, and ignoring unmatched end tags; this remains a small subset, not HTML Living Standard tree construction.
- [ ] Standards-aligned tree construction, insertion modes, foster parenting, adoption-agency handling, foreign content and comprehensive error recovery.
- [x] Initial DOM node types, attributes, mutation, traversal (limited subset).
- [ ] Events and document lifecycle.
- [ ] Web Platform Tests harness.

## Phase 2 — CSS and layout
- [x] Initial CSS tokenizer crate with source ranges and focused tests (subset; not CSS Syntax Level 3 complete).
- [ ] Standards-complete CSS tokenization and escape handling.
- [x] Initial top-level qualified stylesheet-rule parser with source ordering and bounded block scanning (at-rules are skipped, not interpreted).
- [x] Initial bounded CSS declaration-list parser with malformed-declaration recovery and `!important` recognition (property-specific validation and stylesheet parsing remain pending).
- [x] Initial bounded selector parser and DOM matching for type/universal, ID, class, attribute existence/equality, selector lists, and descendant/child/sibling combinators (pseudo-classes, pseudo-elements, namespaces, attribute flags, and browser-complete selector semantics remain pending).
- [x] Initial author cascade with selector specificity, source order, `!important`, inline-style priority, and case-sensitive custom properties (origins/layers/animations remain pending).
- [x] First computed-style stage: inherited-property propagation, a bounded initial-value registry, CSS-wide `inherit`/`initial`/`unset`, and custom-property inheritance; bounded `var()` substitution with nested fallbacks and cyclic/missing-reference fallback handling is implemented; `revert`, full invalid-at-computed-value semantics, property validation, and property-specific computed values remain pending.
- [x] Initial length conversion for `px`, `em`, `rem`, `vw`, and `vh`, with finite-number checks and percentages kept unresolved until a property-specific percentage basis is available; the first layout pass resolves width and box-edge percentages, while height percentages remain auto without a definite containing height.
- [x] First block-flow layout tree and box model (block stacking, width/height, margins, padding, borders, display:none).
- [x] Initial approximate text wrapping and layout-tree construction with explicit parent computed-style callback; font metrics are provisional, not shaped text.
- [ ] Standards-complete inline formatting, margin collapsing, floats, positioning, tables, Flexbox, Grid.
- [ ] Font shaping and text measurement.
- [x] Initial layout geometry, box-sizing, percentage resolution, malformed viewport, and wrapping regression tests.
- [ ] Layout and paint regression tests against browser reference engines.

## Phase 3 — JavaScript and Web APIs
- [ ] Evaluate JS runtime candidates and license compatibility.
- [ ] Define runtime adapter and host bindings.
- [ ] DOM bindings, events, timers, fetch, promises.
- [ ] Test262 integration.

## Phase 4 — Networking and security
- [ ] URL parser and origin model.
- [ ] HTTP(S), TLS validation, redirects, cache, cookies.
- [ ] Typed IPC and process separation.
- [ ] Renderer sandbox and site isolation.
- [ ] CSP, permissions, quotas, crash recovery.

## Phase 5 — Rendering and media
- [ ] Display list, raster and compositor.
- [ ] GPU acceleration where supported.
- [ ] Image, font, audio and video pipelines.
- [ ] Memory, battery and performance budgets.

## Phase 6 — Luo Browser
- [x] Initial Android Luo Browser host shell using Android System WebView; this is a host prototype and does not embed Luo Engine yet.
- [x] Initial tabs, navigation, history, bookmarks and resumable downloads in the Android host.
- [ ] Replace/augment the platform WebView with the Luo Engine only after engine security, compatibility and embedding gates are met.
- [ ] Profiles, private mode, permissions and tracking protection.
- [ ] Accessibility, touch, keyboard and autofill.
- [ ] Windows and Linux host shells.

## Phase 7 — Compatibility and evolution
- [ ] Continuous WPT and Test262.
- [ ] Real-site compatibility matrix.
- [ ] Security review and fuzzing.
- [ ] Replace third-party components only when Luo alternatives demonstrate measurable correctness and performance.
