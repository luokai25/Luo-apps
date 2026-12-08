# Luo Search crawler MVP

This is the first runnable Luo-owned crawler and local search stack. It is
intentionally conservative and is not yet a public search service.

## Run the crawler

From the repository root:

```sh
cd engine/luo-engine
cargo run --release -p luo_coordinator --bin luo-crawl -- \
  https://example.org/ ./luo-search-data LuoBot --max-pages=10
```

Windows PowerShell:

```powershell
cd engine\luo-engine
cargo run --release -p luo_coordinator --bin luo-crawl -- "https://example.org/" ".\luo-search-data" "LuoBot"
```

Arguments:

1. An HTTPS seed URL.
2. A writable data directory.
3. A robots product token (1-64 ASCII letters, digits, hyphen, or underscore).
4. Optional `--max-pages=N`, where N is 1-100; defaults to 100. The crawler
   exits after indexing that many pages, which is useful for controlled runs.

The process stops when it reaches the configured page limit, the durable
frontier becomes empty, or you press Ctrl+C. It stores the durable frontier in
`frontier.queue`, the persistent search index in `search.idx`, and the pinned
seed origin in `origin.lock` (or the combined daemon's `origins.lock`
allowlist). Restarting with the same data directory resumes
pending work and recovers in-flight leases. A seed URL already known to the
frontier is not duplicated. The origin lock is intentionally permanent for
that data directory: to crawl a different site, use a new empty data directory.

## Search the index

For a one-off local query, stop the crawler first because separate processes
cannot open the same index at the same time. For live search while crawling,
use the combined `luo-searchd` mode below: its HTTP API and crawler share
one in-process index, protected by the index's synchronization lock.

One-off query:

```sh
cargo run --release -p luo_coordinator --bin luo-search -- \
  ./luo-search-data "your search terms"
```

Start the local HTTP search daemon:

```sh
cargo run --release -p luo_coordinator --bin luo-searchd -- ./luo-search-data
```

The daemon binds to `127.0.0.1:8765` by default and refuses non-loopback bind
addresses. It exposes `GET /health` and `POST /v1/search`:

```sh
curl http://127.0.0.1:8765/health
curl -X POST http://127.0.0.1:8765/v1/search \
  -H "Content-Type: application/json" \
  -d '{"query":"your search terms","limit":10}'
```

The endpoint validates query length and characters, rejects queries that
contain no searchable terms or exceed 64 normalized terms with HTTP 400,
restricts result count to 1-20, and caps request bodies at 8 KiB. It reads only Luo's persistent index;
it does not call Google or another external search provider. Keep it
loopback-only; do not expose it to a LAN or public interface without
authentication, rate limiting, and a deliberate network threat model.

### Run search and crawling together

The same daemon can run the crawler and serve search requests against the
same live in-memory index. This avoids the separate-process writer-lock
conflict and makes newly indexed pages searchable without restarting the API:

```sh
cargo run --release -p luo_coordinator --bin luo-searchd -- ./luo-search-data \
  --crawl-seed=https://example.org/ --crawler-token=LuoBot --max-pages=100
```

The daemon accepts up to 20 repeatable `--crawl-seed` arguments. Each
seed contributes one HTTPS origin to a durable allowlist; pages discovered
from each seed stay within that same origin, while every origin gets its own
robots policy and host politeness handling. This is a controlled multi-origin
starter, not yet an open-web crawler. Use the exact same seed-origin set when
restarting with the same data directory; use a new directory to change it.

The crawler remains single-worker and stops after the configured total page
budget; the search API continues serving the shared index. For example:

```sh
cargo run --release -p luo_coordinator --bin luo-searchd -- ./luo-search-data \
  --crawl-seed=https://site-one.example/ \
  --crawl-seed=https://site-two.example/ \
  --crawler-token=LuoBot --max-pages=100
```

The daemon itself remains loopback-only. A production deployment still needs a
TLS reverse proxy with authentication, rate limiting, request quotas,
monitoring, and operational controls before mobile clients can connect.

## Android browser integration

Luo Browser now has a first-party Android search client and a results renderer.
It sends the query only to the configured Luo Search API, displays returned
titles/snippets as links, and opens selected HTTPS results in the same browser.
It has explicit loading, empty-index, and unavailable-service states; it does
not invent results or fall back to another search provider.

Configure the Android release build with the environment variable
`LUO_SEARCH_API_BASE_URL`, set to the base URL of a deployed Luo-owned HTTPS
service (for example, `https://search-api.your-controlled-domain`). The app
posts to `/v1/search`. The setting is intentionally empty by default, so the
browser reports that Luo Search is not connected until a real service is
deployed. Never configure the Android app to call the developer machine's
127.0.0.1 daemon: on a phone, loopback refers to the phone itself.

The current `luo-searchd` binary is a local development daemon and must remain
loopback-only. Its combined crawler/API mode now supports live in-process
indexing and querying, but it is not yet a hardened public mobile API. Before
connecting Android, deploy it behind a TLS reverse proxy with authentication,
rate limiting, request quotas, observability, and abuse controls. Do not simply
change the daemon's bind address to 0.0.0.0.

## MVP safety limits

- HTTPS only; TLS certificate verification remains enabled.
- DNS answers are validated and a vetted address is pinned per request.
- Redirects are disabled in the HTTP client and revalidated hop by hop.
- Each configured seed is restricted to its own HTTPS origin;
  cross-origin redirects and discovered cross-origin links are rejected.
- robots.txt is retrieved before pages and retrieval failures fail closed.
- One request at a time, with a one-second host politeness delay.
- 100 pages and 100 MiB of response bodies per process run; 2 MiB per page.
- HTML/XHTML only; response headers and streamed body bytes are bounded.
- Queue and search index are durable. Crawl budgets and robots cache are
  process-local in this MVP and reset on restart.

## Automated verification

The Rust CI suite includes a full coordinator integration test against a
local HTTPS origin. It generates a private test CA and server certificate in
memory, then runs the actual coordinator from a seed URL: robots retrieval and
policy enforcement, page fetching, same-origin link discovery, fetching the
discovered page, durable frontier acknowledgements, index persistence,
closing/reopening the index, and retrieving both pages through Luo Search.

The test-only loopback transport is opt-in through a dev-only Cargo feature and
is explicitly rejected in release builds. Production DNS validation and TLS
verification remain enabled. This automated test proves the coordinator's
crawl path without depending on a public website; a separate live run of the
`luo-crawl` executable against a site you own or are authorized to crawl is
still required before calling the deployed runtime operationally proven.

## What is not claimed yet

This is not a production-scale crawl service. It does not yet provide
distributed workers, managed background operation, public API hosting, or an
operational dashboard. The Android client is implemented but remains
disconnected until a Luo-owned HTTPS endpoint is deployed. A live crawl has
not been verified merely by building the binary. Before calling the MVP operationally proven, run it against a
controlled HTTPS origin that you own or are authorized to crawl, then verify
robots handling, page fetch, same-origin link discovery, durable indexing,
restart recovery, and retrieval of indexed results.

Do not use this first MVP for broad internet crawling. Keep test runs limited to
sites you own or are authorized to crawl, and ensure their robots policy permits
the requested paths.

## Sitemap discovery

The controlled crawler now performs bounded Sitemap discovery during startup for each configured HTTPS origin:

- Reads up to 20 Sitemap declarations from the origin's selected `robots.txt` policy; when no usable same-origin declaration exists, it tries the conventional `/sitemap.xml` path.
- Fetches only same-origin HTTPS sitemap documents through the pinned Luo transport. Sitemap redirects are not followed.
- Accepts uncompressed `application/xml` and `text/xml` only. Each document is capped at 2 MiB, and the whole startup discovery pass is capped at 20 sitemap fetch attempts and 5,000 page URLs.
- Parses URL sets and one level of sitemap indexes. DTD/entity declarations, malformed locations, unsafe URL targets, non-HTTPS links, cross-origin entries, and URLs disallowed by the origin's robots policy are rejected.
- Reuses the already retrieved robots policies in the coordinator, avoiding a second robots request for each origin. The configured crawl-delay is applied between sitemap fetches, with a minimum one-second delay.

This is still controlled seed-based crawling, not unrestricted web crawling. Gzip sitemap files, deeper sitemap-index nesting, cross-origin sitemap hosting, and full-web discovery are intentionally not supported in this MVP.
