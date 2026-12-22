# Luo Gallery Gesture-First Interaction System

## Implemented
- Viewer left/right navigation; upward details; downward return; lower-edge downward pull opens collection assignment; right-edge vertical depth browsing; diagonal contextual reveal.
- Pinch zoom, two-finger pan, pinch-in return to collection, and two-finger rotation browsing.
- Long-press lifts the photo with finger-following translation, tilt, scale and shadow. The transient Group/Favorite/Album/Vault/Person dock highlights the active drop target.
- Favorite toggles locally; Group/Album opens collection assignment; Vault requires confirmation; Person opens manual local tagging. Drops outside the dock cancel.
- Pinch into a photo collection opens a card fan. Drag across the fan previews cards; long-press dragging one card onto another creates a two-photo collection. Further spread scatters the cards; pinch inward gathers or closes the fan.
- Timeline pinch changes year/month/day scale; bottom-edge horizontal drag switches Timeline, Universe, Intelligence and Studio.
- Grid pinch changes density and opens the fan at its wider scale.
- Studio pinch zoom/pan, double-tap fit reset, horizontal parameter selection, vertical adjustment of exposure/contrast/saturation/temperature/tint/hue/curves, true long-press original comparison, and three-finger undo/redo.

## Safety
Multi-touch is excluded from single-finger navigation. Directional thresholds reduce accidental gestures. Vault requires confirmation and never deletes the source. Person tags are manually entered and stored locally. Existing controls remain accessible.

## Remaining refinement
Scatter mode is a lightweight spatial card treatment, not a full physics simulation. Top-edge search reveal, gesture-driven collection paging in the standard Gallery, and direct brush/mask painting still need dedicated device-tested surfaces.
