//! Conservative single-origin crawl coordinator for Luo Search.
//!
//! The coordinator is intentionally restrictive: it requires a caller-supplied,
//! already-fetched robots policy and refuses cross-origin redirects. A later
//! multi-origin coordinator must fetch and cache each destination's robots.txt
//! under the same DNS-pinning, scheduler, and budget rules before following it.

use std::collections::{HashMap, HashSet, VecDeque};
use std::str;

use luo_crawler::{
    validate_crawl_url, CrawlBudget, CrawlBudgetError, HostScheduler, RedirectTracker,
    RobotsPolicy, SchedulerError, StartDecision,
};
use luo_fetch::{fetch_once, fetch_robots_once, FetchConfig, FetchError, FetchOutcome};
use luo_pipeline::{ingest_html_page, IngestionError, PreparedPage};
use luo_search::PersistentSearchIndex;

const MAX_QUEUE_ITEMS: usize = 10_000;
const MAX_KNOWN_URLS: usize = 20_000;
const MAX_REDIRECTS: u8 = 5;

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
}

impl From<SchedulerError> for CoordinatorError {
    fn from(value: SchedulerError) -> Self { Self::Scheduler(value) }
}
impl From<CrawlBudgetError> for CoordinatorError {
    fn from(value: CrawlBudgetError) -> Self { Self::CrawlBudget(value) }
}
impl From<FetchError> for CoordinatorError {
    fn from(value: FetchError) -> Self { Self::Fetch(value) }
}
impl From<IngestionError> for CoordinatorError {
    fn from(value: IngestionError) -> Self { Self::Ingestion(value) }
}

/// A robots policy explicitly bound to the host whose robots.txt produced it.
/// The caller is responsible for obtaining and parsing the policy from that origin;
/// this wrapper prevents accidentally reusing one host's policy for another host.
#[derive(Clone)]
pub struct OriginRobotsPolicy {
    host: String,
    port: u16,
    is_https: bool,
    policy: RobotsPolicy,
}

impl OriginRobotsPolicy {
    pub fn bind(origin_url: &str, policy: RobotsPolicy) -> Result<Self, CoordinatorError> {
        let target = validate_crawl_url(origin_url).map_err(|_| CoordinatorError::InvalidUrl)?;
        Ok(Self {
            host: target.host().to_owned(),
            port: target.port(),
            is_https: target.is_https(),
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

    pub fn crawl_delay_ms(&self) -> Option<u64> { self.policy.crawl_delay_ms() }
    pub fn host(&self) -> &str { &self.host }

    fn origin_key(&self) -> String {
        format!("{}://{}:{}", if self.is_https { "https" } else { "http" }, self.host, self.port)
    }

    /// Build a host-bound policy from robots.txt bytes after the caller has
    /// fetched them using the secure transport path.
    pub fn from_robots_text(
        robots_url: &str,
        body: &str,
        crawler_product_token: &str,
    ) -> Result<Self, CoordinatorError> {
        let policy = RobotsPolicy::parse(body, crawler_product_token);
        Self::bind(robots_url, policy)
    }

    /// Fail-closed policy for unavailable, malformed, or unsafe robots retrieval.
    pub fn deny_all(robots_url: &str) -> Result<Self, CoordinatorError> {
        Self::bind(robots_url, RobotsPolicy::parse("", ""))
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
    let origin = validate_crawl_url(origin_url)
        .map_err(|_| CoordinatorError::InvalidUrl)?;
    if !origin.is_https() {
        return Err(CoordinatorError::InvalidUrl);
    }
    let authority = if origin.port() == 443 {
        origin.host().to_owned()
    } else {
        format!("{}:{}", origin.host(), origin.port())
    };
    let robots_url = format!("https://{authority}/robots.txt");
    let mut tracker = RedirectTracker::new(&robots_url, 3)
        .map_err(|_| CoordinatorError::InvalidUrl)?;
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
                if next.host() != origin.host()
                    || next.port() != origin.port()
                    || !next.is_https()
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
    pub fn new() -> Self { Self::default() }

    pub fn insert(
        &mut self,
        policy: OriginRobotsPolicy,
        now_ms: u64,
        ttl_ms: u64,
    ) -> bool {
        let Some(expires_at) = now_ms.checked_add(ttl_ms) else { return false };
        if ttl_ms == 0 { return false; }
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
        if self.entries.get(&key).is_some_and(|(_, expiry)| *expiry <= now_ms) {
            self.entries.remove(&key);
        }
        self.entries.get(&key).map(|(policy, _)| policy)
    }

    pub fn len(&self) -> usize { self.entries.len() }
    pub fn is_empty(&self) -> bool { self.entries.is_empty() }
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
}

#[derive(Default)]
pub struct CrawlQueue {
    pending: VecDeque<String>,
    known: HashSet<String>,
}

impl CrawlQueue {
    pub fn new() -> Self { Self::default() }

    /// Add a URL once. The queue is bounded to prevent untrusted pages from
    /// growing crawler memory without limit.
    pub fn enqueue(&mut self, url: String) -> bool {
        if self.pending.len() >= MAX_QUEUE_ITEMS
            || self.known.len() >= MAX_KNOWN_URLS
            || !self.known.insert(url.clone()) {
            return false;
        }
        self.pending.push_back(url);
        true
    }

    pub fn pop(&mut self) -> Option<String> { self.pending.pop_front() }
    pub fn len(&self) -> usize { self.pending.len() }
    pub fn is_empty(&self) -> bool { self.pending.is_empty() }
}

/// Owns the durable index, polite host scheduler, crawl budget, and bounded queue.
/// Mutations are deliberately single-worker; callers should serialize access.
pub struct CrawlCoordinator<'a> {
    index: &'a PersistentSearchIndex,
    scheduler: &'a mut HostScheduler,
    budget: &'a mut CrawlBudget,
    queue: &'a mut CrawlQueue,
    fetch_config: FetchConfig,
}

impl<'a> CrawlCoordinator<'a> {
    pub fn new(
        index: &'a PersistentSearchIndex,
        scheduler: &'a mut HostScheduler,
        budget: &'a mut CrawlBudget,
        queue: &'a mut CrawlQueue,
        mut fetch_config: FetchConfig,
    ) -> Self {
        fetch_config.max_body_bytes = fetch_config.max_body_bytes
            .min(budget.max_page_bytes() as u64)
            .min(budget.remaining_total_bytes());
        Self { index, scheduler, budget, queue, fetch_config }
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
        let tracker = RedirectTracker::new(url, MAX_REDIRECTS)
            .map_err(|_| CoordinatorError::InvalidUrl)?;
        let origin_host = tracker.current().host().to_owned();
        if !robots.can_fetch(tracker.current().canonical_url()) {
            return Err(CoordinatorError::RobotsDenied);
        }
        self.budget.check_page_capacity(&origin_host)?;

        if let Some(delay) = robots.crawl_delay_ms() {
            self.scheduler.set_host_delay(&origin_host, delay)?;
        }
        match self.scheduler.try_start(&origin_host, now_ms)? {
            StartDecision::Started => {}
            StartDecision::WaitUntil(retry_at_ms) => {
                return Ok(CrawlDecision::Deferred { retry_at_ms });
            }
            StartDecision::AtGlobalCapacity | StartDecision::AtHostCapacity => {
                return Ok(CrawlDecision::Deferred { retry_at_ms: now_ms.saturating_add(250) });
            }
        }

        let result = self.fetch_and_index(tracker, robots, origin_host.clone(), document_id.into()).await;
        let released = self.scheduler.finish(&origin_host);
        if !released {
            return Err(CoordinatorError::Scheduler(SchedulerError::InvalidConfiguration));
        }
        result
    }

    async fn fetch_and_index(
        &mut self,
        mut tracker: RedirectTracker,
        robots: &OriginRobotsPolicy,
        origin_host: String,
        document_id: String,
    ) -> Result<CrawlDecision, CoordinatorError> {
        loop {
            self.budget.check_redirects(tracker.redirects_followed())?;
            let current_url = tracker.current().canonical_url().to_owned();
            if tracker.current().host() != origin_host {
                return Err(CoordinatorError::CrossOriginRedirect);
            }
            if !robots.can_fetch(&current_url) {
                return Err(CoordinatorError::RobotsDenied);
            }

            match fetch_once(&current_url, &self.fetch_config).await? {
                FetchOutcome::Redirect { location, .. } => {
                    let next = tracker.follow(&location)
                        .map_err(|_| CoordinatorError::InvalidUrl)?;
                    if next.host() != origin_host {
                        return Err(CoordinatorError::CrossOriginRedirect);
                    }
                    if !robots.can_fetch(next.canonical_url()) {
                        return Err(CoordinatorError::RobotsDenied);
                    }
                }
                FetchOutcome::Page { url, body, .. } => {
                    let html = str::from_utf8(&body).map_err(|_| CoordinatorError::InvalidUtf8)?;
                    self.budget.record_page(&origin_host, body.len())?;
                    let prepared = ingest_html_page(
                        self.index,
                        document_id.clone(),
                        &url,
                        html,
                    )?;
                    let discovered_links = self.enqueue_links(&prepared);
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

    fn enqueue_links(&mut self, prepared: &PreparedPage) -> usize {
        prepared.outbound_links.iter()
            .filter(|url| self.queue.enqueue((*url).clone()))
            .count()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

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
            assert!(queue.enqueue(format!("https://host.example/{index}")));
        }
        assert!(!queue.enqueue("https://overflow.example/".into()));
        assert_eq!(queue.len(), MAX_QUEUE_ITEMS);
    }

    #[test]
    fn queue_bounds_total_deduplication_state_after_items_are_popped() {
        let mut queue = CrawlQueue::new();
        for index in 0..MAX_KNOWN_URLS {
            assert!(queue.enqueue(format!("https://bounded.example/{index}")));
            assert!(queue.pop().is_some());
        }
        assert!(!queue.enqueue("https://bounded.example/overflow".into()));
        assert!(queue.is_empty());
    }

    #[test]
    fn robots_policy_is_bound_to_exact_origin_host() {
        let policy = RobotsPolicy::parse(
            "User-agent: LuoBot\nDisallow: /private",
            "LuoBot",
        );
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
            "User-agent: LuoBot\\nDisallow: /private",
            "LuoBot",
        ).unwrap();
        let mut cache = RobotsPolicyCache::new();
        assert!(cache.insert(policy, 100, 50));
        assert!(cache.get("HTTPS://EXAMPLE.ORG:443", 149).unwrap().can_fetch("https://example.org/public"));
        assert!(cache.get("https://example.org:443", 150).is_none());
        assert!(cache.is_empty());

        let denied = OriginRobotsPolicy::deny_all("https://blocked.example.org/robots.txt").unwrap();
        assert!(!denied.can_fetch("https://blocked.example.org/public"));
    }

    #[test]
    fn coordinator_error_types_are_explicit() {
        assert_eq!(CoordinatorError::RobotsDenied, CoordinatorError::RobotsDenied);
        assert_eq!(CoordinatorError::CrossOriginRedirect, CoordinatorError::CrossOriginRedirect);
    }
}
