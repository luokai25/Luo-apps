# Font backend evaluation

## Decision (2026-12-07)

- HarfBuzz remains the preferred shaping candidate. Its official manual
  describes conversion of Unicode input into positioned glyph output and
  support for complex writing systems. The project is actively releasing
  updates; the 15.2.0 release notes include fixes for malformed-font crashes,
  hangs, and high memory use. This does not remove the need for our own limits.
- FreeType remains the preferred rasterization candidate, but is not yet
  approved for integration. Its official project offers the FreeType License
  (BSD-style with a required credit clause) or GPLv2. Luo must explicitly
  choose and satisfy the FTL notice obligations if adopting it.
- No upstream code or binary has been copied or linked in this change.
- Exact source revisions, per-file licenses, transitive dependencies,
  Android build integration, and vulnerability review remain mandatory
  before adding either backend.

## Luo-owned validation layer

The new luo_font crate accepts bounded single-face SFNT containers with
TrueType or CFF OpenType signatures. It validates directory size, table count,
unique tags, and every table range before exposing borrowed table slices.
It intentionally rejects TTC, WOFF, and WOFF2 until dedicated container
parsers and decompression limits are implemented.

This is structural directory validation only. It does not validate every
table's internal format, checksums, outlines, hinting programs, variation
tables, or semantic consistency. A validated directory is not proof that a
font is safe to render.
