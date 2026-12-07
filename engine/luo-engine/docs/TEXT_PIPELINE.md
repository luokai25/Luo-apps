# Luo Engine Text Pipeline

## Current stage

The luo_text crate establishes bounded text input and a backend-neutral
shaping contract. It is not a font parser or Unicode shaping implementation.

It provides UTF-8 byte and scalar limits, explicit LTR/RTL/Auto direction
intent, positioned glyph output with source cluster offsets, and validation
of cluster boundaries, glyph counts, and finite bounded metrics.

## Standards still required

A production browser text pipeline must implement and test UAX #9 bidi
(including isolates), script and language itemization, OpenType GSUB/GPOS,
mark positioning, grapheme-aware clusters, font fallback, and Unicode line
breaking. Arabic shaping is NOT implemented here. Direction metadata alone
does not reorder text or create contextual Arabic forms.

## Backend evaluation gate

HarfBuzz and FreeType remain research candidates, not approved dependencies.
Before integration, record exact revisions, per-component SPDX licensing,
transitive dependencies, security history, build options, and Android support
in THIRD_PARTY_COMPONENTS.md. Keep adapters separate and do not vendor source
before review.

## Security invariants

- Reject excessive text before invoking a backend.
- Bound glyph output and all returned numeric metrics.
- Reject invalid source-cluster offsets.
- Keep unsafe code forbidden in Luo-owned crates.
- Fuzz adapters and malformed font inputs before enabling untrusted web content.
- Treat font files and shaping output as untrusted input.
