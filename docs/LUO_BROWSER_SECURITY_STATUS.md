# Luo Browser — Security Status

**Status:** Defensive Android WebView host foundation. This is not an independent browser engine or a security certification.

## Current host controls

The current Android host is `BrowserActivity.kt` and delegates page execution to Android System WebView.

- Navigation is restricted to HTTPS URLs; URL user-info is rejected.
- Cleartext traffic is disabled at the application manifest.
- WebView mixed content is set to `MIXED_CONTENT_NEVER_ALLOW`.
- File access, content access, file-URL access and universal file-URL access are disabled.
- Third-party cookies are disabled.
- Safe Browsing is enabled; a Safe Browsing hit returns to safety.
- TLS certificate errors are cancelled; there is no user-facing certificate-error bypass.
- Web permissions are denied; geolocation prompts are denied.
- File chooser and popup/new-window requests are disabled.
- JavaScript and DOM storage are enabled for modern website compatibility. No JavaScript bridge is registered by the host.
- Web-content debugging is enabled only in debug builds.

## Download boundary

The browser download client uses a separate HTTPS-only request path:

- Every initial URL and redirect is validated; redirects are followed manually and capped.
- Browser cookies, authorization headers and other browser credentials are not forwarded.
- Download sizes are bounded (512 MiB default), declared length and available storage are checked, and actual bytes are counted.
- Content-Disposition filenames are sanitized; MIME types are validated.
- Data is written to an app-specific partial file, flushed, then renamed only after a complete response.
- Resume records are bounded and validated; range resume requires a matching validator and exact server offset.

## Remaining limitations

- Android System WebView remains the actual HTML/CSS/JavaScript engine. Luo Engine is not embedded in production navigation.
- WebView's internal renderer isolation, site isolation, network stack, cookie partitioning and patch cadence are platform-owned.
- The current host does not yet provide a complete multi-profile/private-browsing storage partitioning model.
- No independent penetration test, Web Platform Tests conformance claim or production browser security certification is made.
- The downloader and navigation policies need continuing regression tests for redirects, malformed URLs, IPv4/IPv6 edge cases, DNS rebinding, private-network destinations and platform WebView changes.

## Release principle

Keep Android System WebView as the production browsing engine until Luo Engine has standards coverage, an explicit origin model, a reviewed sandbox/process boundary, secure networking, resource limits, fuzzing and independent security review. Do not route untrusted production pages through the experimental Luo DOM/CSS crates.
