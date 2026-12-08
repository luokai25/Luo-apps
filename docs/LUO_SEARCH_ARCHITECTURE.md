# Luo Search — ownership and implementation plan

## Product boundary

Luo Search is a first-party Luo product, not a Google/Bing/DuckDuckGo results page embedded in Luo Browser. The mobile app owns the search interface, query handling, privacy controls, and result presentation. Luo's backend will own crawling, indexing, ranking, and search APIs.

The current mobile implementation deliberately renders a local Luo Search screen and does not forward search terms to an external search provider. Until Luo's own index service is deployed, it must say that the independent index is in development; it must not fabricate results or silently fall back to another provider.

The Android browser now includes a first-party API client and a Luo-owned results renderer. It sends searches only to the configured `LUO_SEARCH_API_BASE_URL`, renders returned HTTPS results as in-browser links, and has explicit loading, empty-index, and unavailable-service states. The base URL remains empty by default, so no public endpoint is assumed or fabricated. The current local `luo-searchd` daemon binds only to loopback and is not suitable as the mobile production API.

## System architecture

1. **Luo Search UI (Android / Luo Browser)**
   - First-party search field, suggestions, results, filters, safe-search controls, and clear query controls.
   - Search requests go only to a configured Luo-owned HTTPS API endpoint after that endpoint is deployed.
   - No third-party search fallback, telemetry SDK, or query sharing by default.
2. **Luo Search API**
   - Versioned query API with bounded query length, pagination limits, request budgets, abuse throttling, and structured error responses.
   - Search results include canonical URL, title, snippet, indexed timestamp, language, and safety classification.
3. **Luo Crawler**
   - Respect robots.txt and published crawl policies; identify itself clearly; support sitemap discovery and conditional fetches.
   - Enforce per-host concurrency and crawl delays, byte/time limits, content-type allowlists, redirect limits, and deduplication.
   - Treat every URL, redirect, DNS answer, HTML document, and extracted link as untrusted input.
   - Block loopback, private, link-local, multicast, reserved, and cloud metadata destinations on every redirect and every DNS resolution. Defend against DNS rebinding and redirect-based SSRF.
   - Never execute page JavaScript. Parse only supported document formats in a sandboxed worker with strict resource ceilings.
4. **Luo Indexer**
   - Normalize and canonicalize URLs, strip tracking parameters where safe, deduplicate content, detect language, extract title/headings/body text, and maintain content fingerprints.
   - Start with an inverted index and BM25-style lexical ranking. Add quality, freshness, language, and spam signals only when measurable and testable.
   - Keep crawl provenance and deletion/update records so removed pages can be purged.
5. **Luo Search Operations**
   - Metrics should be aggregate and privacy-preserving. Do not retain raw queries by default.
   - Provide abuse reporting, domain blocklists, crawler kill switches, index deletion, and incident response.
   - Publish crawler policy, privacy policy, and contact information before broad crawling.

## Current implementation checkpoint

The shared tokenizer now normalizes Arabic alef variants, alef wasla, alif maqsura, Persian kaf/yeh variants, Arabic diacritics, and tatweel identically during indexing and querying. This is deliberately conservative: it does not collapse distinct endings such as ta marbuta, which could increase false positives. Query-aware snippet matching applies the same Arabic normalization so displayed excerpts remain aligned with indexed matches. The current first-party Rust index includes an inverted index with BM25-style lexical scoring, title-term weighting, query-term coverage weighting, and a bounded exact-title-phrase boost. Phrase matching is deliberately limited to the short title field so a common query cannot trigger full-body rescans across a large result set. Final results now receive query-aware body excerpts selected from a bounded character window that maximizes distinct query-term coverage; ties prefer the earliest match. Extraction runs only after ranking and truncating the result set, preserving bounded work for common queries. If no body term matches, the crawler-provided snippet remains the fallback. Excerpts are cut on Unicode character boundaries and adjust their edges so Arabic combining diacritics are not detached from their base characters.

The controlled crawler now reads same-origin Sitemap declarations from robots.txt (or tries /sitemap.xml when none are usable), fetches XML through the pinned HTTPS transport, parses URL sets and one sitemap-index level, and queues only same-origin URLs allowed by the selected robots policy. Resource limits and the current MVP exclusions are documented in `LUO_SEARCH_CRAWLER_MVP.md`.

These improvements do not change the deployment boundary: the Android search client still needs a deployed Luo-owned HTTPS API endpoint before it can return live search results.

The search crate now has a small multilingual relevance smoke set covering Arabic text with diacritics and English browser-engine queries. These are regression checks for tokenizer consistency and top-result relevance, not a substitute for a larger judged evaluation corpus or production relevance metrics. Ranking changes should be measured against a curated query/document set before rollout.

## API contract (initial)

Endpoint: POST /v1/search

Request fields:
- query: UTF-8 string, maximum 512 characters.
- language: optional BCP-47 language tag.
- safe_search: strict, moderate, or off.
- page: bounded positive integer.

Response fields:
- query_id: short-lived opaque request identifier; not a user identifier.
- results: ordered result objects (url, title, snippet, language, indexed_at, source_type).
- next_page: optional bounded cursor.
- status: ok, empty, or a stable error code.

The API must not accept arbitrary callback URLs, user-supplied fetch targets, or proxy instructions.

## Delivery sequence

### Phase 0 — no external search dependency
- Remove Google routing from Luo Browser.
- Render a local, branded Luo Search shell.
- Keep direct HTTPS navigation working.
- Do not send queries anywhere until the Luo API exists.

### Phase 1 — owned search service
- Choose and register a Luo-controlled service domain.
- Deploy the versioned API, crawler policy, queue, isolated fetch workers, and first index.
- Begin with a small, curated seed set and controlled crawl budgets.
- Add integration tests for SSRF, DNS rebinding, redirect loops, robots policy, malformed HTML, decompression bombs, and abuse limits.

### Phase 2 — useful index
- Add sitemap ingestion, incremental recrawls, canonicalization, duplicate detection, multilingual tokenization, and BM25 ranking.
- Build result quality evaluation sets and relevance metrics before tuning ranking.
- Add opt-in diagnostics without storing raw queries by default.

### Phase 3 — scale and independence
- Expand crawl coverage only as infrastructure, legal review, abuse controls, and deletion workflows mature.
- Add distributed indexing and ranking only when measured load requires it.
- Keep the browser's search API independent from the rendering engine so Luo Engine can replace Android WebView later.

## Non-goals and guarantees

- Do not claim Luo Search already indexes the public web.
- Do not use another provider's results as if they were Luo's own index.
- Do not promise complete privacy merely because queries are not sent to a third-party search provider; server-side logging and retention must also be designed and audited.
- Do not implement crawling by making the user's phone fetch arbitrary pages in the background.