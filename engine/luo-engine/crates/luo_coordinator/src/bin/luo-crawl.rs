//! First runnable Luo Search crawler.
//!
//! Usage:
//!   cargo run --release -p luo_coordinator --bin luo-crawl -- <seed-https-url> <data-dir> <crawler-product-token>
//!
//! The process runs until Ctrl+C. Queue and index state are durable; crawl
//! budgets and robots cache are intentionally process-local in this first MVP.

use std::env;
use std::fs::OpenOptions;
use std::io::{Read, Write};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use luo_coordinator::{CoordinatorError, CrawlCoordinator, CrawlDecision, CrawlQueue};
use luo_crawler::{
    validate_crawl_url, CrawlBudget, CrawlBudgetConfig, HostScheduler, SchedulerConfig,
};
use luo_fetch::FetchConfig;
use luo_search::PersistentSearchIndex;

#[tokio::main]
async fn main() {
    if let Err(error) = run().await {
        eprintln!("Luo crawler stopped: {error}");
        std::process::exit(1);
    }
}

fn parse_max_pages(value: Option<&str>) -> Result<usize, String> {
    let Some(value) = value else { return Ok(100) };
    let parsed = value
        .strip_prefix("--max-pages=")
        .ok_or_else(|| "optional fourth argument must be --max-pages=N".to_owned())?
        .parse::<usize>()
        .map_err(|_| "max pages must be an integer from 1 to 100".to_owned())?;
    if !(1..=100).contains(&parsed) {
        return Err("max pages must be an integer from 1 to 100".to_owned());
    }
    Ok(parsed)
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
        Ok(mut file) => {
            if let Err(error) = file
                .write_all(origin.as_bytes())
                .and_then(|()| file.sync_all())
            {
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
                Err(
                    "data directory is pinned to a different origin; refusing to retarget it"
                        .to_owned(),
                )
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
    let max_pages = parse_max_pages(args.next().as_deref())?;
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
    let index = PersistentSearchIndex::open(data_dir.join("search.idx"))
        .map_err(|error| format!("{error:?}"))?;
    let mut queue =
        CrawlQueue::open(data_dir.join("frontier.queue")).map_err(|error| format!("{error:?}"))?;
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
        max_pages,
        max_pages_per_host: max_pages,
        max_page_bytes: 2 * 1024 * 1024,
        max_total_bytes: 100 * 1024 * 1024,
        max_redirects: 5,
    })
    .map_err(|error| format!("{error:?}"))?;
    let fetch_config = FetchConfig {
        user_agent: format!("{product_token}/0.1 (+https://luo.local/bot)"),
        ..FetchConfig::default()
    };

    let stop = Arc::new(AtomicBool::new(false));
    let signal_stop = Arc::clone(&stop);
    tokio::spawn(async move {
        if tokio::signal::ctrl_c().await.is_ok() {
            signal_stop.store(true, Ordering::Release);
        }
    });

    println!("Luo Search crawler started.");
    println!("Index: {}", data_dir.join("search.idx").display());
    println!("Frontier: {}", data_dir.join("frontier.queue").display());
    println!(
        "Scope: HTTPS; one request at a time; 1s host politeness delay; {max_pages}-page process budget."
    );
    println!("Press Ctrl+C to stop safely.");

    {
        let mut coordinator = CrawlCoordinator::new(
            &index,
            &mut scheduler,
            &mut budget,
            &mut queue,
            fetch_config,
        );
        let monotonic_origin = Instant::now();
        let mut indexed_pages = 0usize;
        while !stop.load(Ordering::Acquire) {
            let wall_now_ms = SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .map_err(|error| error.to_string())?
                .as_millis()
                .min(u64::MAX as u128) as u64;
            let monotonic_now_ms =
                monotonic_origin.elapsed().as_millis().min(u64::MAX as u128) as u64;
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
                    println!(
                        "INDEXED {final_url} ({body_bytes} bytes; {discovered_links} same-origin links queued)"
                    );
                    indexed_pages += 1;
                    if indexed_pages >= max_pages {
                        println!("Reached the configured {max_pages}-page run limit.");
                        break;
                    }
                }
                Ok(Some(CrawlDecision::Deferred { retry_at_ms })) => {
                    println!("Deferred until Unix ms {retry_at_ms}");
                    tokio::time::sleep(Duration::from_secs(1)).await;
                }
                Ok(Some(CrawlDecision::SkippedRobots { url })) => {
                    println!("ROBOTS DENIED {url}");
                }
                Ok(None) if coordinator.pending_urls() == 0 => {
                    println!("Crawl frontier is empty; finishing this run.");
                    break;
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

    #[test]
    fn max_pages_argument_is_bounded_and_defaults_to_one_hundred() {
        assert_eq!(parse_max_pages(None).unwrap(), 100);
        assert_eq!(parse_max_pages(Some("--max-pages=1")).unwrap(), 1);
        assert_eq!(parse_max_pages(Some("--max-pages=100")).unwrap(), 100);
        assert!(parse_max_pages(Some("--max-pages=0")).is_err());
        assert!(parse_max_pages(Some("--max-pages=101")).is_err());
        assert!(parse_max_pages(Some("--max-pages=abc")).is_err());
        assert!(parse_max_pages(Some("100")).is_err());
    }

    #[test]
    fn durable_data_directory_cannot_be_retargeted_to_another_origin() {
        let path = std::env::temp_dir().join(format!(
            "luo-crawl-origin-lock-{}-{}",
            std::process::id(),
            SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .unwrap()
                .as_nanos()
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
