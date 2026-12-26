# Luo Engine

Luo Engine is the independently designed web-platform engine inside the Luo Apps repository. Luo Browser is its first host application.

**Status:** Foundation 0.1. This is an experimental foundation, not a production browser engine.

## Principles

- Independent Luo architecture with carefully audited upstream reuse.
- Engine and browser UI remain separate, even in one repository.
- Subsystems expose narrow, replaceable interfaces.
- Security boundaries are designed before untrusted browsing is enabled.
- Standards claims require conformance tests, not visual demos.

## Workspace

- `crates/luo_dom`: dependency-free, deliberately limited HTML fragment parser and document tree, with initial implied-end-tag and malformed-closing-tag recovery.
- `docs/ARCHITECTURE.md`: subsystem boundaries and process model.
- `docs/THIRD_PARTY_COMPONENTS.md`: source and license intake ledger.
- `docs/ROADMAP.md`: project milestones.

## Build

Requires stable Rust:

```sh
cargo test --workspace
cargo fmt --all -- --check
cargo clippy --workspace --all-targets -- -D warnings
```

The initial parser is not HTML Living Standard compliant and must not be used for production navigation or untrusted content. Its error recovery is deliberately limited and does not implement insertion modes, foster parenting, adoption-agency handling or foreign-content parsing.


## Current Browser and Search integration boundary

Luo Browser uses the first-party Luo Search API when LUO_SEARCH_API_BASE_URL is configured, and otherwise presents its curated local site directory with an explicit fallback notice. The Android client validates the configured public HTTPS endpoint, rejects redirects and oversized/non-JSON responses, and filters result URLs before rendering. The Android UI must never silently fall back to a third-party search provider.

The Rust workspace contains the first-party search index, bounded persistent index snapshots, crawler policy, HTTPS fetch transport, ingestion pipeline, and conservative crawl coordinator. Search ranking now gives explicit boosts to exact-title matches and title-prefix matches, in addition to BM25-style body/title term scoring, phrase matching, and query-term coverage. These components are useful foundations, not a complete public search service or a production browser renderer. Keep crawl controls conservative and preserve DNS pinning, TLS validation, robots policy, response budgets, and same-origin redirect restrictions.

See docs/ROADMAP.md for the compatibility, relevance, operations, and security gates. Android System WebView remains the production renderer until the custom engine can meet those gates.
