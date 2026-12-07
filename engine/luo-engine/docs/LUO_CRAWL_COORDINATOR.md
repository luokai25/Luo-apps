# Luo Crawl Coordinator

The `luo_coordinator` crate connects the crawler policy layer, HTTPS fetcher,
HTML ingestion pipeline, durable Luo Search index, and bounded crawl frontier.

## Current scope

The first coordinator milestone is intentionally single-origin. It includes a
bounded, origin-scoped in-memory robots-policy cache with expiration and automated
HTTPS retrieval of robots.txt through the DNS-pinned fetch transport. Robots
retrieval itself uses a scheduler reservation; published policies are cached for
10 minutes, while retrieval failures are fail-closed and retried after 30 seconds.
The retrieval path follows at most three same-origin redirects and limits the
response to 512 KiB.



1. The coordinator retrieves `/robots.txt` over HTTPS using DNS-pinned transport.
2. A 200 response is parsed for the declared Luo crawler token; 404/410 are
   treated as no published policy (allow by default); 5xx and transport, TLS,
   DNS, UTF-8, or unsafe redirect failures produce deny-all.
3. The coordinator validates the starting URL and checks robots permission.
4. It preflights page-count, per-host, and remaining total-byte budgets.
5. It applies the robots crawl-delay to the host scheduler and acquires one
   scheduler slot before network access.
6. It fetches each HTTPS hop through `luo_fetch::fetch_once`, which resolves
   and validates DNS answers and pins the connection.
7. Every redirect is validated by `RedirectTracker`, must remain on the
   original host, and is checked against the supplied robots policy.
8. The response body is charged against the crawl budget and passed to
   `luo_pipeline::ingest_html_page` for durable indexing. After the durable WAL
   commit, the coordinator attempts snapshot compaction at a 32 MiB WAL threshold.
   Compaction failures are retained in `index_maintenance_stats()` diagnostics
   and do not invalidate the already indexed page.
9. Bounded outbound HTTPS links are added to a deduplicating queue with a
   maximum discovery depth of 64. Use
   `CrawlQueue::open(path)` for durable operation; `CrawlQueue::new()` is
   intentionally in-memory for tests and ephemeral use.

The scheduler slot is held by an RAII reservation. Dropping the async crawl
future releases the in-flight slot even when cancellation happens during fetch.

## Deliberate limitations

- Robots retrieval treats 404/410 as no published policy. A 5xx, 401/403/429,
  TLS, DNS, decoding, or unsafe redirect failure creates a temporary fail-closed
  policy; the worker retries after 30 seconds rather than permanently discarding
  the URL. Published policies are cached in memory for 10 minutes.
- Cross-origin redirects are rejected. Supporting them requires fetching and
  caching a separate robots policy for every destination origin before
  following the redirect.
- The frontier snapshot is bounded to 8 MiB, 10,000 active URLs, and 20,000
  total deduplication keys. It stores pending, in-flight, and completed states;
  startup recovers in-flight leases to pending. The snapshot uses a versioned
  binary format, checksum, exclusive temporary-file creation (no symlink
  following), file and directory fsync, and atomic rename.
- `CrawlCoordinator::crawl_next` claims one item, retrieves robots policy,
  crawls and ingests it, then acknowledges success or schedules an exponential
  retry (capped at one hour). Robots-denied URLs are acknowledged as skipped.
- The index and frontier are separate durable files, so they are not one
  cross-file transaction. Replay is made safe with a deterministic SHA-256
  document ID: if indexing commits but acknowledgement does not, restart
  reprocesses the URL as an idempotent document replacement and then acks it.
- Index maintenance diagnostics expose completed compactions, compaction failures,
  and the most recent failure detail. Compaction is best-effort; the synced WAL
  remains authoritative when snapshot maintenance cannot complete.
- `CrawlCoordinator::run_worker` provides a serialized single-worker loop with
  an atomic stop flag and bounded polling interval. An in-flight fetch is allowed
  to finish or time out before shutdown completes; the stop flag is checked
  between work items.
- Queue retry deadlines use Unix wall-clock milliseconds and survive restarts.
  Scheduler reservations use a separate monotonic clock so wall-clock changes
  cannot shorten host delays. The worker supplies both clocks internally.
- Page-count, per-host, and remaining total-byte limits are preflighted before
  network access. Before every request and redirect hop, the fetcher's
  streaming body cap is recalculated against both the per-page limit and the
  currently remaining total-byte budget. Actual bytes are charged only after
  a complete response has been received.
- Direct `crawl_one` callers supply a monotonic scheduler timestamp. The
  managed worker handles wall-clock queue deadlines and monotonic scheduler
  time separately.

## Next engineering steps

1. Add a supervised background worker loop with graceful shutdown and a
   monotonic clock source.
2. Add controlled HTTPS integration tests for certificate validation,
   hostname mismatch, DNS pinning, redirect chains, robots status semantics,
   slow/oversized bodies, and cancellation.
3. Add restart and fault-injection tests around the boundary between durable
   index commit and frontier acknowledgement.
4. Add multi-worker coordination only after the single-worker invariants are
   covered by tests.
