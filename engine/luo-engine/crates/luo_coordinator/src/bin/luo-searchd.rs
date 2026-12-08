//! Luo Search API and optional in-process crawler.
//!
//! Search-only:
//!   luo-searchd <data-dir> [127.0.0.1:8765]
//!
//! Search plus crawler (one shared index, safe concurrent reads/writes):
//!   luo-searchd <data-dir> [127.0.0.1:8765] --crawl-seed=https://example.org/ --crawler-token=LuoBot --max-pages=100
//!
//! The HTTP listener is loopback-only. Put a separately hardened TLS reverse
//! proxy in front of it for remote clients; never expose this listener directly.

use std::collections::{BTreeSet, HashSet, VecDeque};
use std::env;
use std::fs::{File, OpenOptions};
use std::io::{Read, Write};
use std::net::SocketAddr;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU8, AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use axum::extract::{DefaultBodyLimit, State};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use luo_coordinator::{
    retrieve_robots_policy, CoordinatorError, CrawlCoordinator, CrawlDecision, CrawlQueue,
    OriginRobotsPolicy,
};
use luo_crawler::{
    parse_sitemap_xml, validate_crawl_url, CrawlBudget, CrawlBudgetConfig, HostScheduler,
    SchedulerConfig, SitemapKind, MAX_SITEMAP_BYTES,
};
use luo_fetch::{fetch_sitemap_once, FetchConfig, FetchOutcome};
use luo_search::{PersistentSearchIndex, SearchHit};
use serde::{Deserialize, Serialize};

#[derive(Clone)]
struct AppState {
    index: Arc<PersistentSearchIndex>,
    crawler: Option<Arc<CrawlerStatus>>,
}

/// Lock-free runtime snapshot shared by the crawler worker and health API.
struct CrawlerStatus {
    state: AtomicU8, // 1 running, 2 completed, 3 failed
    indexed_pages: AtomicUsize,
}

impl CrawlerStatus {
    fn new() -> Self {
        Self {
            state: AtomicU8::new(1),
            indexed_pages: AtomicUsize::new(0),
        }
    }

    fn label(&self) -> &'static str {
        match self.state.load(Ordering::Acquire) {
            1 => "running",
            2 => "completed",
            3 => "failed",
            _ => "disabled",
        }
    }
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
    crawler: &'static str,
    crawler_indexed_pages: usize,
}

#[derive(Debug, Serialize)]
struct ErrorResponse {
    error: String,
}

#[derive(Debug)]
struct ApiError(StatusCode, &'static str);

impl IntoResponse for ApiError {
    fn into_response(self) -> Response {
        (
            self.0,
            Json(ErrorResponse {
                error: self.1.to_owned(),
            }),
        )
            .into_response()
    }
}

fn validate_search_request(request: SearchRequest) -> Result<(String, usize), ApiError> {
    let query = request.query.trim();
    if query.is_empty() {
        return Err(ApiError(StatusCode::BAD_REQUEST, "query must not be empty"));
    }
    if query.chars().count() > 512 {
        return Err(ApiError(
            StatusCode::BAD_REQUEST,
            "query exceeds 512 characters",
        ));
    }
    if query.chars().any(char::is_control) {
        return Err(ApiError(
            StatusCode::BAD_REQUEST,
            "query contains control characters",
        ));
    }
    let limit = request.limit.unwrap_or(10);
    if !(1..=20).contains(&limit) {
        return Err(ApiError(
            StatusCode::BAD_REQUEST,
            "limit must be between 1 and 20",
        ));
    }
    Ok((query.to_owned(), limit))
}

async fn health(State(state): State<AppState>) -> Result<Json<HealthResponse>, ApiError> {
    let indexed_documents = state
        .index
        .len()
        .map_err(|_| ApiError(StatusCode::INTERNAL_SERVER_ERROR, "index unavailable"))?;
    let crawler = state.crawler.as_deref();
    Ok(Json(HealthResponse {
        status: "ok",
        indexed_documents,
        crawler: crawler.map_or("disabled", CrawlerStatus::label),
        crawler_indexed_pages: crawler
            .map_or(0, |status| status.indexed_pages.load(Ordering::Acquire)),
    }))
}

async fn search(
    State(state): State<AppState>,
    Json(request): Json<SearchRequest>,
) -> Result<Json<SearchResponse>, ApiError> {
    let (query, limit) = validate_search_request(request)?;
    let results = state
        .index
        .search(&query, limit)
        .map_err(|error| match error {
            luo_search::StoreError::Index(luo_search::IndexError::InvalidQuery) => ApiError(
                StatusCode::BAD_REQUEST,
                "query does not contain a supported number of searchable terms",
            ),
            _ => ApiError(
                StatusCode::INTERNAL_SERVER_ERROR,
                "search index unavailable",
            ),
        })?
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

async fn shutdown_signal(stop: Arc<AtomicBool>) {
    let _ = tokio::signal::ctrl_c().await;
    stop.store(true, Ordering::Release);
}

fn pin_seed_origin(data_dir: &std::path::Path, seed: &str) -> Result<(), String> {
    let target = validate_crawl_url(seed)
        .map_err(|_| "seed URL is not a valid HTTPS crawl URL".to_owned())?;
    if !target.is_https() {
        return Err("seed URL must use HTTPS".to_owned());
    }
    let origin = format!("https://{}:{}", target.host(), target.port());
    let lock_path = data_dir.join("origin.lock");
    match OpenOptions::new()
        .write(true)
        .create_new(true)
        .open(&lock_path)
    {
        Ok(mut file) => file
            .write_all(origin.as_bytes())
            .and_then(|()| file.sync_all())
            .map_err(|error| format!("cannot persist seed origin lock: {error}")),
        Err(error) if error.kind() == std::io::ErrorKind::AlreadyExists => {
            let metadata = std::fs::symlink_metadata(&lock_path)
                .map_err(|error| format!("cannot inspect seed origin lock: {error}"))?;
            if !metadata.file_type().is_file() || metadata.len() > 512 {
                return Err("seed origin lock is not a valid regular file".to_owned());
            }
            let mut stored = Vec::new();
            File::open(&lock_path)
                .and_then(|file| file.take(513).read_to_end(&mut stored))
                .map_err(|error| format!("cannot read seed origin lock: {error}"))?;
            if stored.len() > 512 {
                return Err("seed origin lock exceeds its size limit".to_owned());
            }
            if stored == origin.as_bytes() {
                Ok(())
            } else {
                Err(
                    "data directory is pinned to a different origin; refusing to retarget it"
                        .to_owned(),
                )
            }
        }
        Err(error) => Err(format!("cannot create seed origin lock: {error}")),
    }
}

fn pin_seed_origins(data_dir: &std::path::Path, seeds: &[String]) -> Result<(), String> {
    if seeds.is_empty() || seeds.len() > 20 {
        return Err("provide between 1 and 20 HTTPS crawl seeds".to_owned());
    }
    let mut origins = BTreeSet::new();
    for seed in seeds {
        let target =
            validate_crawl_url(seed).map_err(|_| format!("invalid HTTPS crawl seed: {seed}"))?;
        if !target.is_https() {
            return Err("all crawl seeds must use HTTPS".to_owned());
        }
        origins.insert(format!("https://{}:{}", target.host(), target.port()));
    }
    let expected = origins.into_iter().collect::<Vec<_>>().join("\n");
    let single_origin = expected.lines().count() == 1;
    let lock_path = data_dir.join("origins.lock");
    match OpenOptions::new()
        .write(true)
        .create_new(true)
        .open(&lock_path)
    {
        Ok(mut file) => {
            if single_origin {
                // Preserve compatibility with a data directory created by luo-crawl.
                if let Err(error) = pin_seed_origin(data_dir, &seeds[0]) {
                    let _ = std::fs::remove_file(&lock_path);
                    return Err(error);
                }
            } else if data_dir.join("origin.lock").exists() {
                let _ = std::fs::remove_file(&lock_path);
                return Err("multi-origin crawling requires a fresh data directory".to_owned());
            }
            file.write_all(expected.as_bytes())
                .and_then(|()| file.sync_all())
                .map_err(|error| format!("cannot persist crawl origin allowlist: {error}"))
        }
        Err(error) if error.kind() == std::io::ErrorKind::AlreadyExists => {
            let metadata = std::fs::symlink_metadata(&lock_path)
                .map_err(|error| format!("cannot inspect crawl origin allowlist: {error}"))?;
            if !metadata.file_type().is_file() || metadata.len() > 16 * 1024 {
                return Err("crawl origin allowlist is not a valid regular file".to_owned());
            }
            let mut stored = Vec::new();
            File::open(&lock_path)
                .and_then(|file| file.take((16 * 1024) + 1).read_to_end(&mut stored))
                .map_err(|error| format!("cannot read crawl origin allowlist: {error}"))?;
            if stored.len() > 16 * 1024 {
                return Err("crawl origin allowlist exceeds its size limit".to_owned());
            }
            if stored == expected.as_bytes() {
                Ok(())
            } else {
                Err("data directory is pinned to a different set of origins; use the same seeds or a new directory".to_owned())
            }
        }
        Err(error) => Err(format!("cannot create crawl origin allowlist: {error}")),
    }
}

fn parse_max_pages(value: &str) -> Result<usize, String> {
    let pages = value
        .parse::<usize>()
        .map_err(|_| "max-pages must be an integer from 1 to 100".to_owned())?;
    if !(1..=100).contains(&pages) {
        return Err("max-pages must be an integer from 1 to 100".to_owned());
    }
    Ok(pages)
}

fn validate_crawler_token(token: &str) -> Result<(), String> {
    if token.trim().is_empty()
        || token.len() > 64
        || !token
            .bytes()
            .all(|byte| byte.is_ascii_alphanumeric() || byte == b'-' || byte == b'_')
    {
        return Err("crawler token must be 1-64 ASCII letters, digits, '-' or '_'".to_owned());
    }
    Ok(())
}

fn same_https_origin(left: &str, right: &str) -> bool {
    match (validate_crawl_url(left), validate_crawl_url(right)) {
        (Ok(a), Ok(b)) => {
            a.is_https() && b.is_https() && a.host() == b.host() && a.port() == b.port()
        }
        _ => false,
    }
}

async fn discover_sitemap_pages(
    seeds: &[String],
    fetch_config: &FetchConfig,
    product_token: &str,
) -> Result<(Vec<OriginRobotsPolicy>, Vec<String>), String> {
    const MAX_SITEMAP_FILES_PER_RUN: usize = 20;
    const MAX_DISCOVERED_PAGES_PER_RUN: usize = 5_000;

    let mut policies: Vec<(String, OriginRobotsPolicy)> = Vec::new();
    let mut origin_seen = BTreeSet::new();
    let mut sitemap_frontier: VecDeque<(String, String, u8)> = VecDeque::new();
    let mut sitemap_seen = HashSet::new();

    for seed in seeds {
        let target =
            validate_crawl_url(seed).map_err(|_| format!("invalid sitemap seed: {seed}"))?;
        let origin_key = format!("https://{}:{}", target.host(), target.port());
        if !origin_seen.insert(origin_key) {
            continue;
        }

        let policy = retrieve_robots_policy(seed, fetch_config, product_token)
            .await
            .map_err(|error| format!("cannot retrieve robots policy for {seed}: {error:?}"))?;
        if !policy.is_fail_closed() {
            let mut candidates = policy
                .sitemaps()
                .iter()
                .filter(|sitemap| same_https_origin(seed, sitemap) && policy.can_fetch(sitemap))
                .cloned()
                .collect::<Vec<_>>();
            if candidates.is_empty() {
                let conventional =
                    format!("https://{}:{}/sitemap.xml", target.host(), target.port());
                if policy.can_fetch(&conventional) {
                    candidates.push(conventional);
                }
            }
            for sitemap in candidates {
                if sitemap_seen.insert(sitemap.clone()) {
                    sitemap_frontier.push_back((sitemap, seed.clone(), 0));
                }
            }
        }
        policies.push((seed.clone(), policy));
    }

    let mut sitemap_pages = Vec::new();
    let mut attempted_sitemaps = 0usize;
    let mut final_politeness_delay_ms = 0u64;
    while attempted_sitemaps < MAX_SITEMAP_FILES_PER_RUN {
        let Some((sitemap_url, seed, depth)) = sitemap_frontier.pop_front() else {
            break;
        };
        let Some((_, policy)) = policies
            .iter()
            .find(|(origin_seed, _)| same_https_origin(origin_seed, &seed))
        else {
            continue;
        };
        if policy.is_fail_closed()
            || !same_https_origin(&seed, &sitemap_url)
            || !policy.can_fetch(&sitemap_url)
        {
            continue;
        }

        let delay = policy.crawl_delay_ms().unwrap_or(1_000).max(1_000);
        tokio::time::sleep(Duration::from_millis(delay)).await;
        final_politeness_delay_ms = delay;
        attempted_sitemaps += 1;
        let mut bounded_config = fetch_config.clone();
        bounded_config.max_body_bytes = bounded_config.max_body_bytes.min(MAX_SITEMAP_BYTES as u64);
        match fetch_sitemap_once(&sitemap_url, &bounded_config).await {
            Ok(FetchOutcome::Page { body, .. }) => match parse_sitemap_xml(&body) {
                Ok(parsed) if parsed.kind == SitemapKind::UrlSet => {
                    for location in parsed.locations {
                        if sitemap_pages.len() >= MAX_DISCOVERED_PAGES_PER_RUN {
                            break;
                        }
                        if same_https_origin(&seed, &location) && policy.can_fetch(&location) {
                            sitemap_pages.push(location);
                        }
                    }
                }
                Ok(parsed) if parsed.kind == SitemapKind::Index && depth == 0 => {
                    for child in parsed.locations {
                        if sitemap_frontier.len() + attempted_sitemaps >= MAX_SITEMAP_FILES_PER_RUN
                        {
                            break;
                        }
                        if same_https_origin(&seed, &child)
                            && policy.can_fetch(&child)
                            && sitemap_seen.insert(child.clone())
                        {
                            sitemap_frontier.push_back((child, seed.clone(), 1));
                        }
                    }
                }
                Ok(_) => {}
                Err(error) => eprintln!("Luo crawler: rejected sitemap {sitemap_url}: {error:?}"),
            },
            Ok(FetchOutcome::Redirect { .. }) => {
                eprintln!("Luo crawler: ignored sitemap redirect outside the explicit fetch policy: {sitemap_url}");
            }
            Ok(FetchOutcome::RobotsStatus { .. }) => {}
            Err(error) => {
                eprintln!("Luo crawler: sitemap fetch failed for {sitemap_url}: {error:?}")
            }
        }
    }

    if final_politeness_delay_ms > 0 {
        tokio::time::sleep(Duration::from_millis(final_politeness_delay_ms)).await;
    }
    let mut deduplicated = HashSet::new();
    sitemap_pages.retain(|url| deduplicated.insert(url.clone()));
    Ok((
        policies.into_iter().map(|(_, policy)| policy).collect(),
        sitemap_pages,
    ))
}

async fn crawl_worker(
    index: Arc<PersistentSearchIndex>,
    data_dir: PathBuf,
    seeds: Vec<String>,
    product_token: String,
    max_pages: usize,
    stop: Arc<AtomicBool>,
    status: Arc<CrawlerStatus>,
) -> Result<(), String> {
    let mut queue = CrawlQueue::open(data_dir.join("frontier.queue"))
        .map_err(|error| format!("cannot open crawl frontier: {error:?}"))?;
    queue.validate_allowed_origins(&seeds).map_err(|error| {
        format!("crawl frontier violates configured origin allowlist: {error:?}")
    })?;
    let mut added = 0usize;
    for seed in &seeds {
        let target =
            validate_crawl_url(seed).map_err(|_| format!("invalid HTTPS crawl seed: {seed}"))?;
        if !target.is_https() {
            return Err("all crawl seeds must use HTTPS".to_owned());
        }
        if queue
            .try_enqueue(seed.clone(), 0)
            .map_err(|error| format!("cannot queue seed: {error:?}"))?
        {
            added += 1;
        }
    }

    let fetch_config = FetchConfig {
        user_agent: format!("{product_token}/0.1 (+https://luo.local/bot)"),
        ..FetchConfig::default()
    };
    let (robots_policies, sitemap_pages) =
        discover_sitemap_pages(&seeds, &fetch_config, &product_token).await?;
    let sitemap_added = queue
        .try_enqueue_batch(sitemap_pages.into_iter().map(|url| (url, 1)))
        .map_err(|error| format!("cannot queue Sitemap URLs: {error:?}"))?;
    eprintln!(
        "Luo crawler: queued {added} new seeds and {sitemap_added} Sitemap URLs; {} URLs pending.",
        queue.len()
    );

    let mut scheduler = HostScheduler::new(SchedulerConfig {
        max_global_in_flight: 1,
        max_per_host_in_flight: 1,
        default_delay_ms: 1_000,
    })
    .map_err(|error| format!("scheduler configuration failed: {error:?}"))?;
    let mut budget = CrawlBudget::new(CrawlBudgetConfig {
        max_pages,
        max_pages_per_host: max_pages,
        max_page_bytes: 2 * 1024 * 1024,
        max_total_bytes: 100 * 1024 * 1024,
        max_redirects: 5,
    })
    .map_err(|error| format!("crawl budget configuration failed: {error:?}"))?;
    let mut coordinator = CrawlCoordinator::new(
        index.as_ref(),
        &mut scheduler,
        &mut budget,
        &mut queue,
        fetch_config,
    );
    let policy_now_ms = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_err(|error| error.to_string())?
        .as_millis()
        .min(u64::MAX as u128) as u64;
    for policy in robots_policies {
        coordinator
            .prime_robots_policy(policy, policy_now_ms)
            .map_err(|error| format!("cannot cache preflight robots policy: {error:?}"))?;
    }
    let monotonic_origin = Instant::now();
    let mut indexed_pages = 0usize;
    eprintln!("Luo crawler: active; max {max_pages} pages this process.");
    while !stop.load(Ordering::Acquire) && indexed_pages < max_pages {
        let wall_now_ms = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map_err(|error| error.to_string())?
            .as_millis()
            .min(u64::MAX as u128) as u64;
        let monotonic_now_ms = monotonic_origin.elapsed().as_millis().min(u64::MAX as u128) as u64;
        match coordinator
            .crawl_next(wall_now_ms, monotonic_now_ms, &product_token)
            .await
        {
            Ok(Some(CrawlDecision::Indexed {
                final_url,
                discovered_links,
                body_bytes,
                ..
            })) => {
                eprintln!("Luo crawler: indexed {final_url} ({body_bytes} bytes; {discovered_links} links queued)");
                indexed_pages += 1;
                status.indexed_pages.store(indexed_pages, Ordering::Release);
            }
            Ok(Some(CrawlDecision::Deferred { retry_at_ms })) => {
                eprintln!("Luo crawler: deferred until {retry_at_ms}");
                tokio::time::sleep(Duration::from_secs(1)).await;
            }
            Ok(Some(CrawlDecision::SkippedRobots { url })) => {
                eprintln!("Luo crawler: robots denied {url}");
            }
            Ok(None) if coordinator.pending_urls() == 0 => {
                eprintln!("Luo crawler: frontier empty; worker finished.");
                break;
            }
            Ok(None) => tokio::time::sleep(Duration::from_secs(2)).await,
            Err(error @ CoordinatorError::Queue(_))
            | Err(error @ CoordinatorError::CrawlBudget(_)) => {
                return Err(format!("crawler reached terminal condition: {error:?}"));
            }
            Err(error) => {
                eprintln!("Luo crawler: attempt deferred after error: {error:?}");
                tokio::time::sleep(Duration::from_secs(2)).await;
            }
        }
    }
    eprintln!("Luo crawler: stopped after {indexed_pages} indexed pages; budget used {} pages / {} bytes.",
        budget.pages(), budget.total_bytes());
    status.state.store(2, Ordering::Release);
    Ok(())
}

async fn run() -> Result<(), String> {
    let mut args = env::args().skip(1);
    let Some(data_dir_arg) = args.next() else {
        return Err("usage: luo-searchd <data-dir> [127.0.0.1:8765] [--crawl-seed=https://... (repeat up to 20)] [--crawler-token=TOKEN] [--max-pages=1..100]".to_owned());
    };
    if data_dir_arg == "--help" || data_dir_arg == "-h" {
        println!("Usage: luo-searchd <data-dir> [127.0.0.1:8765] [--crawl-seed=https://...] [--crawler-token=TOKEN] [--max-pages=1..100]");
        println!("Search API binds to loopback only. Optional crawler shares the same in-process index safely.");
        return Ok(());
    }
    let data_dir = PathBuf::from(data_dir_arg);
    let mut bind = "127.0.0.1:8765".parse::<SocketAddr>().unwrap();
    let mut crawl_seeds: Vec<String> = Vec::new();
    let mut crawler_token: Option<String> = None;
    let mut max_pages = 100usize;
    let mut bind_seen = false;
    for arg in args {
        if let Some(value) = arg.strip_prefix("--crawl-seed=") {
            if crawl_seeds.len() >= 20 {
                return Err("a maximum of 20 crawl seeds is allowed".to_owned());
            }
            crawl_seeds.push(value.to_owned());
        } else if let Some(value) = arg.strip_prefix("--crawler-token=") {
            if crawler_token.replace(value.to_owned()).is_some() {
                return Err("duplicate --crawler-token".to_owned());
            }
        } else if let Some(value) = arg.strip_prefix("--max-pages=") {
            max_pages = parse_max_pages(value)?;
        } else if !arg.starts_with("--") && !bind_seen {
            bind = arg.parse().map_err(|_| "invalid bind address".to_owned())?;
            bind_seen = true;
        } else {
            return Err(format!("unexpected argument: {arg}"));
        }
    }
    if !bind.ip().is_loopback() {
        return Err("Luo Search API may bind only to a loopback address".to_owned());
    }
    if crawl_seeds.is_empty() != crawler_token.is_none() {
        return Err("--crawl-seed and --crawler-token must be supplied together".to_owned());
    }
    if let Some(token) = crawler_token.as_deref() {
        validate_crawler_token(token)?;
    }
    for seed in &crawl_seeds {
        let target =
            validate_crawl_url(seed).map_err(|_| format!("invalid HTTPS crawl seed: {seed}"))?;
        if !target.is_https() {
            return Err("all crawl seeds must use HTTPS".to_owned());
        }
    }

    std::fs::create_dir_all(&data_dir)
        .map_err(|error| format!("cannot create data directory: {error}"))?;
    if !crawl_seeds.is_empty() {
        pin_seed_origins(&data_dir, &crawl_seeds)?;
    }
    let index = Arc::new(
        PersistentSearchIndex::open(data_dir.join("search.idx"))
            .map_err(|error| format!("cannot open Luo index: {error:?}"))?,
    );
    let listener = tokio::net::TcpListener::bind(bind)
        .await
        .map_err(|error| format!("cannot bind local search API: {error}"))?;

    let stop = Arc::new(AtomicBool::new(false));
    let crawler_enabled = !crawl_seeds.is_empty();
    let crawler_status = crawler_enabled.then(|| Arc::new(CrawlerStatus::new()));
    if let Some(token) = crawler_token {
        let seeds = crawl_seeds;
        let worker_index = Arc::clone(&index);
        let worker_stop = Arc::clone(&stop);
        let worker_dir = data_dir.clone();
        let worker_status = Arc::clone(
            crawler_status
                .as_ref()
                .expect("crawler status exists when enabled"),
        );
        tokio::spawn(async move {
            if let Err(error) = crawl_worker(
                worker_index,
                worker_dir,
                seeds,
                token,
                max_pages,
                worker_stop,
                Arc::clone(&worker_status),
            )
            .await
            {
                worker_status.state.store(3, Ordering::Release);
                eprintln!("Luo crawler worker stopped: {error}");
            }
        });
    }

    println!("Luo Search API ready at http://{bind}");
    println!("GET /health");
    println!("POST /v1/search with JSON {{\"query\":\"...\",\"limit\":10}}");
    println!("Loopback-only. Use a hardened TLS reverse proxy for remote mobile access.");
    if !crawler_enabled {
        println!("Search-only mode; no crawler worker configured.");
    }

    axum::serve(
        listener,
        app(AppState {
            index,
            crawler: crawler_status,
        }),
    )
    .with_graceful_shutdown(shutdown_signal(stop))
    .await
    .map_err(|error| format!("search API server failed: {error}"))?;
    Ok(())
}

#[tokio::main]
async fn main() {
    if let Err(error) = run().await {
        eprintln!("Luo Search node stopped: {error}");
        std::process::exit(1);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sitemap_discovery_is_restricted_to_exact_https_origin() {
        assert!(same_https_origin(
            "https://example.org/start",
            "https://example.org/sitemap.xml"
        ));
        assert!(!same_https_origin(
            "https://example.org/start",
            "https://www.example.org/sitemap.xml"
        ));
        assert!(!same_https_origin(
            "https://example.org:443/start",
            "https://example.org:8443/sitemap.xml"
        ));
        assert!(!same_https_origin(
            "https://example.org/start",
            "http://example.org/sitemap.xml"
        ));
        assert!(!same_https_origin(
            "https://example.org/start",
            "https://127.0.0.1/sitemap.xml"
        ));
    }

    use luo_search::SearchDocument;
    use std::time::SystemTime;

    #[tokio::test]
    async fn search_handler_returns_only_documents_from_the_luo_index() {
        let path = std::env::temp_dir().join(format!(
            "luo-searchd-handler-{}-{}.idx",
            std::process::id(),
            SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        let index = PersistentSearchIndex::open(&path).unwrap();
        index
            .upsert(SearchDocument {
                id: "searchd-handler-doc".to_owned(),
                url: "https://example.org/luo".to_owned(),
                title: "Luo first-party search".to_owned(),
                snippet: "Local indexed result".to_owned(),
                body: "luofirstpartyneedle crawler index".to_owned(),
            })
            .unwrap();
        let response = search(
            State(AppState {
                index: Arc::new(index),
                crawler: None,
            }),
            Json(SearchRequest {
                query: "luofirstpartyneedle".to_owned(),
                limit: Some(10),
            }),
        )
        .await
        .unwrap()
        .0;
        assert_eq!(response.query, "luofirstpartyneedle");
        assert_eq!(response.results.len(), 1);
        assert_eq!(response.results[0].url, "https://example.org/luo");
        assert_eq!(response.results[0].title, "Luo first-party search");
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(format!("{}.wal", path.display()));
        let _ = std::fs::remove_file(format!("{}.lock", path.display()));
    }

    #[tokio::test]
    async fn search_handler_rejects_unsupported_term_count_as_bad_request() {
        let path = std::env::temp_dir().join(format!(
            "luo-searchd-invalid-query-{}-{}.idx",
            std::process::id(),
            SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        let index = PersistentSearchIndex::open(&path).unwrap();
        let query = (0..65).map(|_| "term").collect::<Vec<_>>().join(" ");
        let error = search(
            State(AppState {
                index: Arc::new(index),
                crawler: None,
            }),
            Json(SearchRequest {
                query,
                limit: Some(10),
            }),
        )
        .await
        .unwrap_err();
        assert_eq!(error.0, StatusCode::BAD_REQUEST);
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(format!("{}.wal", path.display()));
        let _ = std::fs::remove_file(format!("{}.lock", path.display()));
    }

    #[test]
    fn validates_search_query_and_result_limit() {
        assert_eq!(
            validate_search_request(SearchRequest {
                query: "  luo engine  ".to_owned(),
                limit: None
            })
            .unwrap(),
            ("luo engine".to_owned(), 10)
        );
        assert!(validate_search_request(SearchRequest {
            query: " ".to_owned(),
            limit: None
        })
        .is_err());
        assert!(validate_search_request(SearchRequest {
            query: "x".repeat(513),
            limit: None
        })
        .is_err());
        assert!(validate_search_request(SearchRequest {
            query: "hello\nworld".to_owned(),
            limit: None
        })
        .is_err());
        assert!(validate_search_request(SearchRequest {
            query: "hello".to_owned(),
            limit: Some(0)
        })
        .is_err());
        assert!(validate_search_request(SearchRequest {
            query: "hello".to_owned(),
            limit: Some(21)
        })
        .is_err());
    }

    #[test]
    fn multi_origin_allowlist_is_durable_and_cannot_be_retargeted() {
        let path = std::env::temp_dir().join(format!(
            "luo-searchd-origins-{}-{}",
            std::process::id(),
            SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        std::fs::create_dir_all(&path).unwrap();
        let seeds = vec![
            "https://example.org/start".to_owned(),
            "https://example.net/".to_owned(),
        ];
        assert!(pin_seed_origins(&path, &seeds).is_ok());
        assert!(pin_seed_origins(&path, &seeds).is_ok());
        assert!(pin_seed_origins(&path, &seeds[..1]).is_err());
        let _ = std::fs::remove_dir_all(path);
    }

    #[test]
    fn integrated_crawler_data_directory_cannot_be_retargeted() {
        let path = std::env::temp_dir().join(format!(
            "luo-searchd-origin-{}-{}",
            std::process::id(),
            SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        std::fs::create_dir_all(&path).unwrap();
        assert!(pin_seed_origin(&path, "https://example.org/start").is_ok());
        assert!(pin_seed_origin(&path, "https://example.org/another").is_ok());
        assert!(pin_seed_origin(&path, "https://example.net/").is_err());
        assert!(pin_seed_origin(&path, "http://example.org/").is_err());
        std::fs::remove_dir_all(path).unwrap();
    }

    #[test]
    fn validates_crawler_token_and_page_budget() {
        assert!(validate_crawler_token("LuoBot").is_ok());
        assert!(validate_crawler_token("bad token").is_err());
        assert!(validate_crawler_token(&"x".repeat(65)).is_err());
        assert_eq!(parse_max_pages("1").unwrap(), 1);
        assert_eq!(parse_max_pages("100").unwrap(), 100);
        assert!(parse_max_pages("0").is_err());
        assert!(parse_max_pages("101").is_err());
        assert!(parse_max_pages("abc").is_err());
    }
}
