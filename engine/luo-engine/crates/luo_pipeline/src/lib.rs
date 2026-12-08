//! Bounded, network-free page ingestion for Luo Search.
//!
//! This crate joins the experimental DOM extractor, crawler URL policy, and
//! lexical index document format. It does not fetch pages, execute scripts,
//! resolve DNS, or render HTML.
use std::collections::HashSet;

use luo_crawler::{resolve_crawl_reference, validate_crawl_url, CrawlerTarget, UrlSafetyError};
use luo_dom::{parse_fragment, ParseError};
use luo_search::{PersistentSearchIndex, SearchDocument, StoreError};

const MAX_HTML_BYTES: usize = 2 * 1024 * 1024;
const MAX_INDEX_BODY_CHARS: usize = 100_000;
const MAX_SNIPPET_CHARS: usize = 2_048;
const MAX_OUTBOUND_LINKS: usize = 1_000;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum IngestionError {
    HtmlTooLarge,
    InvalidDocumentId,
    HttpsRequired,
    InvalidFinalUrl(UrlSafetyError),
    Parse(ParseError),
    Store(StoreError),
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PreparedPage {
    pub document: SearchDocument,
    /// Canonicalized and URL-policy-checked outbound links. DNS is not checked here.
    pub outbound_links: Vec<String>,
    pub rejected_or_duplicate_links: usize,
    /// Whether a same-origin canonical candidate replaced the final response URL.
    pub used_canonical_url: bool,
}

/// Convert one already-fetched HTML response into an index document and safe
/// outbound URL candidates. The caller must enforce robots, DNS pinning, TLS,
/// redirect validation, response limits, and fetch scheduling separately.
pub fn prepare_html_page(
    document_id: impl Into<String>,
    final_response_url: &str,
    html: &str,
) -> Result<PreparedPage, IngestionError> {
    if html.len() > MAX_HTML_BYTES {
        return Err(IngestionError::HtmlTooLarge);
    }
    let document_id = document_id.into();
    if document_id.is_empty()
        || document_id.chars().count() > 128
        || document_id.chars().any(char::is_control)
    {
        return Err(IngestionError::InvalidDocumentId);
    }
    let final_target =
        validate_crawl_url(final_response_url).map_err(IngestionError::InvalidFinalUrl)?;
    if !final_target.is_https() {
        return Err(IngestionError::HttpsRequired);
    }
    let root = parse_fragment(html).map_err(IngestionError::Parse)?;
    let metadata = root.document_metadata();

    let canonical_target = metadata
        .canonical_url
        .as_deref()
        .and_then(|candidate| resolve_crawl_reference(final_target.canonical_url(), candidate).ok())
        .filter(|candidate| same_origin(&final_target, candidate));

    let (index_url, used_canonical_url) = match canonical_target {
        Some(target) => (target.canonical_url().to_owned(), true),
        None => (final_target.canonical_url().to_owned(), false),
    };

    let mut title = metadata
        .title
        .unwrap_or_else(|| final_target.host().to_owned());
    title = truncate_chars(&title, 512);
    let body = truncate_chars(&root.searchable_text(), MAX_INDEX_BODY_CHARS);
    let snippet = metadata
        .description
        .filter(|value| !value.trim().is_empty())
        .map(|value| truncate_chars(&value, MAX_SNIPPET_CHARS))
        .unwrap_or_else(|| truncate_chars(&body, MAX_SNIPPET_CHARS));

    let mut outbound_links = Vec::new();
    let mut seen = HashSet::new();
    let mut rejected_or_duplicate_links = 0;
    for raw in root.link_targets() {
        if outbound_links.len() >= MAX_OUTBOUND_LINKS {
            rejected_or_duplicate_links += 1;
            continue;
        }
        match resolve_crawl_reference(final_target.canonical_url(), &raw) {
            Ok(target) => {
                let url = target.canonical_url().to_owned();
                if url == final_target.canonical_url() || !seen.insert(url.clone()) {
                    rejected_or_duplicate_links += 1;
                } else {
                    outbound_links.push(url);
                }
            }
            Err(_) => rejected_or_duplicate_links += 1,
        }
    }

    Ok(PreparedPage {
        document: SearchDocument {
            id: document_id,
            url: index_url,
            title,
            snippet,
            body,
        },
        outbound_links,
        rejected_or_duplicate_links,
        used_canonical_url,
    })
}

/// Prepare a page and durably commit it to the persistent Luo Search index.
/// The store publishes the new in-memory snapshot only after the disk commit succeeds.
pub fn ingest_html_page(
    store: &PersistentSearchIndex,
    document_id: impl Into<String>,
    final_response_url: &str,
    html: &str,
) -> Result<PreparedPage, IngestionError> {
    let prepared = prepare_html_page(document_id, final_response_url, html)?;
    store
        .upsert(prepared.document.clone())
        .map_err(IngestionError::Store)?;
    Ok(prepared)
}

fn same_origin(left: &CrawlerTarget, right: &CrawlerTarget) -> bool {
    left.host() == right.host()
        && left.port() == right.port()
        && left.is_https() == right.is_https()
}

fn truncate_chars(value: &str, max_chars: usize) -> String {
    value.chars().take(max_chars).collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use luo_search::SearchIndex;

    #[test]
    fn prepares_document_links_and_same_origin_canonical_candidate() {
        let html = r#"
            <html lang="en"><head>
              <title>Luo &amp; Search</title>
              <meta name="description" content="A first-party search index">
              <link rel="canonical" href="../articles/current">
            </head><body>
              <h1>Independent search</h1>
              <p>Built by Luo, without third-party search providers.</p>
              <a href="/next">Next</a>
              <a href="/next#part">Duplicate after fragment removal</a>
              <a href="javascript:alert(1)">Unsafe</a>
              <a href="//127.0.0.1/private">Local network</a>
            </body></html>
        "#;
        let prepared =
            prepare_html_page("page-1", "https://luo.example.org/section/page", html).unwrap();

        assert_eq!(prepared.document.title, "Luo & Search");
        assert_eq!(
            prepared.document.url,
            "https://luo.example.org/articles/current"
        );
        assert!(prepared.used_canonical_url);
        assert!(prepared.document.body.contains("Independent search"));
        assert_eq!(
            prepared.outbound_links,
            vec!["https://luo.example.org/next"]
        );
        assert_eq!(prepared.rejected_or_duplicate_links, 3);

        let mut index = SearchIndex::new();
        index.upsert(prepared.document).unwrap();
        assert_eq!(index.search("Independent", 5).unwrap()[0].id, "page-1");
    }

    #[test]
    fn ingests_page_into_durable_index_before_returning_success() {
        let path = std::env::temp_dir().join(format!(
            "luo-pipeline-{}-{}.idx",
            std::process::id(),
            std::thread::current().name().unwrap_or("test")
        ));
        let _ = std::fs::remove_file(&path);
        let store = PersistentSearchIndex::open(&path).unwrap();
        let prepared = ingest_html_page(
            &store,
            "durable-page",
            "https://example.org/page",
            "<title>Luo Engine</title><body>Durable searchable content</body>",
        )
        .unwrap();
        assert_eq!(prepared.document.id, "durable-page");
        assert_eq!(store.search("searchable", 5).unwrap()[0].id, "durable-page");
        drop(store);
        let reopened = PersistentSearchIndex::open(&path).unwrap();
        assert_eq!(
            reopened.search("Durable", 5).unwrap()[0].url,
            "https://example.org/page"
        );
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn ignores_cross_origin_canonical_candidate() {
        let prepared = prepare_html_page(
            "page-2",
            "https://example.org/page",
            r#"<head><title>Example</title><link rel="canonical" href="https://attacker.net/canonical"></head><body>Safe text</body>"#,
        ).unwrap();
        assert!(!prepared.used_canonical_url);
        assert_eq!(prepared.document.url, "https://example.org/page");
    }

    #[test]
    fn rejects_http_final_responses_and_invalid_document_ids() {
        assert_eq!(
            prepare_html_page("page", "http://example.org/page", "<body>text</body>"),
            Err(IngestionError::HttpsRequired)
        );
        assert_eq!(
            prepare_html_page("", "https://example.org/page", "<body>text</body>"),
            Err(IngestionError::InvalidDocumentId)
        );
        assert_eq!(
            prepare_html_page(
                "x".repeat(129),
                "https://example.org/page",
                "<body>text</body>"
            ),
            Err(IngestionError::InvalidDocumentId)
        );
    }

    #[test]
    fn rejects_oversized_html_and_invalid_final_url() {
        assert_eq!(
            prepare_html_page("x", "https://example.org/", &"x".repeat(MAX_HTML_BYTES + 1)),
            Err(IngestionError::HtmlTooLarge)
        );
        assert!(matches!(
            prepare_html_page("x", "file:///etc/passwd", "text"),
            Err(IngestionError::InvalidFinalUrl(
                UrlSafetyError::UnsupportedScheme
            ))
        ));
    }

    #[test]
    fn bounds_indexed_body_and_metadata_fields() {
        let body = "word ".repeat(MAX_INDEX_BODY_CHARS + 10);
        let html = format!("<title>{}</title><body>{body}</body>", "T".repeat(600));
        let prepared = prepare_html_page("bounded", "https://example.org/", &html).unwrap();
        assert!(prepared.document.title.chars().count() <= 512);
        assert!(prepared.document.body.chars().count() <= MAX_INDEX_BODY_CHARS);
        assert!(prepared.document.snippet.chars().count() <= MAX_SNIPPET_CHARS);
    }
}
