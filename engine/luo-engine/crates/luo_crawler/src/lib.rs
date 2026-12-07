//! Security-first URL validation primitives for the first-party Luo Search crawler.
//!
//! This crate does not resolve DNS or make network requests. A future fetcher MUST resolve
//! each hostname, reject every non-public answer, pin the vetted address for the connection,
//! preserve the original hostname for TLS SNI/Host, and repeat validation after every redirect.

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
    pub fn canonical_url(&self) -> &str { &self.canonical_url }
    pub fn host(&self) -> &str { &self.host }
    pub fn port(&self) -> u16 { self.port }
    pub fn is_https(&self) -> bool { self.is_https }
}

/// Parse and canonicalize an HTTP(S) URL while rejecting local and non-public IP literals.
///
/// This is only the first SSRF barrier. DNS answers must be checked and pinned by the
/// network layer; validating a hostname string alone cannot prevent DNS rebinding.
pub fn validate_crawl_url(input: &str) -> Result<CrawlerTarget, UrlSafetyError> {
    if input.trim().is_empty() { return Err(UrlSafetyError::Empty); }
    if input.len() > MAX_URL_BYTES { return Err(UrlSafetyError::TooLong); }
    if input.chars().any(char::is_control) { return Err(UrlSafetyError::InvalidUrl); }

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
            if !is_public_ipv4(address) { return Err(UrlSafetyError::UnsafeHost); }
            address.to_string()
        }
        Host::Ipv6(address) => {
            if !is_public_ipv6(address) { return Err(UrlSafetyError::UnsafeHost); }
            format!("[{address}]")
        }
    };

    let port = url.port_or_known_default().ok_or(UrlSafetyError::InvalidPort)?;
    // Fragments are client-side only and must not create distinct crawl targets.
    url.set_fragment(None);

    Ok(CrawlerTarget {
        canonical_url: url.to_string(),
        host: host_string,
        port,
        is_https,
    })
}

fn is_public_domain_candidate(domain: &str) -> bool {
    let domain = domain.trim_end_matches('.');
    if domain.is_empty() || !domain.contains('.') { return false; }
    let lower = domain.to_ascii_lowercase();
    if lower == "localhost"
        || lower.ends_with(".localhost")
        || lower.ends_with(".local")
        || lower.ends_with(".internal")
        || lower.ends_with(".lan")
        || lower.ends_with(".home")
        || lower.ends_with(".test")
        || lower.ends_with(".example")
        || lower.ends_with(".invalid")
    {
        return false;
    }
    true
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
    if segments[0] & 0xe000 != 0x2000 { return false; }
    if segments[0] == 0x2001 && (
        segments[1] == 0x0db8 // documentation
        || segments[1] == 0x0000 // Teredo / special transition space
        || (segments[1] == 0x0002 && segments[2] == 0) // benchmarking
        || (segments[1] == 0x0010) // ORCHID
    ) {
        return false;
    }
    if segments[0] == 0x2002 { return false; } // 6to4 embeds an IPv4 address
    if let Some(mapped) = ip.to_ipv4() { return is_public_ipv4(mapped); }
    true
}

#[cfg(test)]
mod tests {
    use super::*;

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
        assert_eq!(validate_crawl_url("file:///etc/passwd"), Err(UrlSafetyError::UnsupportedScheme));
        assert_eq!(validate_crawl_url("ftp://example.com/file"), Err(UrlSafetyError::UnsupportedScheme));
        assert_eq!(validate_crawl_url("https://user:secret@example.com/"), Err(UrlSafetyError::CredentialsNotAllowed));
    }

    #[test]
    fn rejects_local_and_special_use_domains() {
        for host in ["localhost", "printer.local", "service.internal", "router.lan",
            "dev.test", "sample.example", "invalid.invalid", "singlelabel"] {
            let url = format!("https://{host}/");
            assert_eq!(validate_crawl_url(&url), Err(UrlSafetyError::UnsafeHost), "{host}");
        }
    }

    #[test]
    fn rejects_private_loopback_link_local_and_reserved_ipv4() {
        for ip in ["0.0.0.0", "10.0.0.1", "100.64.0.1", "127.0.0.1",
            "169.254.169.254", "172.16.0.1", "192.168.1.1", "192.0.2.1",
            "198.18.0.1", "203.0.113.1", "224.0.0.1", "255.255.255.255"] {
            let url = format!("https://{ip}/");
            assert_eq!(validate_crawl_url(&url), Err(UrlSafetyError::UnsafeHost), "{ip}");
        }
    }

    #[test]
    fn rejects_non_global_ipv6_and_accepts_global_unicast() {
        for ip in ["[::1]", "[::]", "[fc00::1]", "[fe80::1]", "[ff02::1]",
            "[2001:db8::1]", "[2002:0808:0808::1]"] {
            let url = format!("https://{ip}/");
            assert_eq!(validate_crawl_url(&url), Err(UrlSafetyError::UnsafeHost), "{ip}");
        }
        assert!(validate_crawl_url("https://[2606:4700:4700::1111]/").is_ok());
    }

    #[test]
    fn parser_normalizes_nonstandard_ipv4_forms_before_policy_check() {
        for host in ["127.1", "0x7f000001", "0177.0.0.1"] {
            let url = format!("http://{host}/");
            assert_eq!(validate_crawl_url(&url), Err(UrlSafetyError::UnsafeHost), "{host}");
        }
    }

    #[test]
    fn rejects_empty_oversized_and_control_character_inputs() {
        assert_eq!(validate_crawl_url("  "), Err(UrlSafetyError::Empty));
        assert_eq!(validate_crawl_url(&"a".repeat(MAX_URL_BYTES + 1)), Err(UrlSafetyError::TooLong));
        assert_eq!(validate_crawl_url("https://example.com/\nheader"), Err(UrlSafetyError::InvalidUrl));
    }
}
