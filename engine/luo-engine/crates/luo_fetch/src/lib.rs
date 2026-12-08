//! Bounded, DNS-pinned HTTPS transport for Luo Search.
//!
//! Redirects are deliberately not followed automatically. Callers must pass each
//! Location through RedirectTracker and invoke fetch_once again, which performs
//! fresh DNS validation and creates a new pinned connection for every hop.

use futures_util::StreamExt;
use luo_crawler::{
    inspect_fetch_response, plan_pinned_connection, validate_crawl_url,
    validate_resolved_addresses, validate_resolved_addresses_for_host, CrawlerTarget,
    FetchResponseError, RedirectTracker, ResponseBodyBudget,
};
use reqwest::header::{ACCEPT, ACCEPT_ENCODING};
use reqwest::{Client, StatusCode};
use std::net::{IpAddr, SocketAddr};
use std::time::Duration;
use tokio::net::lookup_host;
use tokio::time::timeout;
#[cfg(all(feature = "test-util", not(debug_assertions)))]
compile_error!("the luo_fetch test-util feature is forbidden in release builds");

const DEFAULT_CONNECT_TIMEOUT: Duration = Duration::from_secs(8);
const DEFAULT_REQUEST_TIMEOUT: Duration = Duration::from_secs(20);
const MAX_CONFIGURED_BODY_BYTES: u64 = 50 * 1024 * 1024;

#[derive(Clone, Debug)]
pub struct FetchConfig {
    pub connect_timeout: Duration,
    pub request_timeout: Duration,
    pub max_body_bytes: u64,
    pub user_agent: String,
    #[cfg(any(test, feature = "test-util"))]
    pub test_connect_addr: Option<SocketAddr>,
    #[cfg(any(test, feature = "test-util"))]
    pub test_root_cert_der: Option<Vec<u8>>,
}

impl Default for FetchConfig {
    fn default() -> Self {
        Self {
            connect_timeout: DEFAULT_CONNECT_TIMEOUT,
            request_timeout: DEFAULT_REQUEST_TIMEOUT,
            max_body_bytes: 2 * 1024 * 1024,
            user_agent: "LuoBot/0.1 (+https://luo.local/bot)".to_owned(),
            #[cfg(any(test, feature = "test-util"))]
            test_connect_addr: None,
            #[cfg(any(test, feature = "test-util"))]
            test_root_cert_der: None,
        }
    }
}

fn validate_fetch_target(url: &str) -> Result<CrawlerTarget, FetchError> {
    let target = validate_crawl_url(url).map_err(|_| FetchError::InvalidUrl)?;
    if !target.is_https() {
        return Err(FetchError::HttpsRequired);
    }
    Ok(target)
}

impl FetchConfig {
    fn validate(&self) -> Result<(), FetchError> {
        if self.connect_timeout.is_zero()
            || self.request_timeout.is_zero()
            || self.max_body_bytes == 0
            || self.max_body_bytes > MAX_CONFIGURED_BODY_BYTES
            || self.user_agent.is_empty()
            || self.user_agent.len() > 256
            || self.user_agent.chars().any(char::is_control)
        {
            return Err(FetchError::InvalidConfiguration);
        }
        Ok(())
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum FetchError {
    InvalidConfiguration,
    InvalidUrl,
    HttpsRequired,
    DnsResolutionFailed,
    DnsTimeout,
    UnsafeDnsAnswer,
    Transport(String),
    InvalidResponse(FetchResponseError),
    UnsupportedContentType,
    MissingContentType,
    DuplicateContentType,
    BodyReadFailed(String),
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum FetchOutcome {
    Page {
        url: String,
        status: u16,
        content_type: Option<String>,
        body: Vec<u8>,
    },
    Redirect {
        status: u16,
        location: String,
    },
    /// A robots.txt response with no published policy (404/410) or an
    /// unavailable origin (5xx). The coordinator decides the RFC-aware policy.
    RobotsStatus {
        status: u16,
    },
}

fn validate_response_content_type(
    content_type: Option<&str>,
    allowed_mimes: &[&str],
) -> Result<(), FetchError> {
    let content_type = content_type.ok_or(FetchError::MissingContentType)?;
    let mime = content_type
        .split(';')
        .next()
        .unwrap_or("")
        .trim()
        .to_ascii_lowercase();
    if allowed_mimes.iter().any(|allowed| mime == *allowed) {
        Ok(())
    } else {
        Err(FetchError::UnsupportedContentType)
    }
}

async fn resolve_fetch_addresses(
    target: &CrawlerTarget,
    config: &FetchConfig,
    is_ip_literal: bool,
) -> Result<luo_crawler::ResolvedAddressSet, FetchError> {
    #[cfg(any(test, feature = "test-util"))]
    if config.test_connect_addr.is_some() {
        // Test-only routing uses a documentation-range public address to
        // exercise the exact production pinning path, then overrides only the
        // socket destination below. This hook does not exist in release builds.
        return validate_resolved_addresses_for_host(
            target.host(),
            [IpAddr::V4(std::net::Ipv4Addr::new(93, 184, 216, 34))],
        )
        .map_err(|_| FetchError::UnsafeDnsAnswer);
    }

    if is_ip_literal {
        let literal = target
            .host()
            .trim_start_matches('[')
            .trim_end_matches(']')
            .parse::<IpAddr>()
            .map_err(|_| FetchError::InvalidUrl)?;
        validate_resolved_addresses([literal]).map_err(|_| FetchError::UnsafeDnsAnswer)
    } else {
        let resolved = timeout(
            config.connect_timeout,
            lookup_host((target.host(), target.port())),
        )
        .await
        .map_err(|_| FetchError::DnsTimeout)?
        .map_err(|_| FetchError::DnsResolutionFailed)?;
        let ips = resolved.map(|address| address.ip()).collect::<Vec<_>>();
        validate_resolved_addresses_for_host(target.host(), ips)
            .map_err(|_| FetchError::UnsafeDnsAnswer)
    }
}

/// Resolve and validate every DNS answer, pin one vetted IP in reqwest, and fetch
/// exactly one HTTPS hop. Environment proxies are disabled to prevent proxy-side
/// DNS resolution from bypassing the pinned destination. Rustls verifies the TLS
/// certificate against the hostname in the original URL.
async fn fetch_once_with_types(
    url: &str,
    config: &FetchConfig,
    accept: &str,
    allowed_mimes: &[&str],
) -> Result<FetchOutcome, FetchError> {
    config.validate()?;
    let target = validate_fetch_target(url)?;

    let is_ip_literal = target.host().starts_with('[') || target.host().parse::<IpAddr>().is_ok();
    let addresses = resolve_fetch_addresses(&target, config, is_ip_literal).await?;

    let plan =
        plan_pinned_connection(&target, &addresses).map_err(|_| FetchError::UnsafeDnsAnswer)?;

    let mut builder = Client::builder()
        .no_proxy()
        .redirect(reqwest::redirect::Policy::none())
        .connect_timeout(config.connect_timeout)
        .timeout(config.request_timeout)
        .user_agent(&config.user_agent);

    if !is_ip_literal {
        let pinned = [SocketAddr::new(plan.connect_ip(), plan.port())];
        #[cfg(any(test, feature = "test-util"))]
        let pinned = config
            .test_connect_addr
            .map(|address| [address])
            .unwrap_or(pinned);
        builder = builder.resolve_to_addrs(target.host(), &pinned);
    }

    #[cfg(any(test, feature = "test-util"))]
    if let Some(der) = &config.test_root_cert_der {
        let certificate = reqwest::Certificate::from_der(der)
            .map_err(|error| FetchError::Transport(error.to_string()))?;
        builder = builder.add_root_certificate(certificate);
    }

    let client = builder
        .build()
        .map_err(|error| FetchError::Transport(error.to_string()))?;
    let response = client
        .get(target.canonical_url())
        .header(ACCEPT, accept)
        .header(ACCEPT_ENCODING, "identity")
        .send()
        .await
        .map_err(|error| FetchError::Transport(format!("{error:?}")))?;

    let status = response.status();
    let header_pairs = response
        .headers()
        .iter()
        .map(|(name, value)| {
            value
                .to_str()
                .map(|value| (name.as_str().to_owned(), value.to_owned()))
                .map_err(|_| FetchError::InvalidResponse(FetchResponseError::InvalidHeader))
        })
        .collect::<Result<Vec<_>, _>>()?;
    let header_refs = header_pairs
        .iter()
        .map(|(name, value)| (name.as_str(), value.as_str()))
        .collect::<Vec<_>>();
    if header_pairs
        .iter()
        .filter(|(name, _)| name.eq_ignore_ascii_case("content-type"))
        .count()
        > 1
    {
        return Err(FetchError::DuplicateContentType);
    }
    let metadata = inspect_fetch_response(status.as_u16(), &header_refs, config.max_body_bytes)
        .map_err(FetchError::InvalidResponse)?;

    if status.is_redirection() {
        let location = metadata
            .redirect_location()
            .ok_or(FetchError::InvalidResponse(
                FetchResponseError::MissingRedirectLocation,
            ))?;
        return Ok(FetchOutcome::Redirect {
            status: status.as_u16(),
            location: location.to_owned(),
        });
    }

    if status.as_u16() == 404 || status.as_u16() == 410 || (500..=599).contains(&status.as_u16()) {
        if allowed_mimes == ["text/plain"] {
            return Ok(FetchOutcome::RobotsStatus {
                status: status.as_u16(),
            });
        }
        return Err(FetchError::InvalidResponse(
            FetchResponseError::InvalidStatus,
        ));
    }

    validate_response_content_type(metadata.content_type(), allowed_mimes)?;

    let mut budget =
        ResponseBodyBudget::new(config.max_body_bytes).map_err(FetchError::InvalidResponse)?;
    let mut body = Vec::new();
    let mut stream = response.bytes_stream();
    while let Some(chunk) = stream.next().await {
        let chunk = chunk.map_err(|error| FetchError::BodyReadFailed(error.to_string()))?;
        budget
            .record_chunk(chunk.len())
            .map_err(FetchError::InvalidResponse)?;
        body.extend_from_slice(&chunk);
    }

    Ok(FetchOutcome::Page {
        url: target.canonical_url().to_owned(),
        status: StatusCode::OK.as_u16(),
        content_type: metadata.content_type().map(str::to_owned),
        body,
    })
}

/// Fetch one HTML/XHTML page using the crawler's standard content policy.
pub async fn fetch_once(url: &str, config: &FetchConfig) -> Result<FetchOutcome, FetchError> {
    fetch_once_with_types(
        url,
        config,
        "text/html,application/xhtml+xml",
        &["text/html", "application/xhtml+xml"],
    )
    .await
}

/// Fetch one plain-text robots policy. This shares the same HTTPS, DNS pinning,
/// TLS verification, redirect-disabled transport and streaming byte limits as pages.
pub async fn fetch_robots_once(
    url: &str,
    config: &FetchConfig,
) -> Result<FetchOutcome, FetchError> {
    fetch_once_with_types(url, config, "text/plain", &["text/plain"]).await
}

/// Fetch one uncompressed XML sitemap using the same pinned HTTPS transport.
/// Redirects remain disabled so the caller can enforce exact-origin scope.
pub async fn fetch_sitemap_once(
    url: &str,
    config: &FetchConfig,
) -> Result<FetchOutcome, FetchError> {
    fetch_once_with_types(
        url,
        config,
        "application/xml,text/xml",
        &["application/xml", "text/xml"],
    )
    .await
}

/// Follow a bounded redirect chain, revalidating and pinning DNS independently
/// at every hop. No cookies, credentials, or caller-supplied authorization headers
/// are forwarded between origins.
pub async fn fetch_with_redirects(
    start_url: &str,
    config: &FetchConfig,
    max_redirects: u8,
) -> Result<FetchOutcome, FetchError> {
    let mut tracker =
        RedirectTracker::new(start_url, max_redirects).map_err(|_| FetchError::InvalidUrl)?;
    loop {
        match fetch_once(tracker.current().canonical_url(), config).await? {
            page @ FetchOutcome::Page { .. } => return Ok(page),
            FetchOutcome::Redirect { location, .. } => {
                tracker
                    .follow(&location)
                    .map_err(|_| FetchError::InvalidUrl)?;
            }
            FetchOutcome::RobotsStatus { .. } => {
                return Err(FetchError::InvalidResponse(
                    FetchResponseError::InvalidStatus,
                ));
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn first_crawl_fetches_robots_indexes_and_reopens_search_index() {
        use luo_crawler::RobotsPolicy;
        use luo_pipeline::ingest_html_page;
        use luo_search::PersistentSearchIndex;
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;
        use tokio_rustls::rustls::{
            pki_types::{PrivateKeyDer, PrivatePkcs8KeyDer},
            ServerConfig,
        };
        use tokio_rustls::TlsAcceptor;

        // Build a proper test CA and a separate CA-signed server leaf. The
        // private keys exist only in memory and are never stored in the repo.
        let mut ca_params = rcgen::CertificateParams::new(Vec::new()).unwrap();
        ca_params.is_ca = rcgen::IsCa::Ca(rcgen::BasicConstraints::Unconstrained);
        let ca_key = rcgen::KeyPair::generate().unwrap();
        let ca_cert = ca_params.self_signed(&ca_key).unwrap();

        let mut leaf_params =
            rcgen::CertificateParams::new(vec!["example.com".to_owned()]).unwrap();
        leaf_params.is_ca = rcgen::IsCa::NoCa;
        let leaf_key = rcgen::KeyPair::generate().unwrap();
        let leaf_cert = leaf_params.signed_by(&leaf_key, &ca_cert, &ca_key).unwrap();

        let server_config = ServerConfig::builder()
            .with_no_client_auth()
            .with_single_cert(
                vec![leaf_cert.der().clone()],
                PrivateKeyDer::Pkcs8(PrivatePkcs8KeyDer::from(leaf_key.serialize_der())),
            )
            .unwrap();
        let acceptor = TlsAcceptor::from(std::sync::Arc::new(server_config));
        let listener = TcpListener::bind(("127.0.0.1", 0)).await.unwrap();
        let address = listener.local_addr().unwrap();
        let origin = format!("https://example.com:{}", address.port());
        let robots_url = format!("{origin}/robots.txt");
        let page_url = format!("{origin}/page");

        let server = tokio::spawn(async move {
            for _ in 0..2 {
                let (socket, _) = listener.accept().await.unwrap();
                let mut stream = acceptor.accept(socket).await.unwrap();
                let mut request = Vec::new();
                let mut buffer = [0_u8; 1024];
                loop {
                    let count = stream.read(&mut buffer).await.unwrap();
                    if count == 0 {
                        break;
                    }
                    request.extend_from_slice(&buffer[..count]);
                    if request.windows(4).any(|window| window == b"\r\n\r\n") {
                        break;
                    }
                }

                let request_line = String::from_utf8_lossy(&request);
                let (content_type, body): (&str, &[u8]) = if request_line
                    .starts_with("GET /robots.txt ")
                {
                    (
                        "text/plain; charset=utf-8",
                        b"User-agent: LuoBot\nAllow: /\nDisallow: /private\n",
                    )
                } else if request_line.starts_with("GET /page ") {
                    (
                            "text/html; charset=utf-8",
                            b"<html><head><title>Luo First Crawl</title></head><body>distinctive zebra searchable page<a href=\"/next\">next</a></body></html>",
                        )
                } else {
                    panic!("unexpected local test request: {request_line}");
                };
                let headers = format!(
                    "HTTP/1.1 200 OK\r\nContent-Type: {content_type}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    body.len()
                );
                stream.write_all(headers.as_bytes()).await.unwrap();
                stream.write_all(body).await.unwrap();
                stream.shutdown().await.unwrap();
            }
        });

        let config = FetchConfig {
            user_agent: "LuoBot/0.1 (+https://luo.local/bot)".to_owned(),
            test_connect_addr: Some(address),
            test_root_cert_der: Some(ca_cert.der().as_ref().to_vec()),
            ..FetchConfig::default()
        };

        let robots_outcome = fetch_robots_once(&robots_url, &config).await.unwrap();
        let robots_body = match robots_outcome {
            FetchOutcome::Page { body, .. } => String::from_utf8(body).unwrap(),
            other => panic!("expected robots.txt body, received {other:?}"),
        };
        let policy = RobotsPolicy::parse(&robots_body, "LuoBot");
        assert!(policy.can_fetch(&page_url));
        assert!(!policy.can_fetch(&format!("{origin}/private")));

        let page_outcome = fetch_once(&page_url, &config).await.unwrap();
        let html = match page_outcome {
            FetchOutcome::Page { body, .. } => String::from_utf8(body).unwrap(),
            other => panic!("expected HTML page, received {other:?}"),
        };

        let data_dir = std::env::temp_dir().join(format!(
            "luo-first-crawl-{}-{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        std::fs::create_dir_all(&data_dir).unwrap();
        let index_path = data_dir.join("search.idx");
        let index = PersistentSearchIndex::open(&index_path).unwrap();
        let prepared = ingest_html_page(&index, "first-crawl-page", &page_url, &html).unwrap();
        assert_eq!(prepared.document.title, "Luo First Crawl");
        assert!(prepared.outbound_links.contains(&format!("{origin}/next")));
        assert_eq!(
            index.search("distinctive zebra", 5).unwrap()[0].url,
            page_url
        );
        drop(index);

        let reopened = PersistentSearchIndex::open(&index_path).unwrap();
        assert_eq!(
            reopened.search("searchable", 5).unwrap()[0].id,
            "first-crawl-page"
        );
        drop(reopened);
        server.await.unwrap();
        std::fs::remove_dir_all(data_dir).unwrap();
    }

    #[test]
    fn response_content_type_is_required_and_must_match_allowlist() {
        assert_eq!(
            validate_response_content_type(None, &["text/html"]),
            Err(FetchError::MissingContentType)
        );
        assert_eq!(
            validate_response_content_type(Some("application/octet-stream"), &["text/html"]),
            Err(FetchError::UnsupportedContentType)
        );
        assert_eq!(
            validate_response_content_type(Some("Text/HTML; charset=utf-8"), &["text/html"]),
            Ok(())
        );
        assert_eq!(
            validate_response_content_type(Some("text/plain"), &["text/plain"]),
            Ok(())
        );
    }

    #[test]
    fn fetch_config_has_bounded_defaults() {
        let config = FetchConfig::default();
        assert_eq!(config.max_body_bytes, 2 * 1024 * 1024);
        assert_eq!(config.user_agent, "LuoBot/0.1 (+https://luo.local/bot)");
        assert!(config.validate().is_ok());
    }

    #[test]
    fn fetch_config_rejects_invalid_user_agents() {
        let empty = FetchConfig {
            user_agent: String::new(),
            ..FetchConfig::default()
        };
        let control = FetchConfig {
            user_agent: "LuoBot\nInjected".to_owned(),
            ..FetchConfig::default()
        };
        let too_long = FetchConfig {
            user_agent: "x".repeat(257),
            ..FetchConfig::default()
        };
        assert_eq!(empty.validate(), Err(FetchError::InvalidConfiguration));
        assert_eq!(control.validate(), Err(FetchError::InvalidConfiguration));
        assert_eq!(too_long.validate(), Err(FetchError::InvalidConfiguration));
    }

    #[test]
    fn fetch_config_rejects_zero_or_excessive_limits() {
        let zero_limit = FetchConfig {
            max_body_bytes: 0,
            ..FetchConfig::default()
        };
        assert_eq!(zero_limit.validate(), Err(FetchError::InvalidConfiguration));
        let excessive_limit = FetchConfig {
            max_body_bytes: MAX_CONFIGURED_BODY_BYTES + 1,
            ..FetchConfig::default()
        };
        assert_eq!(
            excessive_limit.validate(),
            Err(FetchError::InvalidConfiguration)
        );
    }

    #[test]
    fn fetcher_rejects_http_before_any_network_access() {
        assert_eq!(
            validate_fetch_target("http://example.com/"),
            Err(FetchError::HttpsRequired)
        );
        assert_eq!(
            validate_fetch_target("file:///etc/passwd"),
            Err(FetchError::InvalidUrl)
        );
        assert!(validate_fetch_target("https://example.com/").is_ok());
    }
}
