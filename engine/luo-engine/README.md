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
