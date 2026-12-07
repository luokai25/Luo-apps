# Luo Crawler — URL safety boundary

## Current implementation

The `luo_crawler` Rust crate starts with a pure URL-validation boundary. It uses the maintained Rust `url` parser for WHATWG-style parsing and canonicalization rather than attempting to parse authorities with string splitting.

The validator currently:

- accepts only HTTP and HTTPS URLs;
- rejects embedded username/password credentials;
- rejects local-only hostnames and single-label names;
- rejects loopback, private, shared-address, link-local, documentation, benchmarking, multicast, reserved, and broadcast IPv4 literals;
- validates complete DNS answer sets and rejects mixed public/private A/AAAA answers (the resolver and pinned connector are still not implemented);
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

## Important limitation: this is not the complete SSRF defense

A hostname that looks public can resolve to a private address. DNS can also change between validation and connection (DNS rebinding). Therefore this validator MUST NOT be treated as permission to connect directly.

Before a production fetcher is enabled, its network boundary must:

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

- DNS resolution and socket-level address pinning
- HTTP client / fetcher
- HTTP client / fetcher and socket-level redirect execution
- sitemap document parsing and recursive sitemap discovery
- production queue integration and durable scheduler state
- HTML extraction and document-type sandboxing

No network requests are made by the current crate. Luo Search must not claim public-web crawling or search results are live until those components are implemented, deployed, and tested.


## Resolving document references

`resolve_crawl_reference(final_response_url, raw_reference)` resolves a raw link or canonical candidate against the final response URL and then runs the same HTTP(S), credential, host, and IP-literal validation as a direct crawl target. It rejects unsupported schemes and unsafe destinations after resolution. This is still only URL-level validation: the future network fetcher must validate the complete DNS answer set, pin a vetted IP for the connection, preserve the original hostname for TLS SNI/Host, and repeat the process after redirects.
