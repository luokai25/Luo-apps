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
The Android app now contains a **first working browser host** backed by Android System WebView. It can navigate HTTPS pages, run the JavaScript required by modern websites, maintain multiple in-memory WebView tabs, and provide back/forward/reload controls. This uses the device's installed WebView provider; it is not yet rendered by Luo Engine.

The initial host explicitly disables file and content-provider access, file-origin cross-access, mixed content, third-party cookies, geolocation, web permission grants, file chooser access, pop-up windows, and native JavaScript bridges. WebView remote debugging is enabled only in debug builds and disabled in release builds. It requires HTTPS, cancels TLS certificate errors, enables Android Safe Browsing, and blocks unsafe schemes and HTTPS-to-HTTP navigation. JavaScript remains enabled for site compatibility, so the browser still requires ongoing hardening and testing. Do not describe this milestone as a complete or vulnerability-free browser.

## Next implementation milestones
1. Tab overview with real tab model and lifecycle.
2. Address-bar editing, search-provider abstraction, and safe URL canonicalization.
3. Bookmarks and reading list with encrypted/private storage options.
4. Site identity and permission centre backed by actual origin state.
5. Renderer surface integration only after the engine host API and isolation boundary are ready.


## First browser library milestone

The Android browser host stores a bounded, on-device HTTPS browsing history (up to 300 visits) and up to 100 bookmarks using app-private SharedPreferences. It does not sync browsing data to an account or send it to a server. History can be cleared from the library dialog; bookmarks can be removed individually. Private browsing and per-profile storage separation remain future work and must not reuse this persistent library.


## Browser library and download milestone

The browser stores a bounded on-device history (up to 300 visits) and up to 100 bookmarks using app-private SharedPreferences. History can be cleared and bookmarks removed individually.

Downloads use a dedicated HTTPS-only `HttpURLConnection` transfer client rather than delegating redirects to the platform DownloadManager. Every redirect is resolved and validated before following it; HTTP downgrade, URL credentials, unsafe schemes, malformed MIME types, and unsafe filename characters are rejected. Browser cookies, authorization headers, and referrers are deliberately not copied into downloads. Each file is limited to 512 MiB, at most three downloads run concurrently, partial files are removed on cancellation or failure, and completed files are stored in the app-specific Downloads directory. The in-app list restores completed files on activity recreation, supports explicit opening through a narrowly scoped FileProvider URI, and allows deletion from that directory.

Current limitations: downloads are cancelled when BrowserActivity is closed; background transfers, pause/resume, durable transfer metadata, and a public shared Downloads destination are not implemented. Downloads requiring an authenticated website session may fail because credentials are not forwarded. Private browsing and per-profile WebView cookie/storage isolation remain future work and must not reuse the persistent history or bookmarks.
