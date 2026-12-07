# Luo Search Page Ingestion Pipeline

`luo_pipeline` connects the experimental `luo_dom`, `luo_crawler`, and `luo_search` crates without introducing network access.

## Current flow

1. Accept an already-fetched HTML response and its final response URL.
2. Enforce a 2 MiB HTML input limit and a bounded, non-empty document ID.
3. Validate the final response URL with crawler URL policy and require HTTPS for indexed final responses.
4. Parse the supported HTML fragment subset; scripts are never executed.
5. Extract bounded title, description, language, canonical candidate, text, and link candidates.
6. Resolve the canonical candidate against the final response URL and accept it only when it is same-origin and passes crawler URL policy.
7. Resolve outbound links, reject unsafe URL forms and IP literals, remove fragments, deduplicate, and cap accepted links at 1,000.
8. Build a bounded SearchDocument and, through `ingest_html_page`, commit it to the persistent lexical index before reporting success.

## Security boundaries

This is an ingestion/preparation layer, not a crawler fetcher. It does not resolve DNS, open sockets, validate DNS answers, pin destination IPs, negotiate TLS, process redirects, fetch robots.txt, schedule requests, or enforce response-header/content-type/time limits. Those checks remain mandatory in the future fetcher and crawl coordinator.

The DOM parser remains experimental and is not a conforming HTML5 parser or a safe rendering tree. Extracted text is suitable only as bounded indexing input; it is not sanitized HTML and must never be inserted into a browser UI as markup.

Canonical URL candidates are untrusted. Cross-origin canonical candidates are ignored to avoid allowing a page to nominate another origin as its index identity.

## Deliberate limitations

- No JavaScript execution or dynamic rendering.
- No DNS resolution or network fetching.
- No CSS visibility/layout calculation.
- No sitemap or robots orchestration in this pipeline.
- No language-specific tokenization or advanced ranking yet.
- No content deduplication across pages beyond canonical URL handling and per-page outbound-link deduplication.

`ingest_html_page` is the durable integration entry point. It prepares the page, writes the candidate index snapshot, and only then returns success. If persistence fails, the persistent index keeps its previous in-memory state.
