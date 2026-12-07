# Luo Browser — visual direction

## Product character
Luo Browser should feel like a premium instrument for exploring the web: calm, precise, cinematic, fast, and unmistakably part of Luo. The interface uses deep midnight surfaces, cool silver typography, restrained ice-blue light, subtle glass depth, and generous spacing. Avoid visual noise, oversized gradients, and decorative effects that compete with page content.

## Core shell
- **Top identity row:** compact LUO wordmark, privacy centre, and contextual tools.
- **Address / search field:** dominant rounded control with clear focus, secure-origin indicator, suggestions, and distinct search-vs-navigation handling.
- **Tab system:** compact tab counter and a dedicated tab overview with previews, groups, and close actions.
- **Bottom navigation:** back, forward, refresh/stop, tab switcher, and new tab; controls adapt to navigation state.
- **Home launchpad:** editable shortcuts, recently visited items, reading list, bookmarks, and downloads.
- **Privacy centre:** visible site identity, permissions, tracker controls, certificate status, and clear explanations.
- **Page surface:** content-first rendering; browser chrome recedes while scrolling and returns on interaction.

## Interaction principles
- One-handed reachability on phones; primary actions remain near the bottom.
- Every icon has an accessible label and touch target.
- Motion is short, purposeful, interruptible, and respects reduced-motion preferences.
- Opening modal panels pauses page interaction where appropriate and preserves scroll position.
- Empty, loading, offline, error, and permission-denied states are designed—not left blank.

## Visual tokens
| Token | Value |
|---|---|
| Background | #080B12 |
| Elevated surface | #111925 |
| Raised surface | #182434 |
| Primary text | #F0F4FA |
| Secondary text | #91A0B4 |
| Accent | #80C8E8 |
| Positive state | #75DAB4 |
| Corner radii | 14 / 20 / 22 px |
| Borders | low-contrast cool blue-gray |

## Current implementation boundary
The Android screen is a **visual shell preview only**. It does not fetch URLs, execute scripts, store history, download files, or claim to provide privacy protections. Those behaviors must be connected to tested engine, network, storage, and permission services before being enabled. Keep external navigation disabled until origin handling, TLS verification, process isolation, sandboxing, and security review are in place.

## Next implementation milestones
1. Tab overview with real tab model and lifecycle.
2. Address-bar editing, search-provider abstraction, and safe URL canonicalization.
3. Bookmarks and reading list with encrypted/private storage options.
4. Site identity and permission centre backed by actual origin state.
5. Renderer surface integration only after the engine host API and isolation boundary are ready.
