//! Security-first policy and transport primitives for the first-party Luo Search crawler.
//!
//! This crate provides URL/robots policy, bounded scheduling and crawl budgets, DNS answer
//! validation, pinned-connection planning, redirect tracking, and bounded HTTP response
//! inspection. The `luo_fetch` crate performs HTTPS transport using these primitives.
//! A crawl coordinator must still enforce robots policy and scheduler/budget decisions before
//! every request, and must pass each redirect through `RedirectTracker` before the next hop.

use std::collections::{HashMap, HashSet};
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};
use url::{Host, Url};

const MAX_URL_BYTES: usize = 8_192;
const MAX_HOST_BYTES: usize = 253;

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum UrlSafetyError {
    Empty,
    TooLong,
    InvalidUrl,
    UnsupportedScheme,
    CredentialsNotAllowed,
    MissingHost,
    UnsafeHost,
    InvalidPort,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct CrawlerTarget {
    canonical_url: String,
    host: String,
    port: u16,
    is_https: bool,
}

impl CrawlerTarget {
    pub fn canonical_url(&self) -> &str {
        &self.canonical_url
    }
    pub fn host(&self) -> &str {
        &self.host
    }
    pub fn port(&self) -> u16 {
        self.port
    }
    pub fn is_https(&self) -> bool {
        self.is_https
    }
}

/// Parse and canonicalize an HTTP(S) URL while rejecting local and non-public IP literals.
///
/// This is only the first SSRF barrier. DNS answers must be checked and pinned by the
/// network layer; validating a hostname string alone cannot prevent DNS rebinding.
pub fn validate_crawl_url(input: &str) -> Result<CrawlerTarget, UrlSafetyError> {
    if input.trim().is_empty() {
        return Err(UrlSafetyError::Empty);
    }
    if input.len() > MAX_URL_BYTES {
        return Err(UrlSafetyError::TooLong);
    }
    if input.chars().any(char::is_control) {
        return Err(UrlSafetyError::InvalidUrl);
    }

    let mut url = Url::parse(input).map_err(|_| UrlSafetyError::InvalidUrl)?;
    let is_https = match url.scheme() {
        "https" => true,
        "http" => false,
        _ => return Err(UrlSafetyError::UnsupportedScheme),
    };
    if !url.username().is_empty() || url.password().is_some() {
        return Err(UrlSafetyError::CredentialsNotAllowed);
    }

    let host = url.host().ok_or(UrlSafetyError::MissingHost)?;
    let host_string = match host {
        Host::Domain(domain) => {
            if domain.len() > MAX_HOST_BYTES || !is_public_domain_candidate(domain) {
                return Err(UrlSafetyError::UnsafeHost);
            }
            domain.to_ascii_lowercase()
        }
        Host::Ipv4(address) => {
            if !is_public_ipv4(address) {
                return Err(UrlSafetyError::UnsafeHost);
            }
            address.to_string()
        }
        Host::Ipv6(address) => {
            if !is_public_ipv6(address) {
                return Err(UrlSafetyError::UnsafeHost);
            }
            format!("[{address}]")
        }
    };

    let port = url
        .port_or_known_default()
        .ok_or(UrlSafetyError::InvalidPort)?;
    // Fragments are client-side only and must not create distinct crawl targets.
    url.set_fragment(None);

    Ok(CrawlerTarget {
        canonical_url: url.to_string(),
        host: host_string,
        port,
        is_https,
    })
}

/// Resolve an untrusted document reference against the final response URL,
/// then apply the crawler's URL-level safety policy. This does not resolve DNS;
/// the eventual fetcher must still validate and pin every DNS answer.
pub fn resolve_crawl_reference(
    final_response_url: &str,
    raw_reference: &str,
) -> Result<CrawlerTarget, UrlSafetyError> {
    if raw_reference.trim().is_empty() {
        return Err(UrlSafetyError::Empty);
    }
    if raw_reference.len() > MAX_URL_BYTES {
        return Err(UrlSafetyError::TooLong);
    }
    if raw_reference.chars().any(char::is_control) {
        return Err(UrlSafetyError::InvalidUrl);
    }
    let base = validate_crawl_url(final_response_url)?;
    let base = Url::parse(base.canonical_url()).map_err(|_| UrlSafetyError::InvalidUrl)?;
    let resolved = base
        .join(raw_reference)
        .map_err(|_| UrlSafetyError::InvalidUrl)?;
    validate_crawl_url(resolved.as_str())
}

fn is_public_domain_candidate(domain: &str) -> bool {
    let domain = domain.trim_end_matches('.');
    if domain.is_empty() || !domain.contains('.') {
        return false;
    }
    let lower = domain.to_ascii_lowercase();
    !(lower == "localhost"
        || lower.ends_with(".localhost")
        || lower.ends_with(".local")
        || lower.ends_with(".internal")
        || lower.ends_with(".lan")
        || lower.ends_with(".home")
        || lower.ends_with(".test")
        || lower.ends_with(".example")
        || lower.ends_with(".invalid"))
}

fn is_public_ipv4(ip: Ipv4Addr) -> bool {
    let [a, b, c, _] = ip.octets();
    // Conservative deny-list: special-use, private, shared, loopback, link-local,
    // documentation, benchmarking, multicast, reserved and broadcast ranges.
    !(a == 0
        || a == 10
        || (a == 100 && (64..=127).contains(&b))
        || a == 127
        || (a == 169 && b == 254)
        || (a == 172 && (16..=31).contains(&b))
        || (a == 192 && b == 0 && c == 0)
        || (a == 192 && b == 0 && c == 2)
        || (a == 192 && b == 88 && c == 99)
        || (a == 192 && b == 168)
        || (a == 198 && (b == 18 || b == 19))
        || (a == 198 && b == 51 && c == 100)
        || (a == 203 && b == 0 && c == 113)
        || a >= 224)
}

fn is_public_ipv6(ip: Ipv6Addr) -> bool {
    let segments = ip.segments();
    // Accept only the currently allocated global-unicast 2000::/3 space, then
    // remove special-purpose and transition ranges from that broad allocation.
    if segments[0] & 0xe000 != 0x2000 {
        return false;
    }
    if segments[0] == 0x2001
        && (
            segments[1] == 0x0db8 // documentation
        || segments[1] == 0x0000 // Teredo / special transition space
        || (segments[1] == 0x0002 && segments[2] == 0) // benchmarking
        || segments[1] == 0x0010 // ORCHID
        || segments[1] == 0x0020
            // ORCHIDv2
        )
    {
        return false;
    }
    if segments[0] == 0x2002 {
        return false;
    } // 6to4 embeds an IPv4 address
    if let Some(mapped) = ip.to_ipv4() {
        return is_public_ipv4(mapped);
    }
    true
}

const MAX_ROBOTS_BYTES: usize = 512 * 1024;
const MAX_ROBOTS_RULES: usize = 10_000;
const MAX_SITEMAPS: usize = 20;
const MAX_ROBOTS_LINE_BYTES: usize = 2_048;
const MAX_SCHEDULED_HOSTS: usize = 4_096;
const MAX_SCHEDULER_HOST_BYTES: usize = 253;
const MAX_BUDGET_HOSTS: usize = 4_096;

#[derive(Clone, Debug, PartialEq, Eq)]
struct RobotsRule {
    allow: bool,
    pattern: String,
}

#[derive(Clone, Debug, Default)]
struct RobotsGroup {
    agents: Vec<String>,
    rules: Vec<RobotsRule>,
    crawl_delay_ms: Option<u64>,
}

/// The selected robots.txt policy for Luo's declared crawler user-agent.
/// A missing or non-matching group follows the robots standard's default-allow behavior.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct RobotsPolicy {
    rules: Vec<RobotsRule>,
    crawl_delay_ms: Option<u64>,
    sitemaps: Vec<String>,
    deny_all: bool,
}

impl RobotsPolicy {
    pub fn parse(body: &str, crawler_product_token: &str) -> Self {
        // An oversized or misconfigured robots policy must fail closed. Treating
        // an unreadable policy as allow-all could cause the crawler to ignore site rules.
        if body.len() > MAX_ROBOTS_BYTES || crawler_product_token.trim().is_empty() {
            return Self {
                deny_all: true,
                ..Self::default()
            };
        }

        let crawler = crawler_product_token.trim().to_ascii_lowercase();
        let mut groups: Vec<RobotsGroup> = Vec::new();
        let mut current: Option<RobotsGroup> = None;
        let mut sitemaps = Vec::new();

        for raw_line in body.lines() {
            if raw_line.len() > MAX_ROBOTS_LINE_BYTES {
                continue;
            }
            let line = raw_line.split('#').next().unwrap_or("").trim();
            if line.is_empty() {
                continue;
            }
            let Some((name, value)) = line.split_once(':') else {
                continue;
            };
            let name = name.trim().to_ascii_lowercase();
            let value = value.trim();
            if value.is_empty() && name != "disallow" && name != "allow" {
                continue;
            }

            if name == "sitemap" {
                if sitemaps.len() < MAX_SITEMAPS {
                    if let Ok(target) = validate_crawl_url(value) {
                        let canonical = target.canonical_url().to_owned();
                        if !sitemaps.contains(&canonical) {
                            sitemaps.push(canonical);
                        }
                    }
                }
                continue;
            }

            if name == "user-agent" {
                if let Some(group) = current.as_mut() {
                    if !group.rules.is_empty() || group.crawl_delay_ms.is_some() {
                        groups.push(current.take().unwrap_or_default());
                    }
                }
                let group = current.get_or_insert_with(RobotsGroup::default);
                if !value.is_empty() {
                    let agent = value.to_ascii_lowercase();
                    if !group.agents.contains(&agent) {
                        group.agents.push(agent);
                    }
                }
                continue;
            }

            let Some(group) = current.as_mut() else {
                continue;
            };
            match name.as_str() {
                "allow" | "disallow" => {
                    if !value.is_empty()
                        && group.rules.len() < MAX_ROBOTS_RULES
                        && value.starts_with('/')
                    {
                        group.rules.push(RobotsRule {
                            allow: name == "allow",
                            pattern: value.to_owned(),
                        });
                    }
                }
                "crawl-delay" => {
                    if let Ok(seconds) = value.parse::<f64>() {
                        if seconds.is_finite() && (0.0..=3_600.0).contains(&seconds) {
                            group.crawl_delay_ms = Some((seconds * 1_000.0).ceil() as u64);
                        }
                    }
                }
                _ => {}
            }
        }
        if let Some(group) = current {
            groups.push(group);
        }

        let mut best_specificity: Option<usize> = None;
        let mut selected = Vec::new();
        for group in groups {
            let specificity = group
                .agents
                .iter()
                .filter_map(|agent| {
                    if agent == "*" {
                        Some(0)
                    } else if crawler.starts_with(agent) {
                        Some(agent.len())
                    } else {
                        None
                    }
                })
                .max();
            let Some(specificity) = specificity else {
                continue;
            };
            match best_specificity {
                None => {
                    best_specificity = Some(specificity);
                    selected.push(group);
                }
                Some(best) if specificity > best => {
                    best_specificity = Some(specificity);
                    selected.clear();
                    selected.push(group);
                }
                Some(best) if specificity == best => selected.push(group),
                _ => {}
            }
        }

        let mut policy = Self {
            sitemaps,
            ..Self::default()
        };
        for group in selected {
            policy.rules.extend(group.rules);
            if let Some(delay) = group.crawl_delay_ms {
                policy.crawl_delay_ms = Some(policy.crawl_delay_ms.unwrap_or(0).max(delay));
            }
        }
        policy
    }

    /// Check a canonical HTTP(S) URL against the selected robots rules.
    /// The most specific matching rule wins; Allow wins ties.
    pub fn can_fetch(&self, url: &str) -> bool {
        if self.deny_all {
            return false;
        }
        let Ok(target) = validate_crawl_url(url) else {
            return false;
        };
        let Ok(url) = Url::parse(target.canonical_url()) else {
            return false;
        };
        if !matches!(url.scheme(), "http" | "https") || url.host().is_none() {
            return false;
        }
        let mut request_path = url.path().to_owned();
        if let Some(query) = url.query() {
            request_path.push('?');
            request_path.push_str(query);
        }

        let mut winning: Option<(usize, bool)> = None;
        for rule in &self.rules {
            if !robots_pattern_matches(&rule.pattern, &request_path) {
                continue;
            }
            let specificity = rule
                .pattern
                .chars()
                .filter(|character| *character != '*' && *character != '$')
                .count();
            match winning {
                None => winning = Some((specificity, rule.allow)),
                Some((best, allowed))
                    if specificity > best || (specificity == best && rule.allow && !allowed) =>
                {
                    winning = Some((specificity, rule.allow));
                }
                _ => {}
            }
        }
        winning.map(|(_, allowed)| allowed).unwrap_or(true)
    }

    pub fn crawl_delay_ms(&self) -> Option<u64> {
        self.crawl_delay_ms
    }
    pub fn sitemaps(&self) -> &[String] {
        &self.sitemaps
    }
    /// Whether parsing deliberately produced a deny-all policy because the
    /// robots document or crawler identity could not be safely interpreted.
    pub fn is_deny_all(&self) -> bool {
        self.deny_all
    }
}

fn robots_pattern_matches(pattern: &str, path: &str) -> bool {
    if path.len() > MAX_URL_BYTES {
        return false;
    }
    let anchored = pattern.ends_with('$');
    let raw_pattern = if anchored {
        &pattern[..pattern.len() - 1]
    } else {
        pattern
    };
    // Unanchored rules are prefix matches, represented as a full glob with an implicit trailing '*'.
    // This greedy wildcard matcher is linear-time and avoids attacker-controlled DP allocations.
    let mut tokens = raw_pattern.as_bytes().to_vec();
    if !anchored {
        tokens.push(b'*');
    }

    let text = path.as_bytes();
    let mut token_index = 0usize;
    let mut text_index = 0usize;
    let mut last_star = None;
    let mut star_text_index = 0usize;

    while text_index < text.len() {
        if token_index < tokens.len()
            && (tokens[token_index] == b'*' || tokens[token_index] == text[text_index])
        {
            if tokens[token_index] == b'*' {
                last_star = Some(token_index);
                token_index += 1;
                star_text_index = text_index;
            } else {
                token_index += 1;
                text_index += 1;
            }
        } else if let Some(star_index) = last_star {
            star_text_index += 1;
            text_index = star_text_index;
            token_index = star_index + 1;
        } else {
            return false;
        }
    }

    while token_index < tokens.len() && tokens[token_index] == b'*' {
        token_index += 1;
    }
    token_index == tokens.len()
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum DnsSafetyError {
    NoAddresses,
    UnsafeAddress,
    HostMismatch,
}

/// A fully validated DNS answer set. The eventual connector must choose one address
/// from this set and pin that exact IP for the socket; it must not resolve again.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ResolvedAddressSet {
    hostname: Option<String>,
    addresses: Vec<IpAddr>,
}

impl ResolvedAddressSet {
    pub fn addresses(&self) -> &[IpAddr] {
        &self.addresses
    }
    pub fn primary(&self) -> Option<IpAddr> {
        self.addresses.first().copied()
    }
}

/// Validate every A/AAAA answer, not merely the first one. Mixed public/private
/// answers are rejected so resolver ordering cannot bypass the SSRF policy.
pub fn validate_resolved_addresses(
    answers: impl IntoIterator<Item = IpAddr>,
) -> Result<ResolvedAddressSet, DnsSafetyError> {
    let mut addresses: Vec<IpAddr> = answers.into_iter().collect();
    if addresses.is_empty() {
        return Err(DnsSafetyError::NoAddresses);
    }
    if addresses.iter().any(|address| !is_public_ip(*address)) {
        return Err(DnsSafetyError::UnsafeAddress);
    }
    addresses.sort();
    addresses.dedup();
    Ok(ResolvedAddressSet {
        hostname: None,
        addresses,
    })
}

/// Validate and bind a complete answer set to the exact hostname queried.
pub fn validate_resolved_addresses_for_host(
    hostname: &str,
    answers: impl IntoIterator<Item = IpAddr>,
) -> Result<ResolvedAddressSet, DnsSafetyError> {
    let normalized = hostname.trim_end_matches('.').to_ascii_lowercase();
    if normalized.is_empty() || normalized.chars().any(char::is_control) || normalized.contains('/')
    {
        return Err(DnsSafetyError::HostMismatch);
    }
    let mut validated = validate_resolved_addresses(answers)?;
    validated.hostname = Some(normalized);
    Ok(validated)
}

/// Immutable connection instructions from a validated URL and complete vetted DNS set.
/// A transport MUST connect to connect_ip directly, never resolve the hostname again.
/// HTTPS must verify the certificate against tls_server_name (or the IP identity
/// for an IP-literal URL).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PinnedConnectionPlan {
    url: String,
    connect_ip: IpAddr,
    port: u16,
    host_header: String,
    tls_server_name: Option<String>,
    use_tls: bool,
}

impl PinnedConnectionPlan {
    pub fn url(&self) -> &str {
        &self.url
    }
    pub fn connect_ip(&self) -> IpAddr {
        self.connect_ip
    }
    pub fn port(&self) -> u16 {
        self.port
    }
    pub fn host_header(&self) -> &str {
        &self.host_header
    }
    pub fn tls_server_name(&self) -> Option<&str> {
        self.tls_server_name.as_deref()
    }
    pub fn use_tls(&self) -> bool {
        self.use_tls
    }
}

const MAX_RESPONSE_HEADER_COUNT: usize = 64;
const MAX_RESPONSE_HEADER_BYTES: usize = 32 * 1024;
const MAX_REDIRECT_LOCATION_BYTES: usize = 8_192;

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum FetchResponseError {
    InvalidStatus,
    InvalidHeader,
    TooManyHeaders,
    HeadersTooLarge,
    ConflictingContentLength,
    InvalidContentLength,
    BodyTooLarge,
    UnsupportedContentEncoding,
    AmbiguousTransferEncoding,
    MissingRedirectLocation,
    InvalidRedirectLocation,
    InvalidBodyLimit,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct FetchResponseMetadata {
    content_length: Option<u64>,
    content_type: Option<String>,
    redirect_location: Option<String>,
    chunked: bool,
}

impl FetchResponseMetadata {
    pub fn content_length(&self) -> Option<u64> {
        self.content_length
    }
    pub fn content_type(&self) -> Option<&str> {
        self.content_type.as_deref()
    }
    pub fn redirect_location(&self) -> Option<&str> {
        self.redirect_location.as_deref()
    }
    pub fn is_chunked(&self) -> bool {
        self.chunked
    }
}

fn is_valid_header_name(name: &str) -> bool {
    !name.is_empty()
        && name
            .bytes()
            .all(|byte| byte.is_ascii_alphanumeric() || b"!#$%&'*+-.^_`|~".contains(&byte))
}

/// Validate already-parsed HTTP response metadata before accepting a response body.
/// The transport must enforce the returned limit while streaming; Content-Length alone
/// is not trusted as a body-size bound.
pub fn inspect_fetch_response(
    status: u16,
    headers: &[(&str, &str)],
    max_body_bytes: u64,
) -> Result<FetchResponseMetadata, FetchResponseError> {
    if max_body_bytes == 0 {
        return Err(FetchResponseError::InvalidBodyLimit);
    }
    let is_redirect = matches!(status, 301 | 302 | 303 | 307 | 308);
    let is_robots_unavailable = matches!(status, 404 | 410) || (500..=599).contains(&status);
    if status != 200 && !is_redirect && !is_robots_unavailable {
        return Err(FetchResponseError::InvalidStatus);
    }
    if headers.len() > MAX_RESPONSE_HEADER_COUNT {
        return Err(FetchResponseError::TooManyHeaders);
    }

    let mut total_header_bytes = 0usize;
    let mut content_length: Option<u64> = None;
    let mut content_type: Option<String> = None;
    let mut redirect_location: Option<String> = None;
    let mut transfer_encoding: Option<String> = None;

    for (name, value) in headers {
        if !is_valid_header_name(name) || value.chars().any(|ch| ch.is_control() && ch != '\t') {
            return Err(FetchResponseError::InvalidHeader);
        }
        total_header_bytes = total_header_bytes
            .checked_add(name.len())
            .and_then(|size| size.checked_add(value.len()))
            .ok_or(FetchResponseError::HeadersTooLarge)?;
        if total_header_bytes > MAX_RESPONSE_HEADER_BYTES {
            return Err(FetchResponseError::HeadersTooLarge);
        }

        let value = value.trim();
        match name.to_ascii_lowercase().as_str() {
            "content-length" => {
                if value.is_empty() || !value.bytes().all(|byte| byte.is_ascii_digit()) {
                    return Err(FetchResponseError::InvalidContentLength);
                }
                let parsed = value
                    .parse::<u64>()
                    .map_err(|_| FetchResponseError::InvalidContentLength)?;
                if content_length.is_some_and(|existing| existing != parsed) {
                    return Err(FetchResponseError::ConflictingContentLength);
                }
                content_length = Some(parsed);
            }
            "content-type" => {
                if content_type.is_none() && !value.is_empty() {
                    content_type = Some(value.chars().take(256).collect());
                }
            }
            "content-encoding" => {
                if !value.eq_ignore_ascii_case("identity") {
                    return Err(FetchResponseError::UnsupportedContentEncoding);
                }
            }
            "transfer-encoding" => {
                if transfer_encoding
                    .replace(value.to_ascii_lowercase())
                    .is_some()
                {
                    return Err(FetchResponseError::AmbiguousTransferEncoding);
                }
            }
            "location" => {
                if value.is_empty()
                    || value.len() > MAX_REDIRECT_LOCATION_BYTES
                    || value.chars().any(char::is_control)
                    || redirect_location.is_some()
                {
                    return Err(FetchResponseError::InvalidRedirectLocation);
                }
                redirect_location = Some(value.to_owned());
            }
            _ => {}
        }
    }

    let chunked = match transfer_encoding.as_deref() {
        None => false,
        Some("chunked") => true,
        Some(_) => return Err(FetchResponseError::AmbiguousTransferEncoding),
    };
    if chunked && content_length.is_some() {
        return Err(FetchResponseError::AmbiguousTransferEncoding);
    }
    if content_length.is_some_and(|length| length > max_body_bytes) {
        return Err(FetchResponseError::BodyTooLarge);
    }
    if is_redirect && redirect_location.is_none() {
        return Err(FetchResponseError::MissingRedirectLocation);
    }
    if !is_redirect && redirect_location.is_some() {
        return Err(FetchResponseError::InvalidRedirectLocation);
    }

    Ok(FetchResponseMetadata {
        content_length,
        content_type,
        redirect_location,
        chunked,
    })
}

/// Enforces the hard body limit on streamed bytes, regardless of Content-Length.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ResponseBodyBudget {
    max_bytes: u64,
    received_bytes: u64,
}

impl ResponseBodyBudget {
    pub fn new(max_bytes: u64) -> Result<Self, FetchResponseError> {
        if max_bytes == 0 {
            return Err(FetchResponseError::InvalidBodyLimit);
        }
        Ok(Self {
            max_bytes,
            received_bytes: 0,
        })
    }

    pub fn received_bytes(&self) -> u64 {
        self.received_bytes
    }
    pub fn remaining_bytes(&self) -> u64 {
        self.max_bytes - self.received_bytes
    }

    pub fn record_chunk(&mut self, chunk_bytes: usize) -> Result<(), FetchResponseError> {
        let chunk_bytes =
            u64::try_from(chunk_bytes).map_err(|_| FetchResponseError::BodyTooLarge)?;
        let next = self
            .received_bytes
            .checked_add(chunk_bytes)
            .ok_or(FetchResponseError::BodyTooLarge)?;
        if next > self.max_bytes {
            return Err(FetchResponseError::BodyTooLarge);
        }
        self.received_bytes = next;
        Ok(())
    }
}

/// Bind a validated hostname to one vetted address for the future network adapter.
pub fn plan_pinned_connection(
    target: &CrawlerTarget,
    answers: &ResolvedAddressSet,
) -> Result<PinnedConnectionPlan, DnsSafetyError> {
    let is_ip_literal = target.host().starts_with('[') || target.host().parse::<IpAddr>().is_ok();
    if is_ip_literal {
        let target_ip = target
            .host()
            .trim_start_matches('[')
            .trim_end_matches(']')
            .parse::<IpAddr>()
            .map_err(|_| DnsSafetyError::HostMismatch)?;
        if !answers.addresses().contains(&target_ip) {
            return Err(DnsSafetyError::HostMismatch);
        }
    } else if answers.hostname.as_deref() != Some(target.host()) {
        return Err(DnsSafetyError::HostMismatch);
    }
    let connect_ip = answers.primary().ok_or(DnsSafetyError::NoAddresses)?;
    let default_port = if target.is_https() { 443 } else { 80 };
    let host_header = if target.port() == default_port {
        target.host().to_owned()
    } else {
        format!("{}:{}", target.host(), target.port())
    };
    Ok(PinnedConnectionPlan {
        url: target.canonical_url().to_owned(),
        connect_ip,
        port: target.port(),
        host_header,
        tls_server_name: if target.is_https() && !is_ip_literal {
            Some(target.host().to_owned())
        } else {
            None
        },
        use_tls: target.is_https(),
    })
}

fn is_public_ip(address: IpAddr) -> bool {
    match address {
        IpAddr::V4(ip) => is_public_ipv4(ip),
        IpAddr::V6(ip) => is_public_ipv6(ip),
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum RedirectError {
    InvalidStartUrl,
    InvalidLocation,
    TooManyRedirects,
    RedirectLoop,
    InsecureDowngrade,
}

/// Tracks a redirect chain and validates every destination before it can be fetched.
/// The HTTP layer must still resolve and pin the destination's DNS answers separately.
pub struct RedirectTracker {
    current: CrawlerTarget,
    max_redirects: u8,
    redirects_followed: u8,
    visited: HashSet<String>,
}

impl RedirectTracker {
    pub fn new(start_url: &str, max_redirects: u8) -> Result<Self, RedirectError> {
        if max_redirects > 10 {
            return Err(RedirectError::TooManyRedirects);
        }
        let current = validate_crawl_url(start_url).map_err(|_| RedirectError::InvalidStartUrl)?;
        let mut visited = HashSet::new();
        visited.insert(current.canonical_url().to_owned());
        Ok(Self {
            current,
            max_redirects,
            redirects_followed: 0,
            visited,
        })
    }

    pub fn current(&self) -> &CrawlerTarget {
        &self.current
    }
    pub fn redirects_followed(&self) -> u8 {
        self.redirects_followed
    }

    pub fn follow(&mut self, location: &str) -> Result<&CrawlerTarget, RedirectError> {
        if self.redirects_followed >= self.max_redirects {
            return Err(RedirectError::TooManyRedirects);
        }
        if location.trim().is_empty()
            || location.len() > MAX_URL_BYTES
            || location.chars().any(char::is_control)
        {
            return Err(RedirectError::InvalidLocation);
        }
        let base =
            Url::parse(self.current.canonical_url()).map_err(|_| RedirectError::InvalidLocation)?;
        let joined = base
            .join(location)
            .map_err(|_| RedirectError::InvalidLocation)?;
        let next =
            validate_crawl_url(joined.as_str()).map_err(|_| RedirectError::InvalidLocation)?;
        if self.current.is_https() && !next.is_https() {
            return Err(RedirectError::InsecureDowngrade);
        }
        if !self.visited.insert(next.canonical_url().to_owned()) {
            return Err(RedirectError::RedirectLoop);
        }

        self.current = next;
        self.redirects_followed += 1;
        Ok(&self.current)
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct CrawlBudgetConfig {
    pub max_pages: usize,
    pub max_pages_per_host: usize,
    pub max_page_bytes: usize,
    pub max_total_bytes: u64,
    pub max_redirects: u8,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum CrawlBudgetError {
    InvalidConfiguration,
    InvalidHost,
    HostCapacityReached,
    TotalPagesReached,
    HostPagesReached,
    PageBytesExceeded,
    TotalBytesExceeded,
    RedirectLimitReached,
}

pub struct CrawlBudget {
    config: CrawlBudgetConfig,
    pages: usize,
    total_bytes: u64,
    host_pages: HashMap<String, usize>,
}

impl CrawlBudget {
    pub fn new(config: CrawlBudgetConfig) -> Result<Self, CrawlBudgetError> {
        if config.max_pages == 0
            || config.max_pages > 1_000_000
            || config.max_pages_per_host == 0
            || config.max_pages_per_host > 10_000
            || config.max_page_bytes == 0
            || config.max_page_bytes > 50 * 1024 * 1024
            || config.max_total_bytes == 0
            || config.max_total_bytes > 10 * 1024 * 1024 * 1024
            || config.max_redirects > 10
        {
            return Err(CrawlBudgetError::InvalidConfiguration);
        }
        Ok(Self {
            config,
            pages: 0,
            total_bytes: 0,
            host_pages: HashMap::new(),
        })
    }

    /// Charge a successfully fetched page atomically against global and per-host budgets.
    pub fn record_page(&mut self, host: &str, body_bytes: usize) -> Result<(), CrawlBudgetError> {
        if !is_valid_scheduler_host(host) {
            return Err(CrawlBudgetError::InvalidHost);
        }
        if body_bytes > self.config.max_page_bytes {
            return Err(CrawlBudgetError::PageBytesExceeded);
        }
        if self.pages >= self.config.max_pages {
            return Err(CrawlBudgetError::TotalPagesReached);
        }
        let key = host.to_ascii_lowercase();
        let is_new_host = !self.host_pages.contains_key(&key);
        if is_new_host && self.host_pages.len() >= MAX_BUDGET_HOSTS {
            return Err(CrawlBudgetError::HostCapacityReached);
        }
        let host_count = self.host_pages.get(&key).copied().unwrap_or(0);
        if host_count >= self.config.max_pages_per_host {
            return Err(CrawlBudgetError::HostPagesReached);
        }
        let bytes = u64::try_from(body_bytes).map_err(|_| CrawlBudgetError::TotalBytesExceeded)?;
        let new_total = self
            .total_bytes
            .checked_add(bytes)
            .ok_or(CrawlBudgetError::TotalBytesExceeded)?;
        if new_total > self.config.max_total_bytes {
            return Err(CrawlBudgetError::TotalBytesExceeded);
        }

        self.pages += 1;
        self.total_bytes = new_total;
        *self.host_pages.entry(key).or_default() += 1;
        Ok(())
    }

    /// Preflight page-count and host-capacity limits before opening a network request.
    /// Body-byte limits are enforced separately by the fetcher's streaming budget.
    pub fn check_page_capacity(&self, host: &str) -> Result<(), CrawlBudgetError> {
        if !is_valid_scheduler_host(host) {
            return Err(CrawlBudgetError::InvalidHost);
        }
        if self.pages >= self.config.max_pages {
            return Err(CrawlBudgetError::TotalPagesReached);
        }
        if self.remaining_total_bytes() == 0 {
            return Err(CrawlBudgetError::TotalBytesExceeded);
        }
        let key = host.to_ascii_lowercase();
        let is_new_host = !self.host_pages.contains_key(&key);
        if is_new_host && self.host_pages.len() >= MAX_BUDGET_HOSTS {
            return Err(CrawlBudgetError::HostCapacityReached);
        }
        if self.host_pages.get(&key).copied().unwrap_or(0) >= self.config.max_pages_per_host {
            return Err(CrawlBudgetError::HostPagesReached);
        }
        Ok(())
    }

    pub fn max_page_bytes(&self) -> usize {
        self.config.max_page_bytes
    }
    pub fn remaining_total_bytes(&self) -> u64 {
        self.config.max_total_bytes.saturating_sub(self.total_bytes)
    }

    pub fn check_redirects(&self, redirect_hops: u8) -> Result<(), CrawlBudgetError> {
        if redirect_hops > self.config.max_redirects {
            Err(CrawlBudgetError::RedirectLimitReached)
        } else {
            Ok(())
        }
    }

    pub fn pages(&self) -> usize {
        self.pages
    }
    pub fn total_bytes(&self) -> u64 {
        self.total_bytes
    }
    pub fn pages_for_host(&self, host: &str) -> usize {
        self.host_pages
            .get(&host.to_ascii_lowercase())
            .copied()
            .unwrap_or(0)
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SchedulerConfig {
    pub max_global_in_flight: usize,
    pub max_per_host_in_flight: usize,
    pub default_delay_ms: u64,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum SchedulerError {
    InvalidConfiguration,
    InvalidHost,
    DelayTooLong,
    HostCapacityReached,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum StartDecision {
    Started,
    WaitUntil(u64),
    AtGlobalCapacity,
    AtHostCapacity,
}

#[derive(Clone, Debug, Default)]
struct HostScheduleState {
    in_flight: usize,
    next_allowed_at_ms: u64,
    delay_ms: u64,
}

impl SchedulerConfig {
    /// Conservative starting point: one in-flight request per host and a one-second gap.
    pub fn conservative_default() -> Self {
        Self {
            max_global_in_flight: 16,
            max_per_host_in_flight: 1,
            default_delay_ms: 1_000,
        }
    }
}

/// Shared scheduler core. Reservations own an Arc to this state so their
/// Drop implementation can release capacity even if the async worker is cancelled.
#[derive(Clone)]
pub struct HostScheduler {
    inner: std::sync::Arc<std::sync::Mutex<SchedulerCore>>,
}

struct SchedulerCore {
    config: SchedulerConfig,
    global_in_flight: usize,
    hosts: HashMap<String, HostScheduleState>,
}

pub enum ReservationDecision {
    Started(SchedulerReservation),
    Deferred(StartDecision),
}

pub struct SchedulerReservation {
    inner: std::sync::Arc<std::sync::Mutex<SchedulerCore>>,
    host: String,
    released: bool,
}

impl SchedulerReservation {
    pub fn host(&self) -> &str {
        &self.host
    }

    pub fn release(mut self) -> bool {
        let released = self.release_inner();
        self.released = true;
        released
    }

    fn release_inner(&self) -> bool {
        let mut core = self
            .inner
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        let Some(state) = core.hosts.get_mut(&self.host) else {
            return false;
        };
        if state.in_flight == 0 {
            return false;
        }
        state.in_flight -= 1;
        core.global_in_flight = core.global_in_flight.saturating_sub(1);
        true
    }
}

impl Drop for SchedulerReservation {
    fn drop(&mut self) {
        if !self.released {
            let _ = self.release_inner();
            self.released = true;
        }
    }
}

fn is_valid_scheduler_host(host: &str) -> bool {
    !host.is_empty()
        && host.len() <= MAX_SCHEDULER_HOST_BYTES
        && !host
            .chars()
            .any(|character| character.is_control() || character.is_whitespace())
        && !host
            .chars()
            .any(|character| matches!(character, '/' | '?' | '#' | '@'))
}

impl HostScheduler {
    pub fn new(config: SchedulerConfig) -> Result<Self, SchedulerError> {
        if config.max_global_in_flight == 0
            || config.max_global_in_flight > 1_000
            || config.max_per_host_in_flight == 0
            || config.max_per_host_in_flight > 100
            || config.max_per_host_in_flight > config.max_global_in_flight
            || config.default_delay_ms > 3_600_000
        {
            return Err(SchedulerError::InvalidConfiguration);
        }
        Ok(Self {
            inner: std::sync::Arc::new(std::sync::Mutex::new(SchedulerCore {
                config,
                global_in_flight: 0,
                hosts: HashMap::new(),
            })),
        })
    }

    pub fn set_host_delay(&mut self, host: &str, delay_ms: u64) -> Result<(), SchedulerError> {
        if !is_valid_scheduler_host(host) {
            return Err(SchedulerError::InvalidHost);
        }
        if delay_ms > 3_600_000 {
            return Err(SchedulerError::DelayTooLong);
        }
        let mut core = self
            .inner
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        let key = host.to_ascii_lowercase();
        if !core.hosts.contains_key(&key) && core.hosts.len() >= MAX_SCHEDULED_HOSTS {
            return Err(SchedulerError::HostCapacityReached);
        }
        let default_delay = core.config.default_delay_ms;
        let state = core.hosts.entry(key).or_insert_with(|| HostScheduleState {
            delay_ms: default_delay,
            ..HostScheduleState::default()
        });
        state.delay_ms = delay_ms;
        Ok(())
    }

    pub fn try_start(&mut self, host: &str, now_ms: u64) -> Result<StartDecision, SchedulerError> {
        if !is_valid_scheduler_host(host) {
            return Err(SchedulerError::InvalidHost);
        }
        let mut core = self
            .inner
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        if core.global_in_flight >= core.config.max_global_in_flight {
            return Ok(StartDecision::AtGlobalCapacity);
        }
        let key = host.to_ascii_lowercase();
        if !core.hosts.contains_key(&key) && core.hosts.len() >= MAX_SCHEDULED_HOSTS {
            return Err(SchedulerError::HostCapacityReached);
        }
        let default_delay = core.config.default_delay_ms;
        let max_per_host = core.config.max_per_host_in_flight;
        let state = core.hosts.entry(key).or_insert_with(|| HostScheduleState {
            delay_ms: default_delay,
            ..HostScheduleState::default()
        });
        if state.in_flight >= max_per_host {
            return Ok(StartDecision::AtHostCapacity);
        }
        if now_ms < state.next_allowed_at_ms {
            return Ok(StartDecision::WaitUntil(state.next_allowed_at_ms));
        }
        state.in_flight += 1;
        state.next_allowed_at_ms = now_ms.saturating_add(state.delay_ms);
        core.global_in_flight += 1;
        Ok(StartDecision::Started)
    }

    /// Acquire a cancellation-safe reservation. Dropping the returned guard
    /// releases the host/global in-flight counters on every async exit path.
    pub fn reserve(
        &mut self,
        host: &str,
        now_ms: u64,
    ) -> Result<ReservationDecision, SchedulerError> {
        match self.try_start(host, now_ms)? {
            StartDecision::Started => Ok(ReservationDecision::Started(SchedulerReservation {
                inner: self.inner.clone(),
                host: host.to_ascii_lowercase(),
                released: false,
            })),
            deferred => Ok(ReservationDecision::Deferred(deferred)),
        }
    }

    pub fn finish(&mut self, host: &str) -> bool {
        let key = host.to_ascii_lowercase();
        let mut core = self
            .inner
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        let Some(state) = core.hosts.get_mut(&key) else {
            return false;
        };
        if state.in_flight == 0 {
            return false;
        }
        state.in_flight -= 1;
        core.global_in_flight = core.global_in_flight.saturating_sub(1);
        true
    }

    pub fn global_in_flight(&self) -> usize {
        self.inner
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
            .global_in_flight
    }

    pub fn host_in_flight(&self, host: &str) -> usize {
        self.inner
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
            .hosts
            .get(&host.to_ascii_lowercase())
            .map(|state| state.in_flight)
            .unwrap_or(0)
    }
}

/// Maximum uncompressed sitemap document size accepted by the bounded parser.
pub const MAX_SITEMAP_BYTES: usize = 2 * 1024 * 1024;
/// Maximum number of locations accepted from one sitemap document.
pub const MAX_SITEMAP_LOCATIONS: usize = 5_000;

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum SitemapError {
    TooLarge,
    InvalidUtf8,
    UnsafeXml,
    InvalidStructure,
    TooManyLocations,
    InvalidLocation,
}

/// Sitemap XML classification. Sitemap indexes contain links to child sitemap
/// documents; URL sets contain crawlable page URLs.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SitemapKind {
    Index,
    UrlSet,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ParsedSitemap {
    pub kind: SitemapKind,
    pub locations: Vec<String>,
}

/// Parse a deliberately small, safe subset of the Sitemap XML protocol.
///
/// DTDs and entity declarations are rejected (no external entity resolution).
/// Input size, location count, URL length, URL scheme and host safety are bounded.
/// The caller must still enforce the configured origin allowlist and robots rules.
pub fn parse_sitemap_xml(bytes: &[u8]) -> Result<ParsedSitemap, SitemapError> {
    if bytes.len() > MAX_SITEMAP_BYTES {
        return Err(SitemapError::TooLarge);
    }
    let xml = std::str::from_utf8(bytes).map_err(|_| SitemapError::InvalidUtf8)?;
    let upper = xml.to_ascii_uppercase();
    if upper.contains("<!DOCTYPE") || upper.contains("<!ENTITY") || upper.contains("<!ELEMENT") {
        return Err(SitemapError::UnsafeXml);
    }
    if xml
        .chars()
        .any(|ch| ch == '\0' || (ch.is_control() && !matches!(ch, '\n' | '\r' | '\t')))
    {
        return Err(SitemapError::UnsafeXml);
    }

    // Ignore the XML declaration and comments when identifying the document root.
    let root_tag = xml
        .split('<')
        .skip(1)
        .find(|candidate| !candidate.starts_with('?') && !candidate.starts_with('!'))
        .and_then(|candidate| candidate.split('>').next())
        .ok_or(SitemapError::InvalidStructure)?
        .trim();
    let kind = if root_tag.starts_with("sitemapindex") || root_tag.ends_with(":sitemapindex") {
        SitemapKind::Index
    } else if root_tag.starts_with("urlset") || root_tag.ends_with(":urlset") {
        SitemapKind::UrlSet
    } else {
        return Err(SitemapError::InvalidStructure);
    };

    let mut locations = Vec::new();
    let mut seen_locations = HashSet::new();
    let mut cursor = 0usize;
    while let Some(relative_start) = xml[cursor..].find('<') {
        let start = cursor + relative_start;
        let Some(relative_end) = xml[start..].find('>') else {
            return Err(SitemapError::InvalidStructure);
        };
        let end = start + relative_end;
        let tag = xml[start + 1..end].trim();
        let is_loc = tag == "loc" || tag.ends_with(":loc");
        if is_loc {
            let close = if tag == "loc" {
                "</loc>"
            } else {
                let prefix = tag.trim_end_matches("loc");
                // Match the same namespace prefix as the opening element.
                let closing = format!("</{prefix}loc>");
                let Some(relative_close) = xml[end + 1..].find(&closing) else {
                    return Err(SitemapError::InvalidStructure);
                };
                let value = xml[end + 1..end + 1 + relative_close].trim();
                if value.contains('<') || value.contains('>') {
                    return Err(SitemapError::InvalidStructure);
                }
                let decoded = decode_sitemap_xml_text(value)?;
                let target =
                    validate_crawl_url(&decoded).map_err(|_| SitemapError::InvalidLocation)?;
                if !target.is_https() {
                    return Err(SitemapError::InvalidLocation);
                }
                let canonical = target.canonical_url().to_owned();
                if seen_locations.insert(canonical.clone()) {
                    if locations.len() >= MAX_SITEMAP_LOCATIONS {
                        return Err(SitemapError::TooManyLocations);
                    }
                    locations.push(canonical);
                }
                cursor = end + 1 + relative_close + closing.len();
                continue;
            };
            let Some(relative_close) = xml[end + 1..].find(close) else {
                return Err(SitemapError::InvalidStructure);
            };
            let value = xml[end + 1..end + 1 + relative_close].trim();
            if value.contains('<') || value.contains('>') {
                return Err(SitemapError::InvalidStructure);
            }
            let decoded = decode_sitemap_xml_text(value)?;
            let target = validate_crawl_url(&decoded).map_err(|_| SitemapError::InvalidLocation)?;
            if !target.is_https() {
                return Err(SitemapError::InvalidLocation);
            }
            let canonical = target.canonical_url().to_owned();
            if seen_locations.insert(canonical.clone()) {
                if locations.len() >= MAX_SITEMAP_LOCATIONS {
                    return Err(SitemapError::TooManyLocations);
                }
                locations.push(canonical);
            }
            cursor = end + 1 + relative_close + close.len();
        } else {
            cursor = end + 1;
        }
    }
    Ok(ParsedSitemap { kind, locations })
}

fn decode_sitemap_xml_text(value: &str) -> Result<String, SitemapError> {
    let mut decoded = String::with_capacity(value.len());
    let mut rest = value;
    while let Some(index) = rest.find('&') {
        decoded.push_str(&rest[..index]);
        let entity_start = index + 1;
        let Some(end) = rest[entity_start..].find(';') else {
            return Err(SitemapError::InvalidStructure);
        };
        let entity = &rest[entity_start..entity_start + end];
        let character = match entity {
            "amp" => '&',
            "lt" => '<',
            "gt" => '>',
            "quot" => '"',
            "apos" => '\'',
            value if value.starts_with("#x") || value.starts_with("#X") => char::from_u32(
                u32::from_str_radix(&value[2..], 16).map_err(|_| SitemapError::InvalidStructure)?,
            )
            .ok_or(SitemapError::InvalidStructure)?,
            value if value.starts_with('#') => char::from_u32(
                value[1..]
                    .parse::<u32>()
                    .map_err(|_| SitemapError::InvalidStructure)?,
            )
            .ok_or(SitemapError::InvalidStructure)?,
            _ => return Err(SitemapError::UnsafeXml),
        };
        if character.is_control() {
            return Err(SitemapError::UnsafeXml);
        }
        decoded.push(character);
        rest = &rest[entity_start + end + 1..];
    }
    decoded.push_str(rest);
    Ok(decoded)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn redirect_tracker_resolves_relative_locations_and_tracks_chain() {
        let mut tracker = RedirectTracker::new("https://example.com/a/start", 3).unwrap();
        let next = tracker.follow("../next").unwrap();
        assert_eq!(next.canonical_url(), "https://example.com/next");
        assert_eq!(tracker.redirects_followed(), 1);
        let next = tracker.follow("https://other.example.com/path").unwrap();
        assert_eq!(next.host(), "other.example.com");
        assert_eq!(tracker.redirects_followed(), 2);
    }

    #[test]
    fn redirect_tracker_rejects_downgrades_credentials_and_local_targets() {
        let mut tracker = RedirectTracker::new("https://example.com/", 3).unwrap();
        assert_eq!(
            tracker.follow("http://example.com/plain"),
            Err(RedirectError::InsecureDowngrade)
        );
        assert_eq!(
            tracker.follow("https://user:pass@example.com/"),
            Err(RedirectError::InvalidLocation)
        );
        assert_eq!(
            tracker.follow("http://127.0.0.1/"),
            Err(RedirectError::InvalidLocation)
        );
        assert_eq!(tracker.redirects_followed(), 0);
    }

    #[test]
    fn redirect_tracker_detects_loops_and_enforces_hop_limit() {
        let mut tracker = RedirectTracker::new("https://example.com/start", 1).unwrap();
        assert_eq!(tracker.follow("/start"), Err(RedirectError::RedirectLoop));
        assert_eq!(
            tracker.follow("/next").unwrap().canonical_url(),
            "https://example.com/next"
        );
        assert_eq!(
            tracker.follow("/last"),
            Err(RedirectError::TooManyRedirects)
        );
    }

    #[test]
    fn redirect_tracker_rejects_unsafe_start_and_excessive_configuration() {
        assert!(matches!(
            RedirectTracker::new("file:///etc/passwd", 2),
            Err(RedirectError::InvalidStartUrl)
        ));
        assert_eq!(
            RedirectTracker::new("https://example.com/", 11).err(),
            Some(RedirectError::TooManyRedirects)
        );
    }

    #[test]
    fn response_guard_accepts_bounded_html_and_records_metadata() {
        let metadata = inspect_fetch_response(
            200,
            &[
                ("Content-Type", "text/html; charset=utf-8"),
                ("Content-Length", "120"),
            ],
            1_024,
        )
        .unwrap();
        assert_eq!(metadata.content_length(), Some(120));
        assert_eq!(metadata.content_type(), Some("text/html; charset=utf-8"));
        assert!(!metadata.is_chunked());
    }

    #[test]
    fn response_guard_classifies_robots_missing_and_unreachable_statuses() {
        assert!(inspect_fetch_response(404, &[], 1_024).is_ok());
        assert!(inspect_fetch_response(410, &[], 1_024).is_ok());
        assert!(inspect_fetch_response(503, &[], 1_024).is_ok());
        assert_eq!(
            inspect_fetch_response(403, &[], 1_024),
            Err(FetchResponseError::InvalidStatus),
        );
    }

    #[test]
    fn response_guard_requires_safe_redirect_location() {
        let metadata = inspect_fetch_response(302, &[("Location", "/next")], 1_024).unwrap();
        assert_eq!(metadata.redirect_location(), Some("/next"));
        assert_eq!(
            inspect_fetch_response(302, &[], 1_024),
            Err(FetchResponseError::MissingRedirectLocation)
        );
        assert_eq!(
            inspect_fetch_response(200, &[("Location", "/unexpected")], 1_024),
            Err(FetchResponseError::InvalidRedirectLocation)
        );
    }

    #[test]
    fn response_guard_rejects_ambiguous_or_oversized_metadata() {
        assert_eq!(
            inspect_fetch_response(
                200,
                &[("Content-Length", "20"), ("Content-Length", "21")],
                100
            ),
            Err(FetchResponseError::ConflictingContentLength)
        );
        assert_eq!(
            inspect_fetch_response(200, &[("Content-Length", "101")], 100),
            Err(FetchResponseError::BodyTooLarge)
        );
        assert_eq!(
            inspect_fetch_response(
                200,
                &[("Transfer-Encoding", "chunked"), ("Content-Length", "1")],
                100
            ),
            Err(FetchResponseError::AmbiguousTransferEncoding)
        );
        assert_eq!(
            inspect_fetch_response(200, &[("Content-Encoding", "gzip")], 100),
            Err(FetchResponseError::UnsupportedContentEncoding)
        );
        assert_eq!(
            inspect_fetch_response(206, &[], 100),
            Err(FetchResponseError::InvalidStatus)
        );
    }

    #[test]
    fn streamed_body_budget_enforces_limit_without_trusting_headers() {
        let mut budget = ResponseBodyBudget::new(5).unwrap();
        budget.record_chunk(3).unwrap();
        assert_eq!(budget.remaining_bytes(), 2);
        assert_eq!(
            budget.record_chunk(3),
            Err(FetchResponseError::BodyTooLarge)
        );
        assert_eq!(budget.received_bytes(), 3);
    }

    #[test]
    fn pinned_connection_plan_keeps_hostname_identity_and_uses_vetted_ip() {
        let target = validate_crawl_url("https://Example.com:8443/path").unwrap();
        let answers = validate_resolved_addresses_for_host(
            "example.com",
            [
                "93.184.216.34".parse::<IpAddr>().unwrap(),
                "2606:4700:4700::1111".parse::<IpAddr>().unwrap(),
            ],
        )
        .unwrap();
        let plan = plan_pinned_connection(&target, &answers).unwrap();
        assert_eq!(
            plan.connect_ip(),
            "93.184.216.34".parse::<IpAddr>().unwrap()
        );
        assert_eq!(plan.port(), 8443);
        assert_eq!(plan.host_header(), "example.com:8443");
        assert_eq!(plan.tls_server_name(), Some("example.com"));
        assert!(plan.use_tls());
    }

    #[test]
    fn pinned_connection_plan_handles_ip_literal_without_dns_sni() {
        let target = validate_crawl_url("https://93.184.216.34/").unwrap();
        let answers =
            validate_resolved_addresses(["93.184.216.34".parse::<IpAddr>().unwrap()]).unwrap();
        let plan = plan_pinned_connection(&target, &answers).unwrap();
        assert_eq!(plan.host_header(), "93.184.216.34");
        assert_eq!(plan.tls_server_name(), None);
        assert!(plan.use_tls());
    }

    #[test]
    fn pinned_connection_plan_rejects_empty_answer_set() {
        let target = validate_crawl_url("https://example.com/").unwrap();
        let answers = ResolvedAddressSet {
            hostname: Some("example.com".into()),
            addresses: Vec::new(),
        };
        assert_eq!(
            plan_pinned_connection(&target, &answers),
            Err(DnsSafetyError::NoAddresses)
        );
    }

    #[test]
    fn pinned_connection_plan_rejects_answer_sets_bound_to_another_host() {
        let target = validate_crawl_url("https://example.com/").unwrap();
        let answers = validate_resolved_addresses_for_host(
            "attacker.example",
            ["93.184.216.34".parse::<IpAddr>().unwrap()],
        )
        .unwrap();
        assert_eq!(
            plan_pinned_connection(&target, &answers),
            Err(DnsSafetyError::HostMismatch)
        );
    }

    #[test]
    fn dns_policy_accepts_only_complete_public_answer_sets() {
        let answers = [
            "93.184.216.34".parse::<IpAddr>().unwrap(),
            "2606:4700:4700::1111".parse::<IpAddr>().unwrap(),
        ];
        let validated = validate_resolved_addresses(answers).unwrap();
        assert_eq!(validated.addresses().len(), 2);
        assert_eq!(validated.primary(), Some("93.184.216.34".parse().unwrap()));
    }

    #[test]
    fn dns_policy_rejects_mixed_public_and_private_answers() {
        let answers = [
            "93.184.216.34".parse::<IpAddr>().unwrap(),
            "10.0.0.8".parse::<IpAddr>().unwrap(),
        ];
        assert_eq!(
            validate_resolved_addresses(answers),
            Err(DnsSafetyError::UnsafeAddress)
        );
    }

    #[test]
    fn dns_policy_rejects_empty_and_ipv4_mapped_private_answers() {
        assert_eq!(
            validate_resolved_addresses([]),
            Err(DnsSafetyError::NoAddresses)
        );
        let mapped = "::ffff:127.0.0.1".parse::<IpAddr>().unwrap();
        assert_eq!(
            validate_resolved_addresses([mapped]),
            Err(DnsSafetyError::UnsafeAddress)
        );
    }

    #[test]
    fn crawl_budget_preflight_rejects_exhausted_page_and_byte_limits() {
        let mut budget = CrawlBudget::new(CrawlBudgetConfig {
            max_pages: 1,
            max_pages_per_host: 1,
            max_page_bytes: 10,
            max_total_bytes: 10,
            max_redirects: 2,
        })
        .unwrap();
        assert!(budget.check_page_capacity("example.com").is_ok());
        budget.record_page("example.com", 10).unwrap();
        assert_eq!(
            budget.check_page_capacity("example.com"),
            Err(CrawlBudgetError::TotalPagesReached)
        );
        assert_eq!(budget.remaining_total_bytes(), 0);
        assert_eq!(budget.max_page_bytes(), 10);
    }

    #[test]
    fn crawl_budget_charges_only_valid_pages_and_enforces_host_limits() {
        let mut budget = CrawlBudget::new(CrawlBudgetConfig {
            max_pages: 3,
            max_pages_per_host: 1,
            max_page_bytes: 100,
            max_total_bytes: 150,
            max_redirects: 4,
        })
        .unwrap();
        budget.record_page("Example.COM", 80).unwrap();
        assert_eq!(budget.pages(), 1);
        assert_eq!(budget.total_bytes(), 80);
        assert_eq!(
            budget.record_page("example.com", 1),
            Err(CrawlBudgetError::HostPagesReached)
        );
        assert_eq!(
            budget.record_page("other.example", 101),
            Err(CrawlBudgetError::PageBytesExceeded)
        );
        budget.record_page("other.example", 70).unwrap();
        assert_eq!(
            budget.record_page("third.example", 1),
            Err(CrawlBudgetError::TotalBytesExceeded)
        );
        assert_eq!(budget.pages(), 2);
    }

    #[test]
    fn crawl_budget_rejects_invalid_hosts_and_bounds_host_tracking() {
        let mut budget = CrawlBudget::new(CrawlBudgetConfig {
            max_pages: 10_000,
            max_pages_per_host: 2,
            max_page_bytes: 100,
            max_total_bytes: 1_000_000,
            max_redirects: 2,
        })
        .unwrap();
        assert_eq!(
            budget.record_page("bad host", 1),
            Err(CrawlBudgetError::InvalidHost)
        );
        assert_eq!(
            budget.record_page("example.com/path", 1),
            Err(CrawlBudgetError::InvalidHost)
        );
        assert_eq!(budget.pages(), 0);
        for index in 0..MAX_BUDGET_HOSTS {
            let host = format!("budget-{index}.example");
            budget.record_page(&host, 1).unwrap();
        }
        assert_eq!(
            budget.record_page("one-more.example", 1),
            Err(CrawlBudgetError::HostCapacityReached)
        );
        assert_eq!(budget.pages(), MAX_BUDGET_HOSTS);
        assert_eq!(budget.record_page("budget-0.example", 1), Ok(()));
        assert_eq!(budget.pages_for_host("BUDGET-0.EXAMPLE"), 2);
    }

    #[test]
    fn crawl_budget_bounds_configuration_and_redirect_hops() {
        let invalid = CrawlBudgetConfig {
            max_pages: 0,
            max_pages_per_host: 1,
            max_page_bytes: 10,
            max_total_bytes: 10,
            max_redirects: 2,
        };
        assert_eq!(
            CrawlBudget::new(invalid).err(),
            Some(CrawlBudgetError::InvalidConfiguration)
        );
        let budget = CrawlBudget::new(CrawlBudgetConfig {
            max_pages: 10,
            max_pages_per_host: 2,
            max_page_bytes: 100,
            max_total_bytes: 500,
            max_redirects: 2,
        })
        .unwrap();
        assert!(budget.check_redirects(2).is_ok());
        assert_eq!(
            budget.check_redirects(3),
            Err(CrawlBudgetError::RedirectLimitReached)
        );
    }

    #[test]
    fn host_scheduler_enforces_delay_and_concurrency_without_sleeping() {
        let mut scheduler = HostScheduler::new(SchedulerConfig {
            max_global_in_flight: 3,
            max_per_host_in_flight: 2,
            default_delay_ms: 0,
        })
        .unwrap();
        scheduler.set_host_delay("example.com", 1_000).unwrap();
        assert_eq!(
            scheduler.try_start("example.com", 10).unwrap(),
            StartDecision::Started
        );
        assert_eq!(
            scheduler.try_start("EXAMPLE.COM", 10).unwrap(),
            StartDecision::WaitUntil(1_010)
        );
        assert!(scheduler.finish("example.com"));
        assert_eq!(
            scheduler.try_start("example.com", 1_010).unwrap(),
            StartDecision::Started
        );
        assert_eq!(scheduler.host_in_flight("example.com"), 1);
        assert_eq!(scheduler.global_in_flight(), 1);
    }

    #[test]
    fn host_scheduler_enforces_global_and_per_host_capacity() {
        let mut scheduler = HostScheduler::new(SchedulerConfig {
            max_global_in_flight: 2,
            max_per_host_in_flight: 2,
            default_delay_ms: 0,
        })
        .unwrap();
        assert_eq!(
            scheduler.try_start("a.example", 0).unwrap(),
            StartDecision::Started
        );
        assert_eq!(
            scheduler.try_start("a.example", 0).unwrap(),
            StartDecision::Started
        );
        assert_eq!(
            scheduler.try_start("a.example", 0).unwrap(),
            StartDecision::AtGlobalCapacity
        );
        assert_eq!(
            scheduler.try_start("b.example", 0).unwrap(),
            StartDecision::AtGlobalCapacity
        );
        assert!(scheduler.finish("a.example"));
        assert_eq!(
            scheduler.try_start("b.example", 0).unwrap(),
            StartDecision::Started
        );
    }

    #[test]
    fn robots_policy_selects_specific_agent_group_and_honors_precedence() {
        let robots = "User-agent: *\nDisallow: /private\n\nUser-agent: LuoBot\nDisallow: /private\nAllow: /private/public\n";
        let policy = RobotsPolicy::parse(robots, "LuoBot");
        assert!(!policy.can_fetch("https://example.com/private/page"));
        assert!(policy.can_fetch("https://example.com/private/public/page"));
        assert!(policy.can_fetch("https://example.com/open"));
    }

    #[test]
    fn robots_policy_supports_wildcards_end_anchors_and_query_strings() {
        let robots = "User-agent: Luo\nDisallow: /search*secret$\nDisallow: /account?token=\n";
        let policy = RobotsPolicy::parse(robots, "LuoCrawler");
        assert!(!policy.can_fetch("https://example.com/search?q=secret"));
        assert!(policy.can_fetch("https://example.com/search?q=secret&more=1"));
        assert!(!policy.can_fetch("https://example.com/account?token="));
        assert!(policy.can_fetch("https://example.com/account?other=1"));
    }

    #[test]
    fn robots_policy_combines_equally_specific_groups_and_allow_wins_ties() {
        let robots = "User-agent: Luo\nDisallow: /shared\n\nUser-agent: LuoBot\nAllow: /shared\n";
        let policy = RobotsPolicy::parse(robots, "LuoBot");
        assert!(policy.can_fetch("https://example.com/shared"));
    }

    #[test]
    fn sitemap_parser_reads_url_sets_and_canonicalizes_safe_urls() {
        let xml = br#"<?xml version="1.0" encoding="UTF-8"?>
            <urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
              <url><loc>https://example.org/a&amp;b</loc></url>
              <url><loc>https://example.org/a&amp;b</loc></url>
              <url><loc>https://example.org/second#fragment</loc></url>
            </urlset>"#;
        let parsed = parse_sitemap_xml(xml).unwrap();
        assert_eq!(parsed.kind, SitemapKind::UrlSet);
        assert_eq!(
            parsed.locations,
            vec![
                "https://example.org/a&b".to_owned(),
                "https://example.org/second".to_owned(),
            ]
        );
    }

    #[test]
    fn sitemap_parser_recognizes_sitemap_indexes() {
        let xml = br#"<sitemapindex><sitemap><loc>https://example.org/child.xml</loc></sitemap></sitemapindex>"#;
        let parsed = parse_sitemap_xml(xml).unwrap();
        assert_eq!(parsed.kind, SitemapKind::Index);
        assert_eq!(parsed.locations, vec!["https://example.org/child.xml"]);
    }

    #[test]
    fn sitemap_parser_rejects_dtd_entities_unsafe_urls_and_malformed_xml() {
        for xml in [
            "<!DOCTYPE urlset [<!ENTITY x SYSTEM 'file:///etc/passwd'>]><urlset/>",
            "<urlset><url><loc>http://example.org/page</loc></url></urlset>",
            "<urlset><url><loc>https://127.0.0.1/private</loc></url></urlset>",
            "<urlset><url><loc>https://user:pass@example.org/</loc></url></urlset>",
            "<urlset><url><loc>https://example.org/a&unknown;b</loc></url></urlset>",
            "<html><body>not a sitemap</body></html>",
            "<urlset><url><loc>https://example.org/<b>bad</b></loc></url></urlset>",
        ] {
            assert!(
                parse_sitemap_xml(xml.as_bytes()).is_err(),
                "accepted unsafe sitemap: {xml}"
            );
        }
    }

    #[test]
    fn sitemap_parser_enforces_document_size_limit() {
        let xml = vec![b'a'; MAX_SITEMAP_BYTES + 1];
        assert_eq!(parse_sitemap_xml(&xml), Err(SitemapError::TooLarge));
    }

    #[test]
    fn sitemap_parser_caps_unique_locations_without_quadratic_deduplication() {
        let mut xml = String::from("<urlset>");
        for index in 0..=MAX_SITEMAP_LOCATIONS {
            xml.push_str(&format!(
                "<url><loc>https://example.org/page-{index}</loc></url>"
            ));
        }
        xml.push_str("</urlset>");
        assert_eq!(
            parse_sitemap_xml(xml.as_bytes()),
            Err(SitemapError::TooManyLocations),
        );
    }

    #[test]
    fn robots_policy_parses_bounded_crawl_delay_and_safe_sitemaps() {
        let robots = "User-agent: *\nCrawl-delay: 1.25\nSitemap: https://example.com/sitemap.xml\nSitemap: http://127.0.0.1/private.xml\n";
        let policy = RobotsPolicy::parse(robots, "LuoBot");
        assert_eq!(policy.crawl_delay_ms(), Some(1_250));
        assert_eq!(
            policy.sitemaps(),
            &["https://example.com/sitemap.xml".to_owned()]
        );
    }

    #[test]
    fn robots_policy_never_allows_a_target_rejected_by_url_safety() {
        let policy = RobotsPolicy::default();
        assert!(!policy.can_fetch("https://127.0.0.1/admin"));
        assert!(!policy.can_fetch("https://service.internal/"));
    }

    #[test]
    fn scheduler_rejects_malformed_and_oversized_host_keys() {
        let mut scheduler = HostScheduler::new(SchedulerConfig::conservative_default()).unwrap();
        assert_eq!(
            scheduler.try_start("bad host", 0),
            Err(SchedulerError::InvalidHost)
        );
        assert_eq!(
            scheduler.set_host_delay("example.com/path", 10),
            Err(SchedulerError::InvalidHost)
        );
        assert_eq!(
            scheduler.try_start(&"a".repeat(MAX_SCHEDULER_HOST_BYTES + 1), 0),
            Err(SchedulerError::InvalidHost)
        );
        assert_eq!(scheduler.global_in_flight(), 0);
    }

    #[test]
    fn scheduler_bounds_number_of_tracked_hosts() {
        let mut scheduler = HostScheduler::new(SchedulerConfig::conservative_default()).unwrap();
        for index in 0..MAX_SCHEDULED_HOSTS {
            let host = format!("host-{index}.example");
            assert_eq!(
                scheduler.try_start(&host, 0).unwrap(),
                StartDecision::Started
            );
            assert!(scheduler.finish(&host));
        }
        assert_eq!(
            scheduler.try_start("one-more.example", 0),
            Err(SchedulerError::HostCapacityReached)
        );
        assert_eq!(
            scheduler.try_start("host-0.example", 2_000),
            Ok(StartDecision::Started)
        );
    }

    #[test]
    fn scheduler_reservation_releases_capacity_when_dropped() {
        let mut scheduler = HostScheduler::new(SchedulerConfig {
            max_global_in_flight: 1,
            max_per_host_in_flight: 1,
            default_delay_ms: 0,
        })
        .unwrap();
        let reservation = match scheduler.reserve("example.com", 0).unwrap() {
            ReservationDecision::Started(reservation) => reservation,
            ReservationDecision::Deferred(_) => panic!("first reservation should start"),
        };
        assert_eq!(scheduler.global_in_flight(), 1);
        assert_eq!(scheduler.host_in_flight("example.com"), 1);
        drop(reservation);
        assert_eq!(scheduler.global_in_flight(), 0);
        assert_eq!(scheduler.host_in_flight("example.com"), 0);
        assert!(matches!(
            scheduler.reserve("example.com", 1).unwrap(),
            ReservationDecision::Started(_),
        ));
    }

    #[test]
    fn scheduler_reservation_can_be_released_explicitly_once() {
        let mut scheduler = HostScheduler::new(SchedulerConfig::conservative_default()).unwrap();
        let reservation = match scheduler.reserve("explicit.example", 0).unwrap() {
            ReservationDecision::Started(reservation) => reservation,
            ReservationDecision::Deferred(_) => panic!("reservation should start"),
        };
        assert!(reservation.release());
        assert_eq!(scheduler.global_in_flight(), 0);
        assert!(!scheduler.finish("explicit.example"));
    }

    #[test]
    fn scheduler_conservative_defaults_are_polite() {
        let config = SchedulerConfig::conservative_default();
        assert_eq!(config.max_per_host_in_flight, 1);
        assert_eq!(config.default_delay_ms, 1_000);
        assert!(HostScheduler::new(config).is_ok());
    }

    #[test]
    fn robots_policy_defaults_to_allow_and_rejects_invalid_target_urls() {
        let policy = RobotsPolicy::parse("User-agent: OtherBot\nDisallow: /\n", "LuoBot");
        assert!(policy.can_fetch("https://example.com/"));
        assert!(!policy.can_fetch("file:///etc/passwd"));
    }

    #[test]
    fn robots_policy_fails_closed_for_oversized_document() {
        let huge = "x".repeat(MAX_ROBOTS_BYTES + 1);
        let policy = RobotsPolicy::parse(&huge, "LuoBot");
        assert!(policy.is_deny_all());
        assert!(!policy.can_fetch("https://example.com/private"));
    }

    #[test]
    fn robots_policy_reports_missing_identity_as_fail_closed() {
        let policy = RobotsPolicy::parse("User-agent: *\\nDisallow: /private", " ");
        assert!(policy.is_deny_all());
    }

    #[test]
    fn robots_policy_fails_closed_when_crawler_token_is_missing() {
        let policy = RobotsPolicy::parse("User-agent: *\\nDisallow: /private", " ");
        assert!(!policy.can_fetch("https://example.com/public"));
    }

    #[test]
    fn resolves_document_references_then_applies_url_safety_policy() {
        let target = resolve_crawl_reference(
            "https://example.com/articles/2026/page.html",
            "../next?q=one#section",
        )
        .unwrap();
        assert_eq!(
            target.canonical_url(),
            "https://example.com/articles/next?q=one"
        );
        assert_eq!(
            resolve_crawl_reference("https://example.com/path/", "//other.com/resource")
                .unwrap()
                .canonical_url(),
            "https://other.com/resource"
        );
    }

    #[test]
    fn resolved_references_reject_unsafe_schemes_hosts_and_credentials() {
        for reference in [
            "javascript:alert(1)",
            "data:text/html,hello",
            "file:///etc/passwd",
            "//127.0.0.1/admin",
            "https://user:pass@example.com/private",
            "http://169.254.169.254/latest/meta-data/",
        ] {
            assert!(
                resolve_crawl_reference("https://example.com/page", reference).is_err(),
                "reference should be rejected: {reference}"
            );
        }
    }

    #[test]
    fn reference_resolution_rejects_invalid_base_and_bounded_input() {
        assert_eq!(
            resolve_crawl_reference("file:///etc/passwd", "/next"),
            Err(UrlSafetyError::UnsupportedScheme)
        );
        assert_eq!(
            resolve_crawl_reference("https://example.com/", &"x".repeat(MAX_URL_BYTES + 1)),
            Err(UrlSafetyError::TooLong)
        );
        assert_eq!(
            resolve_crawl_reference("https://example.com/", "/bad\npath"),
            Err(UrlSafetyError::InvalidUrl)
        );
    }

    #[test]
    fn canonicalizes_safe_https_and_removes_fragment() {
        let target = validate_crawl_url("HTTPS://Example.COM:443/a/../b?q=1#section").unwrap();
        assert_eq!(target.canonical_url(), "https://example.com/b?q=1");
        assert_eq!(target.host(), "example.com");
        assert_eq!(target.port(), 443);
        assert!(target.is_https());
    }

    #[test]
    fn accepts_safe_http_but_reports_transport() {
        let target = validate_crawl_url("http://example.org/page").unwrap();
        assert!(!target.is_https());
        assert_eq!(target.port(), 80);
    }

    #[test]
    fn rejects_non_web_schemes_and_credentials() {
        assert_eq!(
            validate_crawl_url("file:///etc/passwd"),
            Err(UrlSafetyError::UnsupportedScheme)
        );
        assert_eq!(
            validate_crawl_url("ftp://example.com/file"),
            Err(UrlSafetyError::UnsupportedScheme)
        );
        assert_eq!(
            validate_crawl_url("https://user:secret@example.com/"),
            Err(UrlSafetyError::CredentialsNotAllowed)
        );
    }

    #[test]
    fn rejects_local_and_special_use_domains() {
        for host in [
            "localhost",
            "printer.local",
            "service.internal",
            "router.lan",
            "dev.test",
            "sample.example",
            "invalid.invalid",
            "singlelabel",
        ] {
            let url = format!("https://{host}/");
            assert_eq!(
                validate_crawl_url(&url),
                Err(UrlSafetyError::UnsafeHost),
                "{host}"
            );
        }
    }

    #[test]
    fn rejects_private_loopback_link_local_and_reserved_ipv4() {
        for ip in [
            "0.0.0.0",
            "10.0.0.1",
            "100.64.0.1",
            "127.0.0.1",
            "169.254.169.254",
            "172.16.0.1",
            "192.168.1.1",
            "192.0.2.1",
            "198.18.0.1",
            "203.0.113.1",
            "224.0.0.1",
            "255.255.255.255",
        ] {
            let url = format!("https://{ip}/");
            assert_eq!(
                validate_crawl_url(&url),
                Err(UrlSafetyError::UnsafeHost),
                "{ip}"
            );
        }
    }

    #[test]
    fn rejects_non_global_ipv6_and_accepts_global_unicast() {
        for ip in [
            "[::1]",
            "[::]",
            "[fc00::1]",
            "[fe80::1]",
            "[ff02::1]",
            "[2001:db8::1]",
            "[2002:0808:0808::1]",
        ] {
            let url = format!("https://{ip}/");
            assert_eq!(
                validate_crawl_url(&url),
                Err(UrlSafetyError::UnsafeHost),
                "{ip}"
            );
        }
        assert!(validate_crawl_url("https://[2606:4700:4700::1111]/").is_ok());
    }

    #[test]
    fn parser_normalizes_nonstandard_ipv4_forms_before_policy_check() {
        for host in ["127.1", "0x7f000001", "0177.0.0.1"] {
            let url = format!("http://{host}/");
            assert_eq!(
                validate_crawl_url(&url),
                Err(UrlSafetyError::UnsafeHost),
                "{host}"
            );
        }
    }

    #[test]
    fn rejects_empty_oversized_and_control_character_inputs() {
        assert_eq!(validate_crawl_url("  "), Err(UrlSafetyError::Empty));
        assert_eq!(
            validate_crawl_url(&"a".repeat(MAX_URL_BYTES + 1)),
            Err(UrlSafetyError::TooLong)
        );
        assert_eq!(
            validate_crawl_url("https://example.com/\nheader"),
            Err(UrlSafetyError::InvalidUrl)
        );
    }
}
