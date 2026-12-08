//! First runnable Luo Search crawler.
//!
//! Usage:
//!   cargo run --release -p luo_coordinator --bin luo-crawl -- <seed-https-url> <data-dir> <crawler-product-token>
//!
//! The process runs until Ctrl+C. Queue and index state are durable; crawl
//! budgets and robots cache are intentionally process-local in this first MVP.

use std::env;
use axum::{
    extract::{Query, State},
    routing::get,
    Json, Router,
};
use serde::{Deserialize, Serialize};
use std::net::SocketAddr;
use std::fs::OpenOptions;
use std::io::{Read, Write};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use luo_coordinator::{CoordinatorError, CrawlCoordinator, CrawlDecision, CrawlQueue};
use luo_crawler::{validate_crawl_url, CrawlBudget, CrawlBudgetConfig, HostScheduler, SchedulerConfig};
use luo_fetch::FetchConfig;
use luo_search::{PersistentSearchIndex, SearchHit};

#[derive(Clone)]
struct SearchApiState {
    index: Arc<PersistentSearchIndex>,
}

#[derive(Deserialize)]
struct SearchParams {
    q: String,
    limit: Option<usize>,
}

#[derive(Serialize)]
struct SearchApiResult {
    id: String,
    url: String,
    title: String,
    snippet: String,
    score: f64,
}

#[derive(Serialize)]
struct SearchApiResponse {
    query: String,
    count: usize,
    results: Vec<SearchApiResult>,
}

async fn search_api(
    State(state): State<SearchApiState>,
    Query(params): Query<SearchParams>,
) -> Result<Json<SearchApiResponse>, (axum::http::StatusCode, String)> {
    if params.q.trim().is_empty() || params.q.chars().count() > 512 {
        return Err((axum::http::StatusCode::BAD_REQUEST, "query must contain 1-512 characters".to_owned()));
    }
    let limit = params.limit.unwrap_or(10).clamp(1, 20);
    let hits: Vec<SearchHit> = state.index.search(&params.q, limit)
        .map_err(|error| (axum::http::StatusCode::BAD_REQUEST, format!("invalid query: {error:?}")))?;
    let results: Vec<SearchApiResult> = hits.into_iter().map(|hit| SearchApiResult {
        id: hit.id,
        url: hit.url,
        title: hit.title,
        snippet: hit.snippet,
        score: hit.score,
    }).collect();
    Ok(Json(SearchApiResponse { query: params.q, count: results.len(), results }))
}

async fn health_api() -> Json<serde_json::Value> {
    Json(serde_json::json!({"service":"Luo Search","status":"ready","api_version":1}))
}

#[tokio::main]
async fn main() {
    if let Err(error) = run().await {
        eprintln!("Luo crawler stopped: {error}");
        std::process::exit(1);
    }
}

fn pin_seed_origin(data_dir: &std::path::Path, seed: &str) -> Result<(), String> {
    let target = validate_crawl_url(seed).map_err(|_| "seed URL is not a valid HTTPS crawl URL".to_owned())?;
    if !target.is_https() {
        return Err("seed URL must use HTTPS".to_owned());
    }
    let origin = format!("https://{}:{}", target.host(), target.port());
    let lock_path = data_dir.join("origin.lock");
    match OpenOptions::new().write(true).create_new(true).open(&lock_path) {
        Ok(mut file) => {
            if let Err(error) = file.write_all(origin.as_bytes()).and_then(|()| file.sync_all()) {
                let _ = std::fs::remove_file(&lock_path);
                return Err(format!("cannot persist seed origin lock: {error}"));
            }
            Ok(())
        }
        Err(error) if error.kind() == std::io::ErrorKind::AlreadyExists => {
            let metadata = std::fs::symlink_metadata(&lock_path)
                .map_err(|error| format!("cannot inspect seed origin lock: {error}"))?;
            if !metadata.file_type().is_file() || metadata.len() > 512 {
                return Err("seed origin lock is not a valid regular file".to_owned());
            }
            let mut stored = Vec::new();
            std::fs::File::open(&lock_path)
                .and_then(|file| file.take(513).read_to_end(&mut stored))
                .map_err(|error| format!("cannot read seed origin lock: {error}"))?;
            if stored.len() > 512 {
                return Err("seed origin lock exceeds its size limit".to_owned());
            }
            if stored == origin.as_bytes() {
                Ok(())
            } else {
                Err("data directory is pinned to a different origin; refusing to retarget it".to_owned())
            }
        }
        Err(error) => Err(format!("cannot create seed origin lock: {error}")),
    }
}

async fn run() -> Result<(), String> {
    let mut args = env::args().skip(1);
    let seed = args.next().ok_or("missing seed URL")?;
    let data_dir = PathBuf::from(args.next().ok_or("missing data directory")?);
    let product_token = args.next().ok_or("missing crawler product token")?;
    if args.next().is_some() {
        return Err("unexpected extra arguments".to_owned());
    }
    if !seed.starts_with("https://") {
        return Err("seed URL must use HTTPS".to_owned());
    }
    if product_token.trim().is_empty()
        || product_token.len() > 64
        || !product_token
            .bytes()
            .all(|byte| byte.is_ascii_alphanumeric() || byte == b'-' || byte == b'_')
    {
        return Err(
            "crawler product token must be 1-64 ASCII letters, digits, '-' or '_'".to_owned(),
        );
    }

    std::fs::create_dir_all(&data_dir).map_err(|error| error.to_string())?;
    pin_seed_origin(&data_dir, &seed)?;
    let index = Arc::new(PersistentSearchIndex::open(data_dir.join("search.idx"))
        .map_err(|error| format!("{error:?}"))?);
    let mut queue = CrawlQueue::open(data_dir.join("frontier.queue"))
        .map_err(|error| format!("{error:?}"))?;
    let inserted = queue
        .try_enqueue(seed, 0)
        .map_err(|error| format!("{error:?}"))?;
    if inserted {
        println!(
            "Seed queued. Durable frontier now contains {} pending URLs.",
            queue.len()
        );
    } else {
        println!(
            "Seed already known. Resuming durable frontier with {} pending URLs.",
            queue.len()
        );
    }

    let mut scheduler = HostScheduler::new(SchedulerConfig {
        max_global_in_flight: 1,
        max_per_host_in_flight: 1,
        default_delay_ms: 1_000,
    })
    .map_err(|error| format!("{error:?}"))?;
    let mut budget = CrawlBudget::new(CrawlBudgetConfig {
        max_pages: 100,
        max_pages_per_host: 100,
        max_page_bytes: 2 * 1024 * 1024,
        max_total_bytes: 100 * 1024 * 1024,
        max_redirects: 5,
    })
    .map_err(|error| format!("{error:?}"))?;
    let fetch_config = FetchConfig {
        user_agent: format!("{product_token}/0.1 (+https://luo.local/bot)"),
        ..FetchConfig::default()
    };

    // The first search API is loopback-only. It exposes indexed content to a
    // local Luo client without opening an unauthenticated network listener.
    let api_address: SocketAddr = "127.0.0.1:8765".parse().expect("valid loopback address");
    let api_listener = tokio::net::TcpListener::bind(api_address).await
        .map_err(|error| format!("cannot bind local Luo Search API at {api_address}: {error}"))?;
    let api_app = Router::new()
        .route("/healthz", get(health_api))
        .route("/v1/search", get(search_api))
        .with_state(SearchApiState { index: Arc::clone(&index) });

    let stop = Arc::new(AtomicBool::new(false));
    let api_stop = Arc::clone(&stop);
    let api_handle = tokio::spawn(async move {
        axum::serve(api_listener, api_app)
            .with_graceful_shutdown(async move {
                while !api_stop.load(Ordering::Acquire) {
                    tokio::time::sleep(Duration::from_millis(100)).await;
                }
            })
            .await
    });
    let signal_stop = Arc::clone(&stop);
    tokio::spawn(async move {
        if tokio::signal::ctrl_c().await.is_ok() {
            signal_stop.store(true, Ordering::Release);
        }
    });

    println!("Luo Search crawler started.");
    println!("Index: {}", data_dir.join("search.idx").display());
    println!("Frontier: {}", data_dir.join("frontier.queue").display());
    println!("Local search API: http://{api_address}/v1/search?q=your%20terms");
    println!(
        "Scope: HTTPS; one request at a time; 1s host politeness delay; 100-page process budget."
    );
    println!("Press Ctrl+C to stop safely.");

    {
        let mut coordinator = CrawlCoordinator::new(
            index.as_ref(),
            &mut scheduler,
            &mut budget,
            &mut queue,
            fetch_config,
        );
        let monotonic_origin = Instant::now();
        while !stop.load(Ordering::Acquire) {
            let wall_now_ms = SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .map_err(|error| error.to_string())?
                .as_millis()
                .min(u64::MAX as u128) as u64;
            let monotonic_now_ms = monotonic_origin
                .elapsed()
                .as_millis()
                .min(u64::MAX as u128) as u64;
            match coordinator
                .crawl_next(wall_now_ms, monotonic_now_ms, &product_token)
                .await
            {
                Ok(Some(CrawlDecision::Indexed {
                    final_url,
                    discovered_links,
                    body_bytes,
                    ..
                })) => println!(
                    "INDEXED {final_url} ({body_bytes} bytes; {discovered_links} same-origin links queued)"
                ),
                Ok(Some(CrawlDecision::Deferred { retry_at_ms })) => {
                    println!("Deferred until Unix ms {retry_at_ms}");
                    tokio::time::sleep(Duration::from_secs(1)).await;
                }
                Ok(Some(CrawlDecision::SkippedRobots { url })) => {
                    println!("ROBOTS DENIED {url}");
                }
                Ok(None) => tokio::time::sleep(Duration::from_secs(2)).await,
                Err(error @ CoordinatorError::Queue(_))
                | Err(error @ CoordinatorError::CrawlBudget(_)) => {
                    return Err(format!("crawler reached a terminal condition: {error:?}"));
                }
                Err(error) => {
                    eprintln!("Crawl attempt deferred after error: {error:?}");
                    tokio::time::sleep(Duration::from_secs(2)).await;
                }
            }
        }
    }
    api_handle.await.map_err(|error| format!("search API task failed: {error}"))?
        .map_err(|error| format!("search API stopped unexpectedly: {error}"))?;
    println!(
        "Stopped. {} pages indexed; {} bytes fetched in this process.",
        budget.pages(),
        budget.total_bytes()
    );
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use luo_search::SearchDocument;

    #[tokio::test]
    async fn local_search_api_returns_only_persisted_luo_index_hits() {
        let path = std::env::temp_dir().join(format!(
            "luo-search-api-test-{}-{}.idx",
            std::process::id(),
            SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_nanos()
        ));
        let index = PersistentSearchIndex::open(&path).unwrap();
        index.upsert(SearchDocument {
            id: "api-test-doc".to_owned(),
            url: "https://example.org/luo".to_owned(),
            title: "Luo independent search".to_owned(),
            snippet: "First-party index result".to_owned(),
            body: "luoindependentneedle crawler index".to_owned(),
        }).unwrap();
        let state = SearchApiState { index: Arc::new(index) };
        let response = search_api(
            State(state.clone()),
            Query(SearchParams { q: "luoindependentneedle".to_owned(), limit: Some(100) }),
        ).await.unwrap().0;
        assert_eq!(response.query, "luoindependentneedle");
        assert_eq!(response.count, 1);
        assert_eq!(response.results[0].url, "https://example.org/luo");
        assert!(response.results[0].title.contains("Luo independent search"));

        let invalid = search_api(
            State(state),
            Query(SearchParams { q: " ".to_owned(), limit: None }),
        ).await;
        assert!(matches!(invalid, Err((axum::http::StatusCode::BAD_REQUEST, _))));
        std::fs::remove_file(&path).unwrap();
        let _ = std::fs::remove_file(format!("{}.wal", path.display()));
        let _ = std::fs::remove_file(format!("{}.lock", path.display()));
    }

    #[test]
    fn durable_data_directory_cannot_be_retargeted_to_another_origin() {
        let path = std::env::temp_dir().join(format!(
            "luo-crawl-origin-lock-{}-{}",
            std::process::id(),
            SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_nanos()
        ));
        std::fs::create_dir_all(&path).unwrap();
        assert!(pin_seed_origin(&path, "https://example.org/start").is_ok());
        assert!(pin_seed_origin(&path, "https://example.org/another-page").is_ok());
        assert!(pin_seed_origin(&path, "https://example.net/").is_err());
        assert!(pin_seed_origin(&path, "http://example.org/").is_err());
        std::fs::write(path.join("origin.lock"), vec![b'x'; 513]).unwrap();
        assert!(pin_seed_origin(&path, "https://example.org/").is_err());
        std::fs::remove_dir_all(path).unwrap();
    }
}
