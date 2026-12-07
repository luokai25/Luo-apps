# Luo Crawl Coordinator

The `luo_coordinator` crate connects the crawler policy layer, HTTPS fetcher,
HTML ingestion pipeline, and durable Luo Search index.

## Current scope

The first coordinator milestone is intentionally single-origin:

1. The caller supplies a `RobotsPolicy` that has already been retrieved and
   parsed for the starting origin.
2. The coordinator validates the starting URL and checks robots permission.
3. It applies the robots crawl-delay to the host scheduler and acquires one
   scheduler slot before network access.
4. It fetches each HTTPS hop through `luo_fetch::fetch_once`, which resolves
   and validates DNS answers and pins the connection.
5. Every redirect is validated by `RedirectTracker`, must remain on the
   original host, and is checked against the supplied robots policy.
6. The response body is charged against the crawl budget and passed to
   `luo_pipeline::ingest_html_page` for durable indexing.
7. Bounded outbound links are added to a deduplicating in-memory queue.

The scheduler slot is released on both success and ordinary error returns.

## Deliberate limitations

- This crate does not fetch `robots.txt`; callers must provide a policy already
  obtained safely. An empty/default policy must not be treated as proof that a
  site's robots file was checked.
- Cross-origin redirects are rejected. Supporting them requires fetching and
  caching a separate robots policy for every destination origin before
  following the redirect.
- The queue is in-memory and bounded to 10,000 pending URLs; it is not durable.
- The coordinator is a serialized single-worker component. It does not yet run
  concurrent workers or persist crawl state.
- The crawl budget is charged after a complete response is received. The fetch
  layer independently caps response bytes, but a future coordinator should
  add a reservation/preflight API so page-count limits are checked before
  starting network requests.
- The caller supplies the scheduler clock value. A production worker must use
  a monotonic clock and wait/requeue when the scheduler returns a deferred
  decision.

## Next engineering steps

1. Implement safe `robots.txt` retrieval and per-origin policy caching.
2. Add a durable frontier with bounded depth, retry state, and deduplication.
3. Add scheduler reservations and budget preflight before every request.
4. Add integration tests with a controlled HTTPS fixture for TLS validation,
   redirects, robots enforcement, body limits, cancellation, and durable
   ingestion.
5. Add multi-worker coordination only after the single-worker invariants are
   covered by tests.
