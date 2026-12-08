//! Conservative single-origin crawl coordinator for Luo Search.
//!
//! The coordinator is intentionally restrictive: it retrieves an origin's
//! robots policy over pinned HTTPS and refuses cross-origin redirects. Durable
//! queue processing is serialized; multi-origin support must fetch and cache
//! each destination's robots policy before following it.

use sha2::{Digest, Sha256};
use std::collections::{HashMap, HashSet, VecDeque};
use std::fs::{self, File, OpenOptions};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::str;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use luo_crawler::{
    validate_crawl_url, CrawlBudget, CrawlBudgetError, HostScheduler, RedirectTracker,
    ReservationDecision, RobotsPolicy, SchedulerError, StartDecision,
};
use luo_fetch::{fetch_once, fetch_robots_once, FetchConfig, FetchError, FetchOutcome};
use luo_pipeline::{ingest_html_page, IngestionError, PreparedPage};
use luo_search::PersistentSearchIndex;

const MAX_QUEUE_ITEMS: usize = 10_000;
const MAX_KNOWN_URLS: usize = 20_000;
const MAX_REDIRECTS: u8 = 5;
const MAX_QUEUE_FILE_BYTES: usize = 8 * 1024 * 1024;
const MAX_QUEUE_DEPTH: u16 = 64;
const MAX_QUEUE_RETRY_ATTEMPTS: u16 = 12;
const ROBOTS_CACHE_TTL_MS: u64 = 10 * 60 * 1_000;
const ROBOTS_FAILURE_RETRY_MS: u64 = 30_000;
const DEFAULT_POLITE_DELAY_MS: u64 = 1_000;
const DEFAULT_INDEX_WAL_COMPACTION_THRESHOLD_BYTES: u64 = 32 * 1024 * 1024;
const QUEUE_MAGIC: &[u8; 8] = b"LUOQ0001";
static QUEUE_TEMP_COUNTER: AtomicU64 = AtomicU64::new(0);

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum CoordinatorError {
    InvalidUrl,
    RobotsDenied,
    CrossOriginRedirect,
    Scheduler(SchedulerError),
    CrawlBudget(CrawlBudgetError),
    Fetch(FetchError),
    InvalidUtf8,
    Ingestion(IngestionError),
    Queue(QueueError),
    RobotsCacheCapacityReached,
    InvalidWorkerConfiguration,
    ClockUnavailable,
}

impl From<SchedulerError> for CoordinatorError {
    fn from(value: SchedulerError) -> Self {
        Self::Scheduler(value)
    }
}
impl From<CrawlBudgetError> for CoordinatorError {
    fn from(value: CrawlBudgetError) -> Self {
        Self::CrawlBudget(value)
    }
}
impl From<FetchError> for CoordinatorError {
    fn from(value: FetchError) -> Self {
        Self::Fetch(value)
    }
}
impl From<IngestionError> for CoordinatorError {
    fn from(value: IngestionError) -> Self {
        Self::Ingestion(value)
    }
}
impl From<QueueError> for CoordinatorError {
    fn from(value: QueueError) -> Self {
        Self::Queue(value)
    }
}

/// A robots policy explicitly bound to the host whose robots.txt produced it.
/// The caller is responsible for obtaining and parsing the policy from that origin;
/// this wrapper prevents accidentally reusing one host's policy for another host.
#[derive(Clone)]
pub struct OriginRobotsPolicy {
    host: String,
    port: u16,
    is_https: bool,
    fail_closed: bool,
    policy: RobotsPolicy,
}

impl OriginRobotsPolicy {
    pub fn bind(origin_url: &str, policy: RobotsPolicy) -> Result<Self, CoordinatorError> {
        let target = validate_crawl_url(origin_url).map_err(|_| CoordinatorError::InvalidUrl)?;
        Ok(Self {
            host: target.host().to_owned(),
            port: target.port(),
            is_https: target.is_https(),
            fail_closed: false,
            policy,
        })
    }

    pub fn can_fetch(&self, url: &str) -> bool {
        validate_crawl_url(url)
            .map(|target| {
                target.host() == self.host
                    && target.port() == self.port
                    && target.is_https() == self.is_https
                    && self.policy.can_fetch(target.canonical_url())
            })
            .unwrap_or(false)
    }

    pub fn crawl_delay_ms(&self) -> Option<u64> {
        self.policy.crawl_delay_ms()
    }
    pub fn sitemaps(&self) -> &[String] {
        self.policy.sitemaps()
    }
    pub fn is_fail_closed(&self) -> bool {
        self.fail_closed
    }
    pub fn host(&self) -> &str {
        &self.host
    }

    fn origin_key(&self) -> String {
        format!(
            "{}://{}:{}",
            if self.is_https { "https" } else { "http" },
            self.host,
            self.port
        )
    }

    /// Build a host-bound policy from robots.txt bytes after the caller has
    /// fetched them using the secure transport path.
    pub fn from_robots_text(
        robots_url: &str,
        body: &str,
        crawler_product_token: &str,
    ) -> Result<Self, CoordinatorError> {
        let policy = RobotsPolicy::parse(body, crawler_product_token);
        let fail_closed = policy.is_deny_all();
        let mut bound = Self::bind(robots_url, policy)?;
        bound.fail_closed = fail_closed;
        Ok(bound)
    }

    /// Fail-closed policy for unavailable, malformed, or unsafe robots retrieval.
    pub fn deny_all(robots_url: &str) -> Result<Self, CoordinatorError> {
        let mut policy = Self::bind(robots_url, RobotsPolicy::parse("", ""))?;
        policy.fail_closed = true;
        Ok(policy)
    }
}

/// Retrieve robots.txt for one HTTPS origin using the same pinned transport
/// as page fetches. Redirects are bounded and must remain on the exact host.
/// Any retrieval, decoding, or redirect failure produces a deny-all policy.
pub async fn retrieve_robots_policy(
    origin_url: &str,
    config: &FetchConfig,
    crawler_product_token: &str,
) -> Result<OriginRobotsPolicy, CoordinatorError> {
    let origin = validate_crawl_url(origin_url).map_err(|_| CoordinatorError::InvalidUrl)?;
    if !origin.is_https() {
        return Err(CoordinatorError::InvalidUrl);
    }
    let authority = if origin.port() == 443 {
        origin.host().to_owned()
    } else {
        format!("{}:{}", origin.host(), origin.port())
    };
    let robots_url = format!("https://{authority}/robots.txt");
    let mut tracker =
        RedirectTracker::new(&robots_url, 3).map_err(|_| CoordinatorError::InvalidUrl)?;
    let mut robots_config = config.clone();
    robots_config.max_body_bytes = robots_config.max_body_bytes.min(512 * 1024);
    if robots_config.max_body_bytes == 0 {
        return OriginRobotsPolicy::deny_all(&robots_url);
    }

    loop {
        let current = tracker.current().canonical_url().to_owned();
        if tracker.current().host() != origin.host()
            || tracker.current().port() != origin.port()
            || !tracker.current().is_https()
        {
            return OriginRobotsPolicy::deny_all(&robots_url);
        }
        match fetch_robots_once(&current, &robots_config).await {
            Ok(FetchOutcome::Page { body, .. }) => {
                let Ok(text) = str::from_utf8(&body) else {
                    return OriginRobotsPolicy::deny_all(&robots_url);
                };
                return OriginRobotsPolicy::from_robots_text(
                    &robots_url,
                    text,
                    crawler_product_token,
                );
            }
            Ok(FetchOutcome::Redirect { location, .. }) => {
                let Ok(next) = tracker.follow(&location) else {
                    return OriginRobotsPolicy::deny_all(&robots_url);
                };
                if next.host() != origin.host() || next.port() != origin.port() || !next.is_https()
                {
                    return OriginRobotsPolicy::deny_all(&robots_url);
                }
            }
            Ok(FetchOutcome::RobotsStatus { status: 404 | 410 }) => {
                return OriginRobotsPolicy::from_robots_text(
                    &robots_url,
                    "",
                    crawler_product_token,
                );
            }
            Ok(FetchOutcome::RobotsStatus { status: 500..=599 }) => {
                return OriginRobotsPolicy::deny_all(&robots_url);
            }
            Ok(FetchOutcome::RobotsStatus { .. }) => {
                return OriginRobotsPolicy::deny_all(&robots_url);
            }
            Err(_) => return OriginRobotsPolicy::deny_all(&robots_url),
        }
    }
}

const MAX_ROBOTS_CACHE_ENTRIES: usize = 4_096;

/// Bounded in-memory robots cache. Expired entries are removed on access and
/// opportunistically pruned on insertion. The caller chooses a conservative TTL.
#[derive(Default)]
pub struct RobotsPolicyCache {
    entries: HashMap<String, (OriginRobotsPolicy, u64)>,
}

impl RobotsPolicyCache {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn insert(&mut self, policy: OriginRobotsPolicy, now_ms: u64, ttl_ms: u64) -> bool {
        let Some(expires_at) = now_ms.checked_add(ttl_ms) else {
            return false;
        };
        if ttl_ms == 0 {
            return false;
        }
        self.entries.retain(|_, (_, expiry)| *expiry > now_ms);
        let key = policy.origin_key();
        if !self.entries.contains_key(&key) && self.entries.len() >= MAX_ROBOTS_CACHE_ENTRIES {
            return false;
        }
        self.entries.insert(key, (policy, expires_at));
        true
    }

    /// Look up by canonical origin key, for example "https://example.org:443".
    pub fn get(&mut self, origin_key: &str, now_ms: u64) -> Option<&OriginRobotsPolicy> {
        let key = origin_key.trim_end_matches('/').to_ascii_lowercase();
        if self
            .entries
            .get(&key)
            .is_some_and(|(_, expiry)| *expiry <= now_ms)
        {
            self.entries.remove(&key);
        }
        self.entries.get(&key).map(|(policy, _)| policy)
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }
    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }
}

#[derive(Clone)]
struct CrawlOrigin {
    host: String,
    port: u16,
    is_https: bool,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum CrawlDecision {
    Indexed {
        document_id: String,
        final_url: String,
        discovered_links: usize,
        redirects_followed: u8,
        body_bytes: usize,
    },
    Deferred {
        retry_at_ms: u64,
    },
    SkippedRobots {
        url: String,
    },
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum QueueError {
    Io(String),
    InvalidFormat,
    ChecksumMismatch,
    InvalidUrl,
    InvalidDepth,
    CapacityReached,
    TooLarge,
    NotLeased,
}

#[derive(Clone, Debug, PartialEq, Eq)]
enum QueueStatus {
    Pending,
    InFlight,
    Complete,
}

#[derive(Clone, Debug, PartialEq, Eq)]
struct QueueRecord {
    url: String,
    depth: u16,
    attempts: u16,
    retry_at_ms: u64,
    status: QueueStatus,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct QueueLease {
    pub url: String,
    pub depth: u16,
    pub attempts: u16,
}

/// Bounded crawl frontier. The persistent form stores pending, leased, and
/// completed URL states so a restart can safely recover work without
/// re-enqueueing already completed URLs.
#[derive(Clone)]
pub struct CrawlQueue {
    path: Option<PathBuf>,
    records: VecDeque<QueueRecord>,
    known: HashSet<String>,
    active_count: usize,
}

impl Default for CrawlQueue {
    fn default() -> Self {
        Self::new()
    }
}

impl CrawlQueue {
    pub fn new() -> Self {
        Self {
            path: None,
            records: VecDeque::new(),
            known: HashSet::new(),
            active_count: 0,
        }
    }

    /// Open a durable frontier. In-flight leases are returned to pending on
    /// startup because the previous worker may have stopped before ack.
    pub fn open(path: impl Into<PathBuf>) -> Result<Self, QueueError> {
        let path = path.into();
        if !path.exists() {
            return Ok(Self {
                path: Some(path),
                ..Self::new()
            });
        }
        let file = File::open(&path).map_err(|error| QueueError::Io(error.to_string()))?;
        let metadata = file
            .metadata()
            .map_err(|error| QueueError::Io(error.to_string()))?;
        if metadata.len() > MAX_QUEUE_FILE_BYTES as u64 {
            return Err(QueueError::TooLarge);
        }
        // Bound the actual read as well as the metadata preflight: another
        // process must not be able to grow/replace the file between stat and
        // read and force an unbounded allocation.
        let capacity = usize::try_from(metadata.len()).map_err(|_| QueueError::TooLarge)?;
        let mut bytes = Vec::with_capacity(capacity);
        file.take(MAX_QUEUE_FILE_BYTES as u64 + 1)
            .read_to_end(&mut bytes)
            .map_err(|error| QueueError::Io(error.to_string()))?;
        if bytes.len() > MAX_QUEUE_FILE_BYTES {
            return Err(QueueError::TooLarge);
        }
        let mut queue = Self::decode(path, &bytes)?;
        let mut recovered = false;
        for record in &mut queue.records {
            if record.status == QueueStatus::InFlight {
                record.status = QueueStatus::Pending;
                recovered = true;
            }
        }
        if recovered {
            queue.persist()?;
        }
        Ok(queue)
    }

    /// Add a canonical HTTPS URL once, with a bounded discovery depth.
    pub fn try_enqueue(&mut self, url: String, depth: u16) -> Result<bool, QueueError> {
        Ok(self.try_enqueue_batch([(url, depth)])? > 0)
    }

    /// Atomically add a batch of discovered URLs with one durable snapshot write.
    /// This avoids rewriting the complete frontier once per link on large pages.
    pub fn try_enqueue_batch(
        &mut self,
        urls: impl IntoIterator<Item = (String, u16)>,
    ) -> Result<usize, QueueError> {
        let mut additions = Vec::new();
        let mut batch_seen = HashSet::new();
        for (url, depth) in urls {
            if depth > MAX_QUEUE_DEPTH {
                return Err(QueueError::InvalidDepth);
            }
            let target = validate_crawl_url(&url).map_err(|_| QueueError::InvalidUrl)?;
            if !target.is_https() {
                return Err(QueueError::InvalidUrl);
            }
            let canonical = target.canonical_url().to_owned();
            if !self.known.contains(&canonical) && batch_seen.insert(canonical.clone()) {
                additions.push(QueueRecord {
                    url: canonical,
                    depth,
                    attempts: 0,
                    retry_at_ms: 0,
                    status: QueueStatus::Pending,
                });
            }
        }
        if additions.is_empty() {
            return Ok(0);
        }
        let active_count = self.active_count;
        if active_count.saturating_add(additions.len()) > MAX_QUEUE_ITEMS
            || self.known.len().saturating_add(additions.len()) > MAX_KNOWN_URLS
        {
            return Err(QueueError::CapacityReached);
        }
        let added_count = additions.len();

        if self.path.is_some() {
            let mut candidate = self.clone();
            for record in additions {
                candidate.known.insert(record.url.clone());
                candidate.records.push_back(record);
            }
            candidate.active_count += added_count;
            candidate.persist()?;
            *self = candidate;
        } else {
            for record in additions {
                self.known.insert(record.url.clone());
                self.records.push_back(record);
            }
            self.active_count += added_count;
        }
        Ok(added_count)
    }

    /// Compatibility helper for in-memory callers. Persistent callers should
    /// use try_enqueue so storage failures are visible to the worker.
    pub fn enqueue(&mut self, url: String) -> bool {
        self.try_enqueue(url, 0).unwrap_or(false)
    }

    /// Lease the next eligible item. The lease is durably recorded before it
    /// is returned to the caller.
    pub fn claim_next(&mut self, now_ms: u64) -> Result<Option<QueueLease>, QueueError> {
        let Some(index) = self.records.iter().position(|record| {
            record.status == QueueStatus::Pending && record.retry_at_ms <= now_ms
        }) else {
            return Ok(None);
        };
        let record = self.records.get(index).ok_or(QueueError::InvalidFormat)?;
        let lease = QueueLease {
            url: record.url.clone(),
            depth: record.depth,
            attempts: record.attempts,
        };
        if self.path.is_some() {
            let mut candidate = self.clone();
            candidate
                .records
                .get_mut(index)
                .ok_or(QueueError::InvalidFormat)?
                .status = QueueStatus::InFlight;
            candidate.persist()?;
            *self = candidate;
        } else {
            self.records
                .get_mut(index)
                .ok_or(QueueError::InvalidFormat)?
                .status = QueueStatus::InFlight;
        }
        Ok(Some(lease))
    }

    /// Acknowledge successful processing. Completed URLs remain in the bounded
    /// deduplication ledger to prevent crawl loops.
    pub fn acknowledge(&mut self, url: &str) -> Result<bool, QueueError> {
        let Some(index) = self
            .records
            .iter()
            .position(|record| record.url == url && record.status == QueueStatus::InFlight)
        else {
            return Ok(false);
        };
        if self.path.is_some() {
            let mut candidate = self.clone();
            candidate
                .records
                .get_mut(index)
                .ok_or(QueueError::InvalidFormat)?
                .status = QueueStatus::Complete;
            candidate.active_count = candidate.active_count.saturating_sub(1);
            candidate.persist()?;
            *self = candidate;
        } else {
            self.records
                .get_mut(index)
                .ok_or(QueueError::InvalidFormat)?
                .status = QueueStatus::Complete;
            self.active_count = self.active_count.saturating_sub(1);
        }
        Ok(true)
    }

    /// Defer a leased item without consuming a retry attempt (for politeness
    /// delays and scheduler capacity). The lease remains recoverable on restart.
    pub fn defer(&mut self, url: &str, retry_at_ms: u64) -> Result<bool, QueueError> {
        let Some(index) = self
            .records
            .iter()
            .position(|record| record.url == url && record.status == QueueStatus::InFlight)
        else {
            return Ok(false);
        };
        if self.path.is_some() {
            let mut candidate = self.clone();
            let record = candidate
                .records
                .get_mut(index)
                .ok_or(QueueError::InvalidFormat)?;
            record.retry_at_ms = retry_at_ms;
            record.status = QueueStatus::Pending;
            candidate.persist()?;
            *self = candidate;
        } else {
            let record = self
                .records
                .get_mut(index)
                .ok_or(QueueError::InvalidFormat)?;
            record.retry_at_ms = retry_at_ms;
            record.status = QueueStatus::Pending;
        }
        Ok(true)
    }

    /// Return a failed lease to pending with an explicit retry time. After the
    /// bounded attempt count, the URL is marked complete to stop infinite loops.
    pub fn retry(&mut self, url: &str, retry_at_ms: u64) -> Result<bool, QueueError> {
        let Some(index) = self
            .records
            .iter()
            .position(|record| record.url == url && record.status == QueueStatus::InFlight)
        else {
            return Ok(false);
        };
        if self.path.is_some() {
            let mut candidate = self.clone();
            let record = candidate
                .records
                .get_mut(index)
                .ok_or(QueueError::InvalidFormat)?;
            record.attempts = record.attempts.saturating_add(1);
            record.retry_at_ms = retry_at_ms;
            let completed = record.attempts >= MAX_QUEUE_RETRY_ATTEMPTS;
            record.status = if completed {
                QueueStatus::Complete
            } else {
                QueueStatus::Pending
            };
            if completed {
                candidate.active_count = candidate.active_count.saturating_sub(1);
            }
            candidate.persist()?;
            *self = candidate;
        } else {
            let record = self
                .records
                .get_mut(index)
                .ok_or(QueueError::InvalidFormat)?;
            record.attempts = record.attempts.saturating_add(1);
            record.retry_at_ms = retry_at_ms;
            let completed = record.attempts >= MAX_QUEUE_RETRY_ATTEMPTS;
            record.status = if completed {
                QueueStatus::Complete
            } else {
                QueueStatus::Pending
            };
            if completed {
                self.active_count = self.active_count.saturating_sub(1);
            }
        }
        Ok(true)
    }

    /// Legacy destructive pop. New workers should use claim_next + ack/retry.
    pub fn pop(&mut self) -> Option<String> {
        let lease = self.claim_next(0).ok().flatten()?;
        self.acknowledge(&lease.url).ok()?;
        Some(lease.url)
    }

    pub fn len(&self) -> usize {
        self.records
            .iter()
            .filter(|record| record.status == QueueStatus::Pending)
            .count()
    }
    pub fn is_empty(&self) -> bool {
        self.len() == 0
    }

    /// Reject a durable frontier containing any URL outside the configured
    /// HTTPS origin allowlist before a worker can fetch restored queue entries.
    pub fn validate_allowed_origins(&self, allowed: &[String]) -> Result<(), QueueError> {
        let mut allowed_origins = HashSet::new();
        for seed in allowed {
            let target = validate_crawl_url(seed).map_err(|_| QueueError::InvalidUrl)?;
            if !target.is_https() {
                return Err(QueueError::InvalidUrl);
            }
            allowed_origins.insert(format!("https://{}:{}", target.host(), target.port()));
        }
        if allowed_origins.is_empty() {
            return Err(QueueError::InvalidUrl);
        }
        for record in &self.records {
            let target = validate_crawl_url(&record.url).map_err(|_| QueueError::InvalidUrl)?;
            let origin = format!("https://{}:{}", target.host(), target.port());
            if !target.is_https() || !allowed_origins.contains(&origin) {
                return Err(QueueError::InvalidUrl);
            }
        }
        Ok(())
    }
    pub fn known_len(&self) -> usize {
        self.known.len()
    }

    fn persist(&self) -> Result<(), QueueError> {
        let Some(path) = &self.path else {
            return Ok(());
        };
        let bytes = self.encode()?;
        let parent = path
            .parent()
            .filter(|parent| !parent.as_os_str().is_empty())
            .unwrap_or_else(|| Path::new("."));
        fs::create_dir_all(parent).map_err(|error| QueueError::Io(error.to_string()))?;
        // create_new prevents following a pre-existing symlink at a
        // predictable temporary path. Retry collisions left by interrupted
        // earlier runs instead of making the queue permanently unwritable.
        let (temp_path, mut file) = loop {
            let sequence = QUEUE_TEMP_COUNTER.fetch_add(1, Ordering::Relaxed);
            let mut temp_name = path.as_os_str().to_os_string();
            temp_name.push(format!(".tmp-{}-{sequence}", std::process::id()));
            let candidate = PathBuf::from(temp_name);
            match OpenOptions::new()
                .write(true)
                .create_new(true)
                .open(&candidate)
            {
                Ok(file) => break (candidate, file),
                Err(error) if error.kind() == std::io::ErrorKind::AlreadyExists => continue,
                Err(error) => return Err(QueueError::Io(error.to_string())),
            }
        };
        let result = (|| {
            file.write_all(&bytes)
                .map_err(|error| QueueError::Io(error.to_string()))?;
            file.sync_all()
                .map_err(|error| QueueError::Io(error.to_string()))?;
            fs::rename(&temp_path, path).map_err(|error| QueueError::Io(error.to_string()))?;
            File::open(parent)
                .and_then(|directory| directory.sync_all())
                .map_err(|error| QueueError::Io(error.to_string()))?;
            Ok(())
        })();
        if result.is_err() {
            let _ = fs::remove_file(&temp_path);
        }
        result
    }

    fn encode(&self) -> Result<Vec<u8>, QueueError> {
        let mut bytes = Vec::new();
        bytes.extend_from_slice(QUEUE_MAGIC);
        bytes.extend_from_slice(&(self.records.len() as u32).to_le_bytes());
        for record in &self.records {
            let status = match record.status {
                QueueStatus::Pending => 0,
                QueueStatus::InFlight => 1,
                QueueStatus::Complete => 2,
            };
            bytes.push(status);
            bytes.extend_from_slice(&record.depth.to_le_bytes());
            bytes.extend_from_slice(&record.attempts.to_le_bytes());
            bytes.extend_from_slice(&record.retry_at_ms.to_le_bytes());
            let url = record.url.as_bytes();
            let length = u32::try_from(url.len()).map_err(|_| QueueError::TooLarge)?;
            bytes.extend_from_slice(&length.to_le_bytes());
            bytes.extend_from_slice(url);
            if bytes.len() > MAX_QUEUE_FILE_BYTES - 8 {
                return Err(QueueError::TooLarge);
            }
        }
        let checksum = queue_checksum(&bytes);
        bytes.extend_from_slice(&checksum.to_le_bytes());
        Ok(bytes)
    }

    fn decode(path: PathBuf, bytes: &[u8]) -> Result<Self, QueueError> {
        if bytes.len() < 20 || bytes.len() > MAX_QUEUE_FILE_BYTES {
            return Err(QueueError::InvalidFormat);
        }
        if bytes.get(..8) != Some(QUEUE_MAGIC.as_slice()) {
            return Err(QueueError::InvalidFormat);
        }
        let checksum_offset = bytes.len() - 8;
        let expected = u64::from_le_bytes(
            bytes[checksum_offset..]
                .try_into()
                .map_err(|_| QueueError::InvalidFormat)?,
        );
        if queue_checksum(&bytes[..checksum_offset]) != expected {
            return Err(QueueError::ChecksumMismatch);
        }
        let mut cursor = 8usize;
        let count = queue_read_u32(bytes, &mut cursor, checksum_offset)? as usize;
        if count > MAX_KNOWN_URLS {
            return Err(QueueError::TooLarge);
        }
        let mut queue = Self {
            path: Some(path),
            records: VecDeque::new(),
            known: HashSet::new(),
            active_count: 0,
        };
        for _ in 0..count {
            let status = match *bytes.get(cursor).ok_or(QueueError::InvalidFormat)? {
                0 => QueueStatus::Pending,
                1 => QueueStatus::InFlight,
                2 => QueueStatus::Complete,
                _ => return Err(QueueError::InvalidFormat),
            };
            cursor += 1;
            let depth = queue_read_u16(bytes, &mut cursor, checksum_offset)?;
            let attempts = queue_read_u16(bytes, &mut cursor, checksum_offset)?;
            let retry_at_ms = queue_read_u64(bytes, &mut cursor, checksum_offset)?;
            let length = queue_read_u32(bytes, &mut cursor, checksum_offset)? as usize;
            // A record at the retry ceiling must already be terminal. Accepting
            // it as pending/in-flight would let a hand-crafted but checksummed
            // snapshot bypass the bounded retry policy after every restart.
            if depth > MAX_QUEUE_DEPTH
                || attempts > MAX_QUEUE_RETRY_ATTEMPTS
                || (attempts >= MAX_QUEUE_RETRY_ATTEMPTS && status != QueueStatus::Complete)
                || length == 0
                || length > 8_192
                || cursor > checksum_offset
                || length > checksum_offset - cursor
            {
                return Err(QueueError::InvalidFormat);
            }
            let url = std::str::from_utf8(&bytes[cursor..cursor + length])
                .map_err(|_| QueueError::InvalidFormat)?
                .to_owned();
            cursor += length;
            let target = validate_crawl_url(&url).map_err(|_| QueueError::InvalidFormat)?;
            if !target.is_https()
                || target.canonical_url() != url
                || !queue.known.insert(url.clone())
            {
                return Err(QueueError::InvalidFormat);
            }
            queue.records.push_back(QueueRecord {
                url,
                depth,
                attempts,
                retry_at_ms,
                status,
            });
        }
        if cursor != checksum_offset {
            return Err(QueueError::InvalidFormat);
        }
        queue.active_count = queue
            .records
            .iter()
            .filter(|record| record.status != QueueStatus::Complete)
            .count();
        if queue.active_count > MAX_QUEUE_ITEMS {
            return Err(QueueError::TooLarge);
        }
        Ok(queue)
    }
}

fn bounded_page_fetch_config(
    base: &FetchConfig,
    budget: &CrawlBudget,
) -> Result<FetchConfig, CrawlBudgetError> {
    let remaining_total = budget.remaining_total_bytes();
    if remaining_total == 0 {
        return Err(CrawlBudgetError::TotalBytesExceeded);
    }
    let mut bounded = base.clone();
    bounded.max_body_bytes = bounded
        .max_body_bytes
        .min(budget.max_page_bytes() as u64)
        .min(remaining_total);
    if bounded.max_body_bytes == 0 {
        return Err(CrawlBudgetError::TotalBytesExceeded);
    }
    Ok(bounded)
}

fn stable_document_id(url: &str) -> String {
    let digest = Sha256::digest(url.as_bytes());
    let mut id = String::with_capacity(68);
    id.push_str("luo-");
    const HEX: &[u8; 16] = b"0123456789abcdef";
    for byte in digest {
        id.push(HEX[(byte >> 4) as usize] as char);
        id.push(HEX[(byte & 0x0f) as usize] as char);
    }
    id
}

fn retry_delay_ms(attempts: u16) -> u64 {
    1_000u64
        .saturating_mul(2u64.saturating_pow(u32::from(attempts.min(12))))
        .min(3_600_000)
}

fn queue_checksum(bytes: &[u8]) -> u64 {
    bytes.iter().fold(0xcbf29ce484222325u64, |hash, byte| {
        (hash ^ u64::from(*byte)).wrapping_mul(0x100000001b3)
    })
}

fn queue_read_u16(bytes: &[u8], cursor: &mut usize, end: usize) -> Result<u16, QueueError> {
    if *cursor > end || end - *cursor < 2 {
        return Err(QueueError::InvalidFormat);
    }
    let value = u16::from_le_bytes(
        bytes[*cursor..*cursor + 2]
            .try_into()
            .map_err(|_| QueueError::InvalidFormat)?,
    );
    *cursor += 2;
    Ok(value)
}

fn queue_read_u32(bytes: &[u8], cursor: &mut usize, end: usize) -> Result<u32, QueueError> {
    if *cursor > end || end - *cursor < 4 {
        return Err(QueueError::InvalidFormat);
    }
    let value = u32::from_le_bytes(
        bytes[*cursor..*cursor + 4]
            .try_into()
            .map_err(|_| QueueError::InvalidFormat)?,
    );
    *cursor += 4;
    Ok(value)
}

fn queue_read_u64(bytes: &[u8], cursor: &mut usize, end: usize) -> Result<u64, QueueError> {
    if *cursor > end || end - *cursor < 8 {
        return Err(QueueError::InvalidFormat);
    }
    let value = u64::from_le_bytes(
        bytes[*cursor..*cursor + 8]
            .try_into()
            .map_err(|_| QueueError::InvalidFormat)?,
    );
    *cursor += 8;
    Ok(value)
}

/// Operational counters for best-effort index maintenance. A compaction failure
/// never changes the outcome of a page whose WAL transaction was already synced.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct IndexMaintenanceStats {
    pub compactions_completed: u64,
    pub compaction_failures: u64,
    pub last_compaction_error: Option<String>,
}

/// Owns the durable index, polite host scheduler, crawl budget, and bounded queue.
/// Mutations are deliberately single-worker; callers should serialize access.
pub struct CrawlCoordinator<'a> {
    index: &'a PersistentSearchIndex,
    scheduler: &'a mut HostScheduler,
    budget: &'a mut CrawlBudget,
    queue: &'a mut CrawlQueue,
    fetch_config: FetchConfig,
    robots_cache: RobotsPolicyCache,
    index_maintenance: IndexMaintenanceStats,
}

impl<'a> CrawlCoordinator<'a> {
    pub fn new(
        index: &'a PersistentSearchIndex,
        scheduler: &'a mut HostScheduler,
        budget: &'a mut CrawlBudget,
        queue: &'a mut CrawlQueue,
        mut fetch_config: FetchConfig,
    ) -> Self {
        fetch_config.max_body_bytes = fetch_config
            .max_body_bytes
            .min(budget.max_page_bytes() as u64)
            .min(budget.remaining_total_bytes());
        Self {
            index,
            scheduler,
            budget,
            queue,
            fetch_config,
            robots_cache: RobotsPolicyCache::new(),
            index_maintenance: IndexMaintenanceStats::default(),
        }
    }

    /// Prime the coordinator with a policy already fetched for this exact origin.
    /// This lets bounded sitemap discovery and page crawling share one robots fetch.
    pub fn prime_robots_policy(
        &mut self,
        policy: OriginRobotsPolicy,
        now_ms: u64,
    ) -> Result<(), CoordinatorError> {
        if policy.is_fail_closed() {
            if !self
                .robots_cache
                .insert(policy, now_ms, ROBOTS_FAILURE_RETRY_MS)
            {
                return Err(CoordinatorError::RobotsCacheCapacityReached);
            }
            return Ok(());
        }
        let delay = policy
            .crawl_delay_ms()
            .unwrap_or(DEFAULT_POLITE_DELAY_MS)
            .max(DEFAULT_POLITE_DELAY_MS);
        self.scheduler.set_host_delay(policy.host(), delay)?;
        if !self
            .robots_cache
            .insert(policy, now_ms, ROBOTS_CACHE_TTL_MS)
        {
            return Err(CoordinatorError::RobotsCacheCapacityReached);
        }
        Ok(())
    }

    /// Number of URLs currently pending in the durable crawl frontier.
    pub fn pending_urls(&self) -> usize {
        self.queue.len()
    }

    /// Snapshot best-effort maintenance outcomes for diagnostics/monitoring.
    pub fn index_maintenance_stats(&self) -> &IndexMaintenanceStats {
        &self.index_maintenance
    }

    /// Crawl one HTTPS URL using a caller-supplied robots policy for its origin.
    ///
    /// The scheduler slot is held for the complete redirect chain and released
    /// on every success/error path. Redirects must remain on the same host and
    /// each destination is checked against the supplied robots policy.
    pub async fn crawl_one(
        &mut self,
        url: &str,
        robots: &OriginRobotsPolicy,
        now_ms: u64,
        document_id: impl Into<String>,
    ) -> Result<CrawlDecision, CoordinatorError> {
        self.crawl_one_at_depth(url, robots, now_ms, document_id.into(), 0)
            .await
    }

    async fn crawl_one_at_depth(
        &mut self,
        url: &str,
        robots: &OriginRobotsPolicy,
        now_ms: u64,
        document_id: String,
        discovery_depth: u16,
    ) -> Result<CrawlDecision, CoordinatorError> {
        let tracker =
            RedirectTracker::new(url, MAX_REDIRECTS).map_err(|_| CoordinatorError::InvalidUrl)?;
        let origin = CrawlOrigin {
            host: tracker.current().host().to_owned(),
            port: tracker.current().port(),
            is_https: tracker.current().is_https(),
        };
        if !robots.can_fetch(tracker.current().canonical_url()) {
            return Err(CoordinatorError::RobotsDenied);
        }
        self.budget.check_page_capacity(&origin.host)?;

        if let Some(delay) = robots.crawl_delay_ms() {
            self.scheduler.set_host_delay(&origin.host, delay)?;
        }
        let reservation = match self.scheduler.reserve(&origin.host, now_ms)? {
            ReservationDecision::Started(reservation) => reservation,
            ReservationDecision::Deferred(StartDecision::WaitUntil(retry_at_ms)) => {
                return Ok(CrawlDecision::Deferred { retry_at_ms });
            }
            ReservationDecision::Deferred(StartDecision::AtGlobalCapacity)
            | ReservationDecision::Deferred(StartDecision::AtHostCapacity) => {
                return Ok(CrawlDecision::Deferred {
                    retry_at_ms: now_ms.saturating_add(250),
                });
            }
            ReservationDecision::Deferred(StartDecision::Started) => {
                return Err(CoordinatorError::Scheduler(
                    SchedulerError::InvalidConfiguration,
                ));
            }
        };

        let result = self
            .fetch_and_index(tracker, robots, origin, document_id, discovery_depth)
            .await;
        drop(reservation);
        result
    }

    /// Process one durable frontier item. A successful index commit is
    /// followed by queue acknowledgement; if the process stops between those
    /// operations, restart replays the URL with the same SHA-256 document ID,
    /// making the index upsert idempotent. Queue deadlines use wall-clock Unix
    /// milliseconds; scheduler deadlines use monotonic milliseconds so clock
    /// adjustments cannot weaken politeness.
    pub async fn crawl_next(
        &mut self,
        wall_now_ms: u64,
        monotonic_now_ms: u64,
        crawler_product_token: &str,
    ) -> Result<Option<CrawlDecision>, CoordinatorError> {
        let Some(lease) = self.queue.claim_next(wall_now_ms)? else {
            return Ok(None);
        };
        let url = lease.url.clone();
        let origin = match validate_crawl_url(&url) {
            Ok(origin) => origin,
            Err(_) => {
                self.queue.acknowledge(&url)?;
                return Err(CoordinatorError::InvalidUrl);
            }
        };
        let cache_key = format!("https://{}:{}", origin.host(), origin.port());
        let robots = if let Some(policy) = self.robots_cache.get(&cache_key, wall_now_ms).cloned() {
            policy
        } else {
            let reservation = match self.scheduler.reserve(origin.host(), monotonic_now_ms) {
                Ok(ReservationDecision::Started(reservation)) => reservation,
                Ok(ReservationDecision::Deferred(StartDecision::WaitUntil(retry_mono_ms))) => {
                    let retry_wall_ms =
                        wall_now_ms.saturating_add(retry_mono_ms.saturating_sub(monotonic_now_ms));
                    self.queue.defer(&url, retry_wall_ms)?;
                    return Ok(Some(CrawlDecision::Deferred {
                        retry_at_ms: retry_wall_ms,
                    }));
                }
                Ok(ReservationDecision::Deferred(StartDecision::AtGlobalCapacity))
                | Ok(ReservationDecision::Deferred(StartDecision::AtHostCapacity)) => {
                    let retry_at_ms = wall_now_ms.saturating_add(250);
                    self.queue.defer(&url, retry_at_ms)?;
                    return Ok(Some(CrawlDecision::Deferred { retry_at_ms }));
                }
                Ok(ReservationDecision::Deferred(StartDecision::Started)) => {
                    self.queue.retry(
                        &url,
                        wall_now_ms.saturating_add(retry_delay_ms(lease.attempts)),
                    )?;
                    return Err(CoordinatorError::Scheduler(
                        SchedulerError::InvalidConfiguration,
                    ));
                }
                Err(error) => {
                    self.queue.retry(
                        &url,
                        wall_now_ms.saturating_add(retry_delay_ms(lease.attempts)),
                    )?;
                    return Err(CoordinatorError::Scheduler(error));
                }
            };
            let retrieved =
                retrieve_robots_policy(&url, &self.fetch_config, crawler_product_token).await;
            drop(reservation);
            let policy = match retrieved {
                Ok(policy) => policy,
                Err(error) => {
                    self.queue.retry(
                        &url,
                        wall_now_ms.saturating_add(retry_delay_ms(lease.attempts)),
                    )?;
                    return Err(error);
                }
            };
            if policy.is_fail_closed() {
                if !self
                    .robots_cache
                    .insert(policy, wall_now_ms, ROBOTS_FAILURE_RETRY_MS)
                {
                    self.queue.retry(
                        &url,
                        wall_now_ms.saturating_add(retry_delay_ms(lease.attempts)),
                    )?;
                    return Err(CoordinatorError::RobotsCacheCapacityReached);
                }
                let retry_at_ms = wall_now_ms.saturating_add(ROBOTS_FAILURE_RETRY_MS);
                self.queue.defer(&url, retry_at_ms)?;
                return Ok(Some(CrawlDecision::Deferred { retry_at_ms }));
            }
            if let Err(error) = self.scheduler.set_host_delay(
                origin.host(),
                policy.crawl_delay_ms().unwrap_or(DEFAULT_POLITE_DELAY_MS),
            ) {
                self.queue.retry(
                    &url,
                    wall_now_ms.saturating_add(retry_delay_ms(lease.attempts)),
                )?;
                return Err(CoordinatorError::Scheduler(error));
            }
            if !self
                .robots_cache
                .insert(policy.clone(), wall_now_ms, ROBOTS_CACHE_TTL_MS)
            {
                self.queue.retry(
                    &url,
                    wall_now_ms.saturating_add(retry_delay_ms(lease.attempts)),
                )?;
                return Err(CoordinatorError::RobotsCacheCapacityReached);
            }
            if !policy.can_fetch(&url) {
                self.queue.acknowledge(&url)?;
                return Ok(Some(CrawlDecision::SkippedRobots { url }));
            }
            let delay = policy
                .crawl_delay_ms()
                .unwrap_or(DEFAULT_POLITE_DELAY_MS)
                .max(DEFAULT_POLITE_DELAY_MS);
            let retry_at_ms = wall_now_ms.saturating_add(delay);
            self.queue.defer(&url, retry_at_ms)?;
            return Ok(Some(CrawlDecision::Deferred { retry_at_ms }));
        };
        if robots.is_fail_closed() {
            let retry_at_ms = wall_now_ms.saturating_add(ROBOTS_FAILURE_RETRY_MS);
            self.queue.defer(&url, retry_at_ms)?;
            return Ok(Some(CrawlDecision::Deferred { retry_at_ms }));
        }
        let document_id = stable_document_id(&url);
        match self
            .crawl_one_at_depth(&url, &robots, monotonic_now_ms, document_id, lease.depth)
            .await
        {
            Ok(decision @ CrawlDecision::Indexed { .. }) => {
                self.queue.acknowledge(&url)?;
                Ok(Some(decision))
            }
            Ok(CrawlDecision::Deferred {
                retry_at_ms: retry_mono_ms,
            }) => {
                let retry_wall_ms =
                    wall_now_ms.saturating_add(retry_mono_ms.saturating_sub(monotonic_now_ms));
                self.queue.defer(&url, retry_wall_ms)?;
                Ok(Some(CrawlDecision::Deferred {
                    retry_at_ms: retry_wall_ms,
                }))
            }
            Ok(decision @ CrawlDecision::SkippedRobots { .. }) => {
                self.queue.acknowledge(&url)?;
                Ok(Some(decision))
            }
            Err(CoordinatorError::RobotsDenied) => {
                self.queue.acknowledge(&url)?;
                Ok(Some(CrawlDecision::SkippedRobots { url }))
            }
            Err(error) => {
                let delay_ms = retry_delay_ms(lease.attempts);
                self.queue
                    .retry(&url, wall_now_ms.saturating_add(delay_ms))?;
                Err(error)
            }
        }
    }

    /// Run the single-worker loop until the caller sets the stop flag.
    /// Transient crawl errors are already persisted as retries; frontier I/O
    /// errors stop the worker because continuing could lose durable state.
    pub async fn run_worker(
        &mut self,
        crawler_product_token: &str,
        stop: &AtomicBool,
        idle_poll: Duration,
    ) -> Result<(), CoordinatorError> {
        if idle_poll.is_zero() || idle_poll > Duration::from_secs(60) {
            return Err(CoordinatorError::InvalidWorkerConfiguration);
        }
        let monotonic_origin = Instant::now();
        loop {
            if stop.load(Ordering::Acquire) {
                break;
            }
            let wall_now_ms = SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .map_err(|_| CoordinatorError::ClockUnavailable)?
                .as_millis()
                .min(u64::MAX as u128) as u64;
            let monotonic_now_ms =
                monotonic_origin.elapsed().as_millis().min(u64::MAX as u128) as u64;
            let outcome = self
                .crawl_next(wall_now_ms, monotonic_now_ms, crawler_product_token)
                .await;
            match outcome {
                Ok(None) => tokio::time::sleep(idle_poll).await,
                Ok(Some(CrawlDecision::Deferred { retry_at_ms })) => {
                    let remaining = retry_at_ms.saturating_sub(wall_now_ms);
                    let wait = Duration::from_millis(remaining).min(idle_poll);
                    tokio::time::sleep(wait).await;
                }
                Ok(Some(_)) => {}
                Err(CoordinatorError::Queue(error)) => return Err(CoordinatorError::Queue(error)),
                // Budget exhaustion is a terminal worker condition. Retrying
                // the same URL forever would only churn the durable frontier.
                Err(error @ CoordinatorError::CrawlBudget(_)) => return Err(error),
                Err(_) => tokio::time::sleep(idle_poll).await,
            }
        }
        Ok(())
    }

    async fn fetch_and_index(
        &mut self,
        mut tracker: RedirectTracker,
        robots: &OriginRobotsPolicy,
        origin: CrawlOrigin,
        document_id: String,
        discovery_depth: u16,
    ) -> Result<CrawlDecision, CoordinatorError> {
        loop {
            self.budget.check_redirects(tracker.redirects_followed())?;
            let current_url = tracker.current().canonical_url().to_owned();
            if tracker.current().host() != origin.host
                || tracker.current().port() != origin.port
                || tracker.current().is_https() != origin.is_https
            {
                return Err(CoordinatorError::CrossOriginRedirect);
            }
            if !robots.can_fetch(&current_url) {
                return Err(CoordinatorError::RobotsDenied);
            }

            // Recalculate the streaming cap before every network hop. The
            // remaining total-byte budget shrinks after each successfully indexed
            // page, so a stale constructor-time cap could over-download later pages.
            let page_config = bounded_page_fetch_config(&self.fetch_config, self.budget)
                .map_err(CoordinatorError::CrawlBudget)?;
            match fetch_once(&current_url, &page_config).await? {
                FetchOutcome::Redirect { location, .. } => {
                    let next = tracker
                        .follow(&location)
                        .map_err(|_| CoordinatorError::InvalidUrl)?;
                    if next.host() != origin.host
                        || next.port() != origin.port
                        || next.is_https() != origin.is_https
                    {
                        return Err(CoordinatorError::CrossOriginRedirect);
                    }
                    if !robots.can_fetch(next.canonical_url()) {
                        return Err(CoordinatorError::RobotsDenied);
                    }
                }
                FetchOutcome::Page { url, body, .. } => {
                    let html = str::from_utf8(&body).map_err(|_| CoordinatorError::InvalidUtf8)?;
                    self.budget.record_page(&origin.host, body.len())?;
                    let prepared = ingest_html_page(self.index, document_id.clone(), &url, html)?;
                    // The page is already durably committed at this point. WAL
                    // compaction is maintenance only: report failures through
                    // diagnostics, but never retry/reject an indexed page because
                    // a snapshot rewrite failed. The WAL remains authoritative.
                    match self
                        .index
                        .compact_if_wal_exceeds(DEFAULT_INDEX_WAL_COMPACTION_THRESHOLD_BYTES)
                    {
                        Ok(true) => {
                            self.index_maintenance.compactions_completed = self
                                .index_maintenance
                                .compactions_completed
                                .saturating_add(1);
                            self.index_maintenance.last_compaction_error = None;
                        }
                        Ok(false) => {}
                        Err(error) => {
                            self.index_maintenance.compaction_failures =
                                self.index_maintenance.compaction_failures.saturating_add(1);
                            self.index_maintenance.last_compaction_error =
                                Some(format!("{error:?}"));
                        }
                    }
                    let discovered_links =
                        self.enqueue_links(&prepared, discovery_depth, &origin)?;
                    return Ok(CrawlDecision::Indexed {
                        document_id,
                        final_url: url,
                        discovered_links,
                        redirects_followed: tracker.redirects_followed(),
                        body_bytes: body.len(),
                    });
                }
                FetchOutcome::RobotsStatus { .. } => {
                    return Err(CoordinatorError::Fetch(FetchError::InvalidResponse(
                        luo_crawler::FetchResponseError::InvalidStatus,
                    )));
                }
            }
        }
    }

    fn enqueue_links(
        &mut self,
        prepared: &PreparedPage,
        parent_depth: u16,
        origin: &CrawlOrigin,
    ) -> Result<usize, QueueError> {
        if parent_depth >= MAX_QUEUE_DEPTH {
            return Ok(0);
        }
        let child_depth = parent_depth + 1;
        let urls = prepared
            .outbound_links
            .iter()
            .filter(|url| is_same_origin_url(url, origin))
            .cloned()
            .map(|url| (url, child_depth));
        self.queue.try_enqueue_batch(urls)
    }
}

fn is_same_origin_url(url: &str, origin: &CrawlOrigin) -> bool {
    validate_crawl_url(url)
        .map(|target| {
            target.is_https() == origin.is_https
                && target.host() == origin.host
                && target.port() == origin.port
        })
        .unwrap_or(false)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn coordinator_crawls_seed_and_discovered_page_into_durable_index() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;
        use tokio_rustls::rustls::{
            pki_types::{PrivateKeyDer, PrivatePkcs8KeyDer},
            ServerConfig,
        };
        use tokio_rustls::TlsAcceptor;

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
        let seed_url = format!("{origin}/");
        let next_url = format!("{origin}/next");

        let server = tokio::spawn(async move {
            for _ in 0..3 {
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
                } else if request_line.starts_with("GET / ") {
                    (
                            "text/html; charset=utf-8",
                            b"<html><head><title>Seed Page</title></head><body>seedterm alpha<a href=\"/next\">next</a></body></html>",
                        )
                } else if request_line.starts_with("GET /next ") {
                    (
                            "text/html; charset=utf-8",
                            b"<html><head><title>Next Page</title></head><body>nextterm beta</body></html>",
                        )
                } else {
                    panic!("unexpected coordinator test request: {request_line}");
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

        let data_dir = std::env::temp_dir().join(format!(
            "luo-coordinator-e2e-{}-{}",
            std::process::id(),
            SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        std::fs::create_dir_all(&data_dir).unwrap();
        let index_path = data_dir.join("search.idx");
        let queue_path = data_dir.join("frontier.queue");
        let index = PersistentSearchIndex::open(&index_path).unwrap();
        let mut queue = CrawlQueue::open(&queue_path).unwrap();
        queue.try_enqueue(seed_url.clone(), 0).unwrap();
        let mut scheduler = HostScheduler::new(luo_crawler::SchedulerConfig {
            max_global_in_flight: 1,
            max_per_host_in_flight: 1,
            default_delay_ms: 1_000,
        })
        .unwrap();
        let mut budget = CrawlBudget::new(luo_crawler::CrawlBudgetConfig {
            max_pages: 5,
            max_pages_per_host: 5,
            max_page_bytes: 1024 * 1024,
            max_total_bytes: 5 * 1024 * 1024,
            max_redirects: 5,
        })
        .unwrap();
        let fetch_config = FetchConfig {
            user_agent: "LuoBot/0.1 (+https://luo.local/bot)".to_owned(),
            test_connect_addr: Some(address),
            test_root_cert_der: Some(ca_cert.der().as_ref().to_vec()),
            ..FetchConfig::default()
        };

        let mut indexed = Vec::new();
        {
            let mut coordinator = CrawlCoordinator::new(
                &index,
                &mut scheduler,
                &mut budget,
                &mut queue,
                fetch_config,
            );
            let mut wall_now_ms = 100_000_u64;
            let mut monotonic_now_ms = 0_u64;
            assert_eq!(coordinator.pending_urls(), 1);
            for _ in 0..20 {
                match coordinator
                    .crawl_next(wall_now_ms, monotonic_now_ms, "LuoBot")
                    .await
                {
                    Ok(Some(CrawlDecision::Indexed { final_url, .. })) => indexed.push(final_url),
                    Ok(Some(CrawlDecision::Deferred { .. })) | Ok(None) => {}
                    Ok(Some(CrawlDecision::SkippedRobots { url })) => {
                        panic!("robots unexpectedly denied {url}");
                    }
                    Err(error) => panic!("coordinator crawl failed: {error:?}"),
                }
                wall_now_ms = wall_now_ms.saturating_add(2_000);
                monotonic_now_ms = monotonic_now_ms.saturating_add(2_000);
                if indexed.len() == 2 {
                    break;
                }
            }
            assert_eq!(coordinator.pending_urls(), 0);
        }

        assert_eq!(indexed, vec![seed_url, next_url]);
        assert_eq!(index.search("seedterm", 5).unwrap()[0].title, "Seed Page");
        assert_eq!(index.search("nextterm", 5).unwrap()[0].title, "Next Page");
        drop(index);
        drop(queue);

        let reopened_index = PersistentSearchIndex::open(&index_path).unwrap();
        assert_eq!(
            reopened_index.search("seedterm", 5).unwrap()[0].title,
            "Seed Page"
        );
        assert_eq!(
            reopened_index.search("nextterm", 5).unwrap()[0].title,
            "Next Page"
        );
        drop(reopened_index);
        let reopened_queue = CrawlQueue::open(&queue_path).unwrap();
        assert_eq!(reopened_queue.known_len(), 2);
        assert_eq!(reopened_queue.len(), 0);
        server.await.unwrap();
        std::fs::remove_dir_all(data_dir).unwrap();
    }

    #[test]
    fn first_crawler_only_queues_same_origin_https_links() {
        let origin = CrawlOrigin {
            host: "example.org".to_owned(),
            port: 443,
            is_https: true,
        };
        assert!(is_same_origin_url("https://example.org/next", &origin));
        assert!(!is_same_origin_url("https://www.example.org/next", &origin));
        assert!(!is_same_origin_url("https://example.net/next", &origin));
        assert!(!is_same_origin_url("http://example.org/next", &origin));
        assert!(!is_same_origin_url(
            "https://example.org:8443/next",
            &origin
        ));
        assert!(!is_same_origin_url("file:///etc/passwd", &origin));
    }

    #[test]
    fn per_request_body_limit_shrinks_with_remaining_crawl_budget() {
        let mut budget = CrawlBudget::new(luo_crawler::CrawlBudgetConfig {
            max_pages: 10,
            max_pages_per_host: 10,
            max_page_bytes: 1_200_000,
            max_total_bytes: 1_500_000,
            max_redirects: 5,
        })
        .unwrap();
        let base = FetchConfig::default();
        let first = bounded_page_fetch_config(&base, &budget).unwrap();
        assert_eq!(first.max_body_bytes, 1_200_000);
        budget.record_page("example.org", 1_100_000).unwrap();
        let second = bounded_page_fetch_config(&base, &budget).unwrap();
        assert_eq!(second.max_body_bytes, 400_000);
    }

    #[test]
    fn per_request_body_limit_rejects_exhausted_total_budget() {
        let budget = CrawlBudget::new(luo_crawler::CrawlBudgetConfig {
            max_pages: 10,
            max_pages_per_host: 10,
            max_page_bytes: 1_000_000,
            max_total_bytes: 1_000_000,
            max_redirects: 5,
        })
        .unwrap();
        let mut exhausted = budget;
        exhausted.record_page("example.org", 1_000_000).unwrap();
        assert!(matches!(
            bounded_page_fetch_config(&FetchConfig::default(), &exhausted),
            Err(CrawlBudgetError::TotalBytesExceeded),
        ));
    }

    #[test]
    fn crawl_document_ids_are_stable_sha256_digests() {
        let first = stable_document_id("https://example.org/page");
        assert_eq!(first, stable_document_id("https://example.org/page"));
        assert_ne!(first, stable_document_id("https://example.org/other"));
        assert_eq!(first.len(), 68);
        assert!(first.starts_with("luo-"));
    }

    #[test]
    fn retry_backoff_is_exponential_and_capped() {
        assert_eq!(retry_delay_ms(0), 1_000);
        assert_eq!(retry_delay_ms(1), 2_000);
        assert_eq!(retry_delay_ms(12), 3_600_000);
        assert_eq!(retry_delay_ms(u16::MAX), 3_600_000);
    }

    #[test]
    fn queue_batch_deduplicates_canonical_urls() {
        let mut queue = CrawlQueue::new();
        let added = queue
            .try_enqueue_batch([
                ("https://example.org/a#fragment".into(), 1),
                ("https://example.org/a".into(), 1),
                ("https://example.org/b".into(), 2),
            ])
            .unwrap();
        assert_eq!(added, 2);
        assert_eq!(queue.len(), 2);
        assert_eq!(queue.known_len(), 2);
    }

    #[test]
    fn durable_queue_recovers_unacked_leases_and_persists_acknowledgements() {
        let path = std::env::temp_dir().join(format!(
            "luo-coordinator-{}-frontier.bin",
            std::process::id()
        ));
        let _ = std::fs::remove_file(&path);
        {
            let mut queue = CrawlQueue::open(&path).unwrap();
            assert!(queue
                .try_enqueue("https://example.org/a".into(), 2)
                .unwrap());
            let lease = queue.claim_next(0).unwrap().unwrap();
            assert_eq!(lease.depth, 2);
            assert_eq!(lease.attempts, 0);
        }
        {
            let mut recovered = CrawlQueue::open(&path).unwrap();
            assert_eq!(recovered.len(), 1);
            let lease = recovered.claim_next(0).unwrap().unwrap();
            assert_eq!(lease.url, "https://example.org/a");
            assert!(recovered.acknowledge(&lease.url).unwrap());
        }
        let mut reopened = CrawlQueue::open(&path).unwrap();
        assert!(reopened.is_empty());
        assert_eq!(reopened.known_len(), 1);
        assert!(!reopened
            .try_enqueue("https://example.org/a".into(), 2)
            .unwrap());
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn durable_queue_deferral_does_not_consume_retry_attempts() {
        let path =
            std::env::temp_dir().join(format!("luo-coordinator-{}-defer.bin", std::process::id()));
        let _ = std::fs::remove_file(&path);
        let mut queue = CrawlQueue::open(&path).unwrap();
        queue
            .try_enqueue("https://defer-example.com/page".into(), 0)
            .unwrap();
        let lease = queue.claim_next(0).unwrap().unwrap();
        assert!(queue.defer(&lease.url, 2_000).unwrap());
        assert!(queue.claim_next(1_999).unwrap().is_none());
        let next = queue.claim_next(2_000).unwrap().unwrap();
        assert_eq!(next.attempts, 0);
        let _ = queue.acknowledge(&next.url).unwrap();
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn durable_queue_retries_only_after_backoff_and_tracks_attempts() {
        let path =
            std::env::temp_dir().join(format!("luo-coordinator-{}-retry.bin", std::process::id()));
        let _ = std::fs::remove_file(&path);
        let mut queue = CrawlQueue::open(&path).unwrap();
        queue
            .try_enqueue("https://retry.example.org/page".into(), 0)
            .unwrap();
        let lease = queue.claim_next(10).unwrap().unwrap();
        assert!(queue.retry(&lease.url, 500).unwrap());
        assert!(queue.claim_next(499).unwrap().is_none());
        let next = queue.claim_next(500).unwrap().unwrap();
        assert_eq!(next.attempts, 1);
        assert!(queue.acknowledge(&next.url).unwrap());
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn durable_queue_rejects_corrupt_snapshot() {
        let path = std::env::temp_dir().join(format!(
            "luo-coordinator-{}-corrupt.bin",
            std::process::id()
        ));
        let _ = std::fs::remove_file(&path);
        let mut queue = CrawlQueue::open(&path).unwrap();
        queue
            .try_enqueue("https://integrity.example.org/".into(), 0)
            .unwrap();
        drop(queue);
        let mut bytes = std::fs::read(&path).unwrap();
        let last = bytes.len() - 1;
        bytes[last] ^= 0x01;
        std::fs::write(&path, bytes).unwrap();
        assert_eq!(
            CrawlQueue::open(&path).err(),
            Some(QueueError::ChecksumMismatch)
        );
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn durable_queue_rejects_retry_ceiling_records_that_are_not_terminal() {
        let mut queue = CrawlQueue::new();
        queue.records.push_back(QueueRecord {
            url: "https://retry-ceiling.example.org/page".to_owned(),
            depth: 0,
            attempts: MAX_QUEUE_RETRY_ATTEMPTS,
            retry_at_ms: 0,
            status: QueueStatus::Pending,
        });
        let bytes = queue.encode().unwrap();
        assert_eq!(
            CrawlQueue::decode(PathBuf::from("unused"), &bytes).err(),
            Some(QueueError::InvalidFormat),
        );
    }

    #[test]
    fn durable_queue_rejects_non_https_and_excessive_depth() {
        let path = std::env::temp_dir().join(format!(
            "luo-coordinator-{}-invalid.bin",
            std::process::id()
        ));
        let _ = std::fs::remove_file(&path);
        let mut queue = CrawlQueue::open(&path).unwrap();
        assert_eq!(
            queue.try_enqueue("http://example.org/".into(), 0),
            Err(QueueError::InvalidUrl)
        );
        assert_eq!(
            queue.try_enqueue("https://example.org/".into(), MAX_QUEUE_DEPTH + 1),
            Err(QueueError::InvalidDepth)
        );
        assert!(queue.is_empty());
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn queue_deduplicates_and_enforces_capacity() {
        let mut queue = CrawlQueue::new();
        assert!(queue.enqueue("https://example.org/a".into()));
        assert!(!queue.enqueue("https://example.org/a".into()));
        assert_eq!(queue.len(), 1);
        assert_eq!(queue.pop().as_deref(), Some("https://example.org/a"));
        assert!(queue.is_empty());
    }

    #[test]
    fn queue_does_not_exceed_memory_bound() {
        let mut queue = CrawlQueue::new();
        for index in 0..MAX_QUEUE_ITEMS {
            assert!(queue.enqueue(format!("https://host-example.com/{index}")));
        }
        assert!(!queue.enqueue("https://overflow.example/".into()));
        assert_eq!(queue.len(), MAX_QUEUE_ITEMS);
    }

    #[test]
    fn queue_bounds_total_deduplication_state_after_items_are_popped() {
        let mut queue = CrawlQueue::new();
        for index in 0..MAX_KNOWN_URLS {
            assert!(queue.enqueue(format!("https://bounded-example.com/{index}")));
            assert!(queue.pop().is_some());
        }
        assert!(!queue.enqueue("https://bounded-example.com/overflow".into()));
        assert!(queue.is_empty());
    }

    #[test]
    fn robots_retrieval_failure_is_distinguished_from_a_published_disallow_rule() {
        let failed =
            OriginRobotsPolicy::deny_all("https://failure.example.org/robots.txt").unwrap();
        assert!(failed.is_fail_closed());
        assert!(!failed.can_fetch("https://failure.example.org/page"));
        let oversized = OriginRobotsPolicy::from_robots_text(
            "https://oversized.example.org/robots.txt",
            &"x".repeat(512 * 1024 + 1),
            "LuoBot",
        )
        .unwrap();
        assert!(oversized.is_fail_closed());

        let published = OriginRobotsPolicy::from_robots_text(
            "https://published.example.org/robots.txt",
            "User-agent: LuoBot\nDisallow: /",
            "LuoBot",
        )
        .unwrap();
        assert!(!published.is_fail_closed());
        assert!(!published.can_fetch("https://published.example.org/page"));
    }

    #[test]
    fn robots_policy_is_bound_to_exact_origin_host() {
        let policy = RobotsPolicy::parse("User-agent: LuoBot\nDisallow: /private", "LuoBot");
        let bound = OriginRobotsPolicy::bind("https://example.org/robots.txt", policy).unwrap();
        assert!(!bound.can_fetch("https://example.org/private/page"));
        assert!(bound.can_fetch("https://example.org/public"));
        assert!(!bound.can_fetch("https://other.example/public"));
        assert!(!bound.can_fetch("https://example.org:8443/public"));
        assert!(!bound.can_fetch("http://example.org/public"));
    }

    #[test]
    fn robots_cache_is_host_bound_bounded_by_ttl_and_fail_closed() {
        let policy = OriginRobotsPolicy::from_robots_text(
            "https://example.org/robots.txt",
            "User-agent: LuoBot\nDisallow: /private",
            "LuoBot",
        )
        .unwrap();
        let mut cache = RobotsPolicyCache::new();
        assert!(cache.insert(policy, 100, 50));
        assert!(cache
            .get("HTTPS://EXAMPLE.ORG:443", 149)
            .unwrap()
            .can_fetch("https://example.org/public"));
        assert!(cache.get("https://example.org:443", 150).is_none());
        assert!(cache.is_empty());

        let denied =
            OriginRobotsPolicy::deny_all("https://blocked.example.org/robots.txt").unwrap();
        assert!(!denied.can_fetch("https://blocked.example.org/public"));
    }

    #[test]
    fn coordinator_error_types_are_explicit() {
        assert_eq!(
            CoordinatorError::RobotsDenied,
            CoordinatorError::RobotsDenied
        );
        assert_eq!(
            CoordinatorError::CrossOriginRedirect,
            CoordinatorError::CrossOriginRedirect
        );
    }

    #[test]
    fn restored_frontier_must_stay_inside_configured_origins() {
        let mut queue = CrawlQueue::new();
        queue
            .try_enqueue("https://allowed.example.org/page".to_owned(), 0)
            .unwrap();
        queue
            .try_enqueue("https://unexpected.example.net/page".to_owned(), 0)
            .unwrap();
        assert!(queue
            .validate_allowed_origins(&[
                "https://allowed.example.org/".to_owned(),
                "https://unexpected.example.net/".to_owned(),
            ])
            .is_ok());
        assert_eq!(
            queue.validate_allowed_origins(&["https://allowed.example.org/".to_owned(),]),
            Err(QueueError::InvalidUrl)
        );
        assert_eq!(
            queue.validate_allowed_origins(&[]),
            Err(QueueError::InvalidUrl)
        );
    }
}
