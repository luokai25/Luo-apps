# Luo Crawler — URL safety boundary

## Current implementation

The `luo_crawler` Rust crate starts with a pure URL-validation boundary. It uses the maintained Rust `url` parser for WHATWG-style parsing and canonicalization rather than attempting to parse authorities with string splitting.

The validator currently:

- accepts only HTTP and HTTPS URLs;
- rejects embedded username/password credentials;
- rejects local-only hostnames and single-label names;
- rejects loopback, private, shared-address, link-local, documentation, benchmarking, multicast, reserved, and broadcast IPv4 literals;
- validates complete DNS answer sets and rejects mixed public/private A/AAAA answers;
- tracks relative and absolute redirects, rejects loops, limits hops, blocks HTTPS-to-HTTP downgrades, and revalidates every destination URL;
- offers a conservative scheduler preset with one active request per host and a one-second default delay.
- accepts only global-unicast IPv6 literals and rejects known special/transition ranges;
- relies on URL parser normalization before checking IP literals, including non-standard IPv4 spellings;
- strips fragments because fragments are not sent in HTTP requests;
- bounds URL and hostname lengths.
- parses robots.txt user-agent groups, Allow/Disallow rules, wildcard and end-anchor patterns, crawl-delay, and bounded sitemap directives;
- evaluates robots patterns with a linear-time wildcard matcher and bounded input sizes;
- fails closed (disallows crawling) when the robots document exceeds the parser limit or the crawler product token is missing;
- provides bounded page/byte/redirect budgets and a deterministic per-host scheduler for crawl-delay and global/per-host concurrency.
- caps scheduler host-state entries and rejects malformed or oversized host keys to prevent unbounded memory growth from attacker-controlled hostnames;
- caps crawl-budget host counters at 4,096 distinct hosts and rejects malformed host keys, preventing attacker-controlled host diversity from growing budget memory without bound.

## Important limitation: network egress still needs independent enforcement

A hostname that looks public can resolve to a private address. DNS can also change between validation and connection (DNS rebinding). Therefore this validator MUST NOT be treated as permission to connect directly.

The current fetcher implements the application-level DNS pinning and redirect checks below. Before production deployment, the network boundary must still:

1. Resolve A and AAAA records using a controlled resolver.
2. Pass the complete answer set through the current address-set validator and reject the request if any returned address is not globally routable under the crawler's explicit address policy.
3. Pin one vetted IP address for the actual socket connection; do not resolve the hostname again implicitly during connect.
4. Preserve the original hostname for HTTP Host and TLS SNI/certificate validation.
5. Revalidate and pin every redirect target, with a small redirect-count ceiling.
6. Reject redirects to different schemes when policy disallows them, and never forward credentials or cookies.
7. Enforce connect, header, total-transfer and decompressed-body time/size limits.
8. Apply the same policy to sitemap URLs, extracted links, retries, and conditional requests.

The fetcher must not have access to cloud metadata services, loopback services, private network ranges, or arbitrary proxy configuration. Network-level egress controls should independently enforce the same restrictions.

## Explicitly not implemented yet

- operating-system/container egress restrictions independently blocking private, loopback, link-local and metadata destinations
- production DNS resolver monitoring and controlled integration tests
- sitemap document parsing and recursive sitemap discovery
- production queue integration and durable scheduler state
- HTML extraction and document-type sandboxing

No network requests are made by the current crate. Luo Search must not claim public-web crawling or search results are live until those components are implemented, deployed, and tested.


## Resolving document references

`resolve_crawl_reference(final_response_url, raw_reference)` resolves a raw link or canonical candidate against the final response URL and then runs the same HTTP(S), credential, host, and IP-literal validation as a direct crawl target. It rejects unsupported schemes and unsafe destinations after resolution. This is still only URL-level validation: the future network fetcher must validate the complete DNS answer set, pin a vetted IP for the connection, preserve the original hostname for TLS SNI/Host, and repeat the process after redirects.


## DNS-pinned connection planning

`validate_resolved_addresses_for_host(hostname, answers)` validates the complete A/AAAA answer set and binds it to the normalized queried hostname. Mixed public/private answer sets are rejected. `plan_pinned_connection(target, answers)` refuses a hostname mismatch, chooses one vetted address, and exposes the exact IP, port, HTTP Host authority, and TLS server name required by a transport adapter. The adapter must connect directly to the selected IP without a second DNS lookup, send the original hostname as HTTP authority, and verify TLS certificates for that hostname. For IP-literal URLs, the answer set must contain the exact literal address and certificate verification must use the IP identity rather than DNS SNI.

This is a connection contract and policy primitive, not a network implementation. No socket or TLS connection is opened by this crate yet.


## Bounded HTTP response handling

Before a response body is accepted, `inspect_fetch_response` validates the status class, bounds parsed header count and aggregate header bytes, rejects control characters and malformed names, rejects conflicting `Content-Length` values, rejects `Transfer-Encoding` ambiguity and compressed content encodings, and requires exactly one bounded `Location` for supported redirects. It accepts only HTTP 200 page responses and redirect statuses 301/302/303/307/308; partial-content responses are not accepted by the crawler ingestion path. `ResponseBodyBudget` separately enforces the byte ceiling while streaming, so a missing or dishonest `Content-Length` cannot bypass the body limit. The HTTP adapter must call `record_chunk` before retaining each received chunk and stop immediately on error.

These are response-policy primitives, not an HTTP parser or network fetcher. Header parsing, TLS verification, redirect re-resolution and pinned socket connection remain responsibilities of the future transport adapter.


## Luo Fetch transport

The new `luo_fetch` crate implements a single-hop HTTPS fetch path. It resolves hostnames with Tokio, validates the entire returned A/AAAA set, binds the set to the queried hostname, selects a vetted IP, and configures reqwest's per-host address override so the socket connects to that IP while the URL hostname remains the TLS certificate identity and HTTP authority. Environment proxies are disabled to prevent proxy-side DNS resolution from bypassing the pin. Automatic redirects are disabled; `fetch_with_redirects` routes each Location through `RedirectTracker` and calls `fetch_once` again, forcing fresh DNS validation and pinning for every hop. Response headers are inspected before body consumption, content compression is not accepted, exactly one explicit HTML/XHTML content type is required for page responses (and exactly one text/plain type for robots responses), duplicate or missing content-type headers are rejected, and streamed bytes are counted against a hard limit.

The transport uses Rustls certificate verification and does not disable certificate validation. It does not forward cookies or authorization headers between hops. Current limits default to 2 MiB response bodies, 8 seconds for connection/DNS resolution, and 20 seconds for the request. The implementation is newly added and still requires CI plus controlled local HTTPS integration tests (trusted test CA, untrusted CA, hostname mismatch, redirect re-resolution, oversized/chunked bodies and cancellation) before it should be treated as production-ready; no broad web crawl or search index service is deployed yet.
