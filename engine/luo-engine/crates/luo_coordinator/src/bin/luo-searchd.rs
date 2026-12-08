//! Local-only HTTP API for querying the persistent first-party Luo Search index.
//!
//! Usage:
//!   cargo run --release -p luo_coordinator --bin luo-searchd -- <data-dir> [127.0.0.1:8765]

use std::env;
use std::net::SocketAddr;
use std::path::PathBuf;
use std::sync::Arc;

use axum::extract::{DefaultBodyLimit, State};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use luo_search::{PersistentSearchIndex, SearchHit};
use serde::{Deserialize, Serialize};

#[derive(Clone)]
struct AppState {
    index: Arc<PersistentSearchIndex>,
}

#[derive(Debug, Deserialize)]
struct SearchRequest {
    query: String,
    limit: Option<usize>,
}

#[derive(Debug, Serialize)]
struct SearchResponse {
    query: String,
    results: Vec<SearchResult>,
}

#[derive(Debug, Serialize)]
struct SearchResult {
    id: String,
    url: String,
    title: String,
    snippet: String,
    score: f64,
}

impl From<SearchHit> for SearchResult {
    fn from(hit: SearchHit) -> Self {
        Self {
            id: hit.id,
            url: hit.url,
            title: hit.title,
            snippet: hit.snippet,
            score: hit.score,
        }
    }
}

#[derive(Debug, Serialize)]
struct HealthResponse {
    status: &'static str,
    indexed_documents: usize,
}

#[derive(Debug, Serialize)]
struct ErrorResponse {
    error: String,
}

#[derive(Debug)]
struct ApiError(StatusCode, &'static str);

impl IntoResponse for ApiError {
    fn into_response(self) -> Response {
        (self.0, Json(ErrorResponse { error: self.1.to_owned() })).into_response()
    }
}

fn validate_search_request(request: SearchRequest) -> Result<(String, usize), ApiError> {
    let query = request.query.trim();
    if query.is_empty() {
        return Err(ApiError(StatusCode::BAD_REQUEST, "query must not be empty"));
    }
    if query.chars().count() > 512 {
        return Err(ApiError(StatusCode::BAD_REQUEST, "query exceeds 512 characters"));
    }
    if query.chars().any(char::is_control) {
        return Err(ApiError(StatusCode::BAD_REQUEST, "query contains control characters"));
    }
    let limit = request.limit.unwrap_or(10);
    if !(1..=20).contains(&limit) {
        return Err(ApiError(StatusCode::BAD_REQUEST, "limit must be between 1 and 20"));
    }
    Ok((query.to_owned(), limit))
}

async fn health(State(state): State<AppState>) -> Result<Json<HealthResponse>, ApiError> {
    let indexed_documents = state
        .index
        .len()
        .map_err(|_| ApiError(StatusCode::INTERNAL_SERVER_ERROR, "index unavailable"))?;
    Ok(Json(HealthResponse { status: "ok", indexed_documents }))
}

async fn search(
    State(state): State<AppState>,
    Json(request): Json<SearchRequest>,
) -> Result<Json<SearchResponse>, ApiError> {
    let (query, limit) = validate_search_request(request)?;
    let results = state
        .index
        .search(&query, limit)
        .map_err(|_| ApiError(StatusCode::INTERNAL_SERVER_ERROR, "search index unavailable"))?
        .into_iter()
        .map(SearchResult::from)
        .collect();
    Ok(Json(SearchResponse { query, results }))
}

fn app(state: AppState) -> Router {
    Router::new()
        .route("/health", get(health))
        .route("/v1/search", post(search))
        .layer(DefaultBodyLimit::max(8 * 1024))
        .with_state(state)
}

async fn shutdown_signal() {
    let _ = tokio::signal::ctrl_c().await;
}

#[tokio::main]
async fn main() {
    if let Err(error) = run().await {
        eprintln!("Luo Search API stopped: {error}");
        std::process::exit(1);
    }
}

async fn run() -> Result<(), String> {
    let mut args = env::args().skip(1);
    let Some(data_dir) = args.next() else {
        return Err(
            "usage: luo-searchd <data-dir> [127.0.0.1:8765] (binds to loopback only)".to_owned()
        );
    };
    if data_dir == "--help" || data_dir == "-h" {
        println!("Usage: luo-searchd <data-dir> [127.0.0.1:8765]");
        println!("Serves Luo's local persistent index on a loopback address only.");
        return Ok(());
    }
    let bind: SocketAddr = args
        .next()
        .unwrap_or_else(|| "127.0.0.1:8765".to_owned())
        .parse()
        .map_err(|_| "invalid bind address".to_owned())?;
    if !bind.ip().is_loopback() {
        return Err("Luo Search API may bind only to a loopback address".to_owned());
    }
    if args.next().is_some() {
        return Err("unexpected extra arguments".to_owned());
    }

    let index_path = PathBuf::from(data_dir).join("search.idx");
    let index = PersistentSearchIndex::open(&index_path)
        .map_err(|error| format!("cannot open local search index: {error:?}"))?;
    let state = AppState { index: Arc::new(index) };
    let listener = tokio::net::TcpListener::bind(bind)
        .await
        .map_err(|error| format!("cannot bind local search API: {error}"))?;

    println!("Luo Search API is ready at http://{bind}");
    println!("GET /health");
    println!("POST /v1/search with JSON {{\"query\":\"...\",\"limit\":10}}");
    println!("Loopback-only. Stop luo-crawl before opening the same index here.");

    axum::serve(listener, app(state))
        .with_graceful_shutdown(shutdown_signal())
        .await
        .map_err(|error| format!("local API server failed: {error}"))?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn search_handler_returns_only_documents_from_the_luo_index() {
        use luo_search::SearchDocument;
        use std::time::{SystemTime, UNIX_EPOCH};

        let path = std::env::temp_dir().join(format!(
            "luo-searchd-handler-{}-{}.idx",
            std::process::id(),
            SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_nanos()
        ));
        let index = PersistentSearchIndex::open(&path).unwrap();
        index.upsert(SearchDocument {
            id: "searchd-handler-doc".to_owned(),
            url: "https://example.org/luo".to_owned(),
            title: "Luo first-party search".to_owned(),
            snippet: "Local indexed result".to_owned(),
            body: "luofirstpartyneedle crawler index".to_owned(),
        }).unwrap();

        let response = search(
            State(AppState { index: Arc::new(index) }),
            Json(SearchRequest { query: "luofirstpartyneedle".to_owned(), limit: Some(10) }),
        ).await.unwrap().0;
        assert_eq!(response.query, "luofirstpartyneedle");
        assert_eq!(response.results.len(), 1);
        assert_eq!(response.results[0].url, "https://example.org/luo");
        assert_eq!(response.results[0].title, "Luo first-party search");

        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(format!("{}.wal", path.display()));
        let _ = std::fs::remove_file(format!("{}.lock", path.display()));
    }

    #[test]
    fn validates_search_query_and_result_limit() {
        assert_eq!(
            validate_search_request(SearchRequest { query: "  luo engine  ".to_owned(), limit: None })
                .unwrap(),
            ("luo engine".to_owned(), 10)
        );
        assert!(validate_search_request(SearchRequest { query: " ".to_owned(), limit: None }).is_err());
        assert!(validate_search_request(SearchRequest { query: "x".repeat(513), limit: None }).is_err());
        assert!(validate_search_request(SearchRequest { query: "hello\nworld".to_owned(), limit: None }).is_err());
        assert!(validate_search_request(SearchRequest { query: "hello".to_owned(), limit: Some(0) }).is_err());
        assert!(validate_search_request(SearchRequest { query: "hello".to_owned(), limit: Some(21) }).is_err());
    }
}
