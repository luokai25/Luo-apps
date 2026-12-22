# Luo Gallery Gesture-First Interaction System

## Implemented in this update
- Horizontal swipe advances or returns through visible media.
- Upward swipe opens media details; downward swipe dismisses to the collection.
- Right-edge vertical swipe browses the stack without dismissing the viewer.
- Pinch-in at fit scale returns to the surrounding collection; pinch-out and two-finger pan remain canvas transforms.
- Two-finger twist browses adjacent photos when near fit scale.
- Long-press drag reveals a transient five-zone dock: Group, Favorite, Album, Vault and Person.
- Favorite toggles locally; Group/Album opens the existing collection assignment flow; Vault requires confirmation before secure import; Person opens manual local tagging.
- Drops outside the dock are cancelled. The original is never deleted by a gesture.
- Existing filmstrip and accessible controls remain available.

## Gesture arbitration
Multi-touch is excluded from single-finger swipes. Horizontal/vertical thresholds require directional dominance. Zoomed image panning takes precedence over viewer dismissal. Vault actions require explicit confirmation.

## Next implementation layer
The main grid already supports pinch density changes. Full continuous year/month/day pinch transitions, physical fan/scatter layouts, true collection edge-navigation, direct-edit parameter gestures, and cross-device gesture tuning require dedicated gesture arenas and device testing; they are not represented as complete by this update.
