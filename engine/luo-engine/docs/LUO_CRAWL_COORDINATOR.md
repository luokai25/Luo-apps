# Luo Crawl Coordinator

The `luo_coordinator` crate connects the crawler policy layer, HTTPS fetcher,
HTML ingestion pipeline, and durable Luo Search index.

## Current scope

The first coordinator milestone is intentionally single-origin. It includes a
bounded, origin-scoped in-memory robots-policy cache with expiration and automated
HTTPS retrieval of robots.txt through the DNS-pinned fetch transport. The retrieval
path follows at most three same-origin redirects and limits the response to 512 KiB.



1. The coordinator retrieves `/robots.txt` over HTTPS using DNS-pinned transport.
2. A 200 response is parsed for the declared Luo crawler token; 404/410 are
   treated as no published policy (allow by default); 5xx and transport, TLS,
   DNS, UTF-8, or unsafe redirect failures produce deny-all.
3. The coordinator validates the starting URL and checks robots permission.
3. It preflights page-count, per-host, and remaining total-byte budgets.
4. It applies the robots crawl-delay to the host scheduler and acquires one
   scheduler slot before network access.
5. It fetches each HTTPS hop through `luo_fetch::fetch_once`, which resolves
   and validates DNS answers and pins the connection.
6. Every redirect is validated by `RedirectTracker`, must remain on the
   original host, and is checked against the supplied robots policy.
7. The response body is charged against the crawl budget and passed to
   `luo_pipeline::ingest_html_page` for durable indexing.
8. Bounded outbound links are added to a deduplicating in-memory queue.

The scheduler slot is released on both success and ordinary error returns.

## Deliberate limitations

- Robots retrieval currently treats 404/410 as no published policy and 5xx or
  transport failures as deny-all. Other 4xx responses (including 401, 403, and
  429) are rejected conservatively rather than treated as absent policy. The
  cache is in-memory, not durable.
- Cross-origin redirects are rejected. Supporting them requires fetching and
  caching a separate robots policy for every destination origin before
  following the redirect.
- The queue is in-memory, bounded to 10,000 pending URLs and 20,000 total deduplication keys; it is not durable.
- The coordinator is a serialized single-worker component. It does not yet run
  concurrent workers or persist crawl state.
- Page-count, per-host, and remaining total-byte limits are preflighted before
  network access. The fetcher's streaming body cap is clamped to both the
  per-page and remaining total-byte budgets. Actual bytes are charged only
  after a complete response has been received.
- The caller supplies the scheduler clock value. A production worker must use
  a monotonic clock and wait/requeue when the scheduler returns a deferred
  decision.

## Next engineering steps

1. Add a durable frontier with bounded depth, retry state, and deduplication.
2. Add cancellation-safe scheduler reservations so an aborted async task cannot
   leak an in-flight slot.
3. Add integration tests with a controlled HTTPS fixture for TLS validation,
   redirects, robots enforcement, body limits, cancellation, and durable
   ingestion.
4. Add multi-worker coordination only after the single-worker invariants are
   covered by tests.
