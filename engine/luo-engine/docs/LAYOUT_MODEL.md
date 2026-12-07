# Luo Engine Layout Model

Status: experimental first layout stage. This document describes the implementation in `crates/luo_layout`; it is not a claim of CSS layout conformance.

## Pipeline

1. The DOM remains the source tree and is not mutated by layout.
2. `build_layout_tree` creates a separate layout tree in preorder. Its style callback receives each DOM node and the parent's computed style, allowing the embedding style system to provide inherited values.
3. The layout pass consumes computed style tokens and a finite viewport.
4. The result is a tree of border-box rectangles, content sizes, box edges, block children, and approximate text-line fragments. It is suitable as an early input to a future display-list builder, not yet a renderer.

## Implemented subset

- Normal block-flow stacking for the current UA block-element list and computed `display: block`.
- Inline/text content is collected into approximate text lines and wrapped by available width.
- `display: none` removes the subtree from layout.
- Content-box and border-box sizing for width and height.
- Width, min/max width, height, min/max height, margin, padding, and border-width values for supported absolute lengths.
- Percentage width and box-edge values use the containing block width.
- Percentage height remains unresolved (and therefore behaves as auto) when no definite containing height is supplied.
- Length conversion reuses the CSS crate's finite-number checks.

## Deliberate limitations

- Text width uses a rough half-em-per-character estimate. There is no font selection, shaping, kerning, script itemization, bidi, fallback, or glyph rasterization.
- Whitespace is collapsed using a basic split-on-whitespace path; `white-space`, word-breaking, hyphenation, and text decorations are not implemented.
- Inline descendants are flattened into text. Inline formatting contexts, baseline alignment, replaced elements, and anonymous inline boxes are not standards-complete.
- Margin collapsing, floats, positioned layout, writing modes, tables, Flexbox, Grid, fragmentation, and intrinsic sizing are not implemented.
- The initial UA block-element list is intentionally small. Since the current computed-style layer does not preserve declaration origin, explicit `display: inline` on a tag in that list is not yet distinguishable from the initial inline value. This will be corrected when UA stylesheet origins are integrated into the cascade.
- Overflow clipping/scrolling and paint order are not implemented.

## Safety and invariants

- Layout-tree construction is bounded to 100,000 nodes and depth 512.
- Layout traversal enforces the same depth bound.
- Viewport dimensions and root font size must be finite; negative dimensions and non-positive root font sizes are rejected.
- Non-finite computed geometry is rejected rather than propagated into renderer coordinates.
- The current implementation uses safe Rust and the workspace forbids unsafe code.

## Next layout milestones

1. Preserve display declaration origin and introduce an explicit UA stylesheet.
2. Replace rough text measurement with a font shaping and measurement interface.
3. Implement inline formatting contexts, whitespace processing, and baseline alignment.
4. Add margin collapsing, positioning, floats, and replaced-element sizing.
5. Add Flexbox and Grid as independent layout algorithms.
6. Build reference-based layout fixtures and compare against established browser engines.
