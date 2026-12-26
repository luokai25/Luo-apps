# Luo Browser — visual and interaction contract

## Product direction
Luo Browser uses the familiar, low-friction search-first home layout people already understand: a quiet top identity row, a centered wordmark, one prominent search/address field, and a compact grid of useful shortcuts. The layout should feel immediately familiar without reproducing Google's trademarks, logos, proprietary assets, or exact source code. The product identity is LUO throughout.

The home screen is not a dashboard. Keep it focused: LUO wordmark, search, quick access, and restrained utility controls. Remove promotional hero copy, large status cards, decorative gradients, and unnecessary panels.

## LUO visual language
Use the same black-and-silver identity as the current Luo Apps launcher and the approved LUO background artwork. The browser must not introduce a separate blue/cosmic theme. Keep the thunder artwork out of the Browser home; the approved liquid-chrome wordmark is used by itself.

| Token | Value |
|---|---|
| Main background | #08090C |
| Elevated surface | #11141A |
| Icon surface | #555B64 |
| Icon highlight | #AEB4BD |
| Silver border | #858C96 |
| Main text | #F0F1F4 |
| Secondary text | #9299A4 |
| Typeface | Manrope / platform sans fallback |
| Search field | #11141A with a thin silver outline |
| Motion | Short, subtle, interruptible |

Use the approved transparent liquid-chrome LUO wordmark from app/src/main/res/drawable-nodpi/luo_center_mark.png. Preserve its proportions and reflections; place it on the pure-black LUO backdrop. Do not redraw it as plain text, combine it with thunder artwork, place a decorative symbol through its letters, or substitute a generic browser logo.

## Browser shell
- Home state: compact LUO identity row, centered LUO wordmark, one rounded search/address field, quick-access shortcuts, and minimal first-party search attribution.
- Browsing state: editable address bar with HTTPS identity, back/forward, refresh/stop, tab overview, bookmark, history, downloads, share, and site-security controls.
- Search results: a clean, black-and-silver results list with clear title, canonical URL, snippet, source attribution, and honest loading/empty/unavailable states.
- Tab overview: preserve each tab's title and URL, make switching and closing predictable, and never discard another tab's state when the active tab changes.
- Browser chrome should remain legible and reachable on small Android screens. Respect system font scaling, touch targets, keyboard navigation, and reduced motion.

## Search behaviour
- A single field accepts either a search query or a URL.
- URL parsing and navigation policy remain centralized in BrowserAddress / NavigationController; UI changes must not bypass validation.
- Search uses Luo's first-party index and curated directory. Never silently send queries to Google, Bing, or another third-party search provider.
- Clearly disclose when the curated directory is being used because the full-page index is not configured or unavailable.
- Search result URLs are revalidated before they become clickable links. Only safe HTTPS destinations are opened.
- Search UI must distinguish loading, no results, unavailable service, and local-directory fallback states.

## Production renderer and security boundary
The current Android host uses Android System WebView for real websites. Luo Engine remains a separately tested Rust workspace and is not yet the production page renderer. Keep WebView in place until the custom engine has standards coverage, a reviewed origin model, sandbox/process isolation, secure networking, bounded resources, fuzzing, and security review.

Preserve existing defensive host settings: HTTPS-only navigation, TLS error cancellation, Safe Browsing, no file/content access, no mixed content, no third-party cookies, denied geolocation/web permissions, no popup windows, no file chooser, and no JavaScript bridge. JavaScript and DOM storage remain enabled for modern-site compatibility and require continued testing.

## Data and privacy
History and bookmarks remain bounded and app-private. Private browsing must eventually use a genuinely separate WebView data directory/profile and must never write to persistent history or bookmarks. Do not label a tab private until that isolation exists. Downloads remain HTTPS-only, bounded, redirect-validated, and independent of browser credentials.

## Quality gates
- Verify the home screen and search field on narrow and large Android screens.
- Verify IME Search/Go submits once and clears focus.
- Verify an empty query does nothing.
- Verify search fallback messaging remains honest.
- Verify navigation policy and search-result URL validation remain unchanged.
- Verify tabs, history, bookmarks, downloads, and renderer recovery still work after UI changes.
- Run Android unit tests, lint, and the signed-release build before publishing.
