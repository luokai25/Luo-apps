# Luo Engine + Luo Browser Roadmap

## Phase 0 — Foundation
- [x] Establish repository location inside Luo Apps.
- [x] Define independent engine/browser boundaries.
- [x] Create third-party source and license intake policy.
- [x] Add initial DOM/parser crate and tests.
- [x] Confirm Rust CI passes on GitHub.

## Phase 1 — HTML and DOM
- [x] Initial explicit-state HTML-like tokenizer (limited subset; not HTML Living Standard complete).
- [x] Limited fragment-parser recovery (not full HTML Living Standard tree construction).
- [ ] Standards-aligned tree construction, insertion modes, foster parenting, adoption-agency handling, foreign content and comprehensive error recovery.
- [x] Initial DOM node types, attributes, mutation, traversal (limited subset).
- [ ] Events and document lifecycle.
- [ ] Web Platform Tests harness.

## Phase 2 — CSS and layout
- [x] Initial CSS tokenizer, qualified-rule parser, bounded declaration parser, selector matching, cascade, computed-style stage, custom-property substitution, length conversion, block-flow layout and initial geometry regression tests.
- [ ] Standards-complete CSS tokenization and escape handling.
- [ ] Standards-complete inline formatting, margin collapsing, floats, positioning, tables, Flexbox and Grid.
- [ ] Font shaping and text measurement.
- [ ] Layout and paint regression tests against browser reference engines.

## Phase 3 — JavaScript and Web APIs
- [ ] Evaluate JS runtime candidates and license compatibility.
- [ ] Define runtime adapter and host bindings.
- [ ] DOM bindings, events, timers, fetch, promises.
- [ ] Test262 integration.

## Phase 4 — Networking and security
- [ ] URL parser and origin model.
- [x] Initial HTTPS fetch foundation with DNS validation/pinning, TLS verification, redirect control and response-size budgets.
- [x] Conservative single-origin crawl coordinator with robots policy, polite scheduling, queue bounds and durable state.
- [ ] Complete HTTP(S), cache and cookie architecture for browser navigation.
- [ ] Typed IPC, renderer sandbox and site isolation.
- [ ] CSP, permissions, quotas, crash recovery and security review.

## Phase 5 — Rendering and media
- [ ] Display list, raster and compositor.
- [ ] GPU acceleration where supported.
- [ ] Image, font, audio and video pipelines.
- [ ] Memory, battery and performance budgets.

## Phase 6 — Luo Browser
- [x] Initial Android Luo Browser host shell using Android System WebView; this is a host prototype and does not embed Luo Engine yet.
- [x] Initial tabs, navigation, history, bookmarks and resumable downloads in the Android host.
- [x] Search-first LUO home screen with centered wordmark, unified search field and compact quick-access directory.
- [x] Black-and-silver LUO visual tokens shared by the home screen and first-party search results.
- [ ] Browser host regression suite for tab switching, renderer death/recovery, search submission and persistent library lifecycle.
- [ ] Profiles, private mode with true storage partitioning, permissions and tracking protection.
- [ ] Accessibility, touch, keyboard and autofill.
- [ ] Replace/augment platform WebView with Luo Engine only after security, compatibility and embedding gates are met.
- [ ] Windows and Linux host shells.

## Phase 7 — Search quality and engine service
- [x] First-party search index with bounded persistent snapshots and deterministic result ordering.
- [x] HTTPS fetch foundation with DNS validation/pinning, TLS verification, redirect control and response-size budgets.
- [x] Conservative single-origin crawler foundation with robots policy, polite scheduling, queue bounds and durable state.
- [x] Add exact-title and title-prefix ranking boosts with regression fixtures, while preserving phrase and coverage scoring.
- [ ] Expand the offline relevance suite for multilingual queries, partial-term coverage, diverse document lengths, and larger deterministic tie-breaking sets.
- [ ] Add ingestion fixtures for malformed HTML, duplicate URLs, canonical links, language metadata and oversized documents.
- [ ] Add operational observability for crawl backlog, fetch failures, robots denials, index freshness and search latency.
- [ ] Add an authenticated/abuse-resistant production API boundary and rate limits before public deployment.
- [ ] Multi-origin crawl policy with per-origin robots caching and strict redirect revalidation; never weaken the current same-origin default to increase crawl volume.
- [ ] Search quality evaluation set with human-reviewed relevance judgements before changing ranking weights.

## Phase 8 — Compatibility and evolution
- [ ] Continuous WPT and Test262.
- [ ] Real-site compatibility matrix.
- [ ] Security review and fuzzing.
- [ ] Replace third-party components only when Luo alternatives demonstrate measurable correctness and performance.

## Release rule
The custom engine is experimental. Android System WebView remains the production renderer until the security, compatibility and embedding gates above are met. A passing Rust unit-test suite does not establish browser compatibility or production safety.
