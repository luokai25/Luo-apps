# Luo DOM text and link extraction

## Scope

The current `luo_dom` crate is a bounded, experimental HTML-like fragment parser. It is not a conforming HTML5 parser and must not yet be used as the sole parser for production web rendering.

This change adds two deterministic extraction helpers:

- `Node::searchable_text()` returns whitespace-normalized text for indexing and omits descendants of `script`, `style`, `noscript`, and `template`. Output is capped at 2 MiB.
- `Node::link_targets()` returns raw `href` values from `a` and `area` elements only. It caps output at 10,000 links and each value at 8 KiB, and rejects empty values and control characters.
- `Node::document_metadata()` extracts the first title (preferring one under `head`), first `meta name=description`, `html lang`, and first `link rel=canonical` candidate. Title, description, language, and canonical candidates have strict byte limits; empty, over-limit, or control-character values are omitted.

## Security boundary

Extracted link values are untrusted input. The DOM crate does not resolve relative URLs, perform DNS, make requests, or decide whether a destination is safe. A future crawler pipeline must resolve each candidate against the final response URL, validate the resulting HTTP(S) URL with `luo_crawler`, validate and pin the complete DNS answer set, and repeat those checks after redirects.

Scheme strings such as `javascript:` are intentionally not silently treated as safe or executable. They may appear as raw extracted values; the crawler must reject anything outside its explicit HTTP(S) policy.

No JavaScript is executed by this crate. Script contents are retained as raw text by the tokenizer but excluded from searchable text.

## Known limitations

- No HTML5 insertion-mode or error-recovery implementation.
- Limited character-reference decoding for common named entities and numeric decimal/hex references; this is not the full HTML named-entity table.
- No CSS visibility/layout evaluation; hidden content may still be included in text.
- No base-URL resolution or canonical link deduplication. Metadata extraction only exposes the raw canonical `href`; it does not resolve or trust it.
- No iframe, SVG, MathML, or form-control extraction policy.
- Parser output is not a safe rendering tree and must not be trusted as sanitized HTML.

Before production search ingestion, add standards-focused tokenizer/tree-builder tests, complete HTML character-reference decoding with a reviewed implementation, canonical URL resolution and adversarial parser fuzzing. Metadata extraction currently provides raw title, description, language, and canonical candidates only.
