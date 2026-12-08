# Luo Search crawler MVP

This is the first runnable Luo-owned crawler entry point. It is intentionally
conservative and is not yet a public search service.

## Run locally

From the repository root:

```sh
cd engine/luo-engine
cargo run --release -p luo_coordinator --bin luo-crawl -- \
  https://example.org/ ./luo-search-data LuoBot
```

On Windows PowerShell, use:

```powershell
cd engine\luo-engine
cargo run --release -p luo_coordinator --bin luo-crawl -- "https://example.org/" ".\luo-search-data" "LuoBot"
```

Arguments:

1. An HTTPS seed URL.
2. A writable data directory.
3. A robots product token (1-64 ASCII letters, digits, hyphen, or underscore).
   The same token is used when parsing the site's robots.txt rules.

The process runs until Ctrl+C. It stores the durable frontier in
`frontier.queue`, the persistent search index in `search.idx`, and the pinned
seed origin in `origin.lock`. It also starts a loopback-only HTTP API at
`http://127.0.0.1:8765`; the API is intentionally not exposed to the LAN or
public internet. The data directory cannot be reused with a different
origin. Restarting
with the same data directory resumes pending work and recovers in-flight leases.
A seed URL already known to the frontier is not duplicated. The origin lock
is intentionally permanent for that data directory: to start a crawl of a
different site, use a new empty data directory rather than deleting only
`origin.lock` and mixing two frontiers.

After pages have been indexed, stop the crawler with Ctrl+C (the current index
store uses a single-writer lock), then query the local Luo index:

```sh
cargo run --release -p luo_coordinator --bin luo-search -- \
  ./luo-search-data "your search terms"
```

Windows PowerShell:

```powershell
cargo run --release -p luo_coordinator --bin luo-search -- ".\luo-search-data" "your search terms"
```

The query command reads only Luo's local persistent index; it does not call an
external search provider.

While `luo-crawl` is running, the local API can query the same live index without
opening a second writer or using an external provider:

```sh
curl "http://127.0.0.1:8765/healthz"
curl --get --data-urlencode "q=your search terms" "http://127.0.0.1:8765/v1/search"
```

The search endpoint accepts `q` (1-512 characters) and optional `limit`
(clamped to 1-20), returning JSON with titles, URLs, snippets, and relevance
scores. It binds only to IPv4 loopback; do not change this to a public interface
without adding authentication, rate limiting, and a deliberate network threat
model.

## MVP safety limits

- HTTPS only; TLS certificate verification remains enabled.
- DNS answers are validated and a vetted address is pinned per request.
- Redirects are disabled in the HTTP client and revalidated hop by hop.
- The first crawler is restricted to the seed origin; cross-origin redirects
  are rejected.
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

This CLI is an executable first crawler, not a production-scale crawl service.
It has no public API, query endpoint, distributed workers, background service,
or operational dashboard. A live crawl has not been verified merely by building
the binary. Before calling the MVP operationally proven, run it against a
controlled HTTPS test origin with a valid local test certificate and verify:
robots handling, page fetch, same-origin link discovery, durable indexing,
restart recovery, and retrieval of indexed results.

Do not use this first MVP for broad internet crawling. Keep test runs limited to
sites you own or are authorized to crawl, and ensure their robots policy permits
the requested paths.
