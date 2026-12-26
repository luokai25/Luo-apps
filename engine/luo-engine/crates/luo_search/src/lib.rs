//! First-party lexical index primitives for Luo Search.
//! This crate deliberately performs no network access and parses no untrusted HTML.

use std::collections::{BTreeMap, HashMap, HashSet};
use std::fs::{self, File, OpenOptions};
use std::io::{Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};

const MAX_QUERY_CHARS: usize = 512;
const MAX_QUERY_TERMS: usize = 64;
const MAX_ID_CHARS: usize = 128;
const MAX_URL_CHARS: usize = 8_192;
const MAX_TITLE_CHARS: usize = 512;
const MAX_SNIPPET_CHARS: usize = 2_048;
const MAX_BODY_CHARS: usize = 100_000;
const K1: f64 = 1.2;
const B: f64 = 0.75;
const SNAPSHOT_MAGIC: &[u8; 8] = b"LUOIDX01";
const WAL_MAGIC: &[u8; 8] = b"LUOWAL01";
const MAX_WAL_RECORD_BYTES: usize = 16 * 1024 * 1024;
const MAX_WAL_FILE_BYTES: u64 = 512 * 1024 * 1024;
const MAX_WAL_BATCH_DOCUMENTS: usize = 10_000;
const SNAPSHOT_VERSION: u32 = 1;
const MAX_SNAPSHOT_BYTES: usize = 256 * 1024 * 1024;
const MAX_SNAPSHOT_DOCUMENTS: usize = 100_000;
static TEMP_FILE_COUNTER: AtomicU64 = AtomicU64::new(0);

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SearchDocument {
    pub id: String,
    pub url: String,
    pub title: String,
    pub snippet: String,
    pub body: String,
}

#[derive(Clone, Debug, PartialEq)]
pub struct SearchHit {
    pub id: String,
    pub url: String,
    pub title: String,
    pub snippet: String,
    pub score: f64,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum IndexError {
    InvalidId,
    InvalidUrl,
    FieldTooLong,
    EmptyDocument,
    InvalidQuery,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum PersistenceError {
    Io(String),
    InvalidFormat,
    UnsupportedVersion,
    ChecksumMismatch,
    SnapshotTooLarge,
    WalRecordTooLarge,
    WalTooLarge,
    Index(IndexError),
}

#[derive(Clone, Copy, Debug, Default)]
struct TermFrequency {
    title: u32,
    body: u32,
}

#[derive(Clone, Debug)]
struct IndexedDocument {
    document: SearchDocument,
    body_length: usize,
}

#[derive(Clone, Default)]
pub struct SearchIndex {
    documents: HashMap<String, IndexedDocument>,
    postings: BTreeMap<String, HashMap<String, TermFrequency>>,
    total_body_terms: usize,
}

impl SearchIndex {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn len(&self) -> usize {
        self.documents.len()
    }
    pub fn is_empty(&self) -> bool {
        self.documents.is_empty()
    }

    /// Insert or replace a document. Replacing an ID first removes its old postings.
    pub fn upsert(&mut self, document: SearchDocument) -> Result<(), IndexError> {
        validate_indexable_document(&document)?;
        self.upsert_validated(document);
        Ok(())
    }

    fn upsert_validated(&mut self, document: SearchDocument) {
        let title_terms = tokenize(&document.title);
        let body_terms = tokenize(&document.body);

        // Validation happens before removing the old record. The private
        // insertion path is used only after the caller has validated every
        // transaction member, so it cannot fail halfway through a WAL commit.
        self.remove(&document.id);
        let body_length = body_terms.len();
        let mut frequencies: HashMap<String, TermFrequency> = HashMap::new();
        for term in title_terms {
            frequencies.entry(term).or_default().title += 1;
        }
        for term in body_terms {
            frequencies.entry(term).or_default().body += 1;
        }
        for (term, frequency) in frequencies {
            self.postings
                .entry(term)
                .or_default()
                .insert(document.id.clone(), frequency);
        }
        self.total_body_terms = self.total_body_terms.saturating_add(body_length);
        self.documents.insert(
            document.id.clone(),
            IndexedDocument {
                document,
                body_length,
            },
        );
    }

    pub fn remove(&mut self, id: &str) -> bool {
        let Some(old) = self.documents.remove(id) else {
            return false;
        };
        let title_terms = tokenize(&old.document.title);
        let body_terms = tokenize(&old.document.body);
        let terms: HashSet<String> = title_terms.into_iter().chain(body_terms).collect();
        for term in terms {
            if let Some(posting) = self.postings.get_mut(&term) {
                posting.remove(id);
                if posting.is_empty() {
                    self.postings.remove(&term);
                }
            }
        }
        self.total_body_terms = self.total_body_terms.saturating_sub(old.body_length);
        true
    }

    /// Persist a versioned snapshot. The temporary file is synced before replacement.
    /// The checksum detects accidental corruption; it is not an authenticity mechanism.
    pub fn save_to(&self, path: impl AsRef<Path>) -> Result<(), PersistenceError> {
        if self.documents.len() > MAX_SNAPSHOT_DOCUMENTS {
            return Err(PersistenceError::SnapshotTooLarge);
        }
        let mut payload = Vec::new();
        put_u32(&mut payload, self.documents.len() as u32);
        let mut documents: Vec<&SearchDocument> = self
            .documents
            .values()
            .map(|entry| &entry.document)
            .collect();
        documents.sort_by(|a, b| a.id.cmp(&b.id));
        for document in documents {
            put_string(&mut payload, &document.id)?;
            put_string(&mut payload, &document.url)?;
            put_string(&mut payload, &document.title)?;
            put_string(&mut payload, &document.snippet)?;
            put_string(&mut payload, &document.body)?;
            if payload.len() > MAX_SNAPSHOT_BYTES {
                return Err(PersistenceError::SnapshotTooLarge);
            }
        }

        let mut snapshot = Vec::with_capacity(8 + 4 + 8 + payload.len());
        snapshot.extend_from_slice(SNAPSHOT_MAGIC);
        put_u32(&mut snapshot, SNAPSHOT_VERSION);
        put_u64(&mut snapshot, payload.len() as u64);
        put_u64(&mut snapshot, checksum(&payload));
        snapshot.extend_from_slice(&payload);

        let destination = path.as_ref();
        // A previous process may have left a temp file with the same PID and
        // sequence after a crash. Retry collisions; create_new prevents
        // following a pre-existing symlink or overwriting another writer's temp.
        let (temporary, mut file) = loop {
            let candidate = temporary_path(destination);
            match OpenOptions::new()
                .write(true)
                .create_new(true)
                .open(&candidate)
            {
                Ok(file) => break (candidate, file),
                Err(error) if error.kind() == std::io::ErrorKind::AlreadyExists => continue,
                Err(error) => return Err(io_error(error)),
            }
        };
        let write_result = (|| {
            file.write_all(&snapshot).map_err(io_error)?;
            file.sync_all().map_err(io_error)?;
            fs::rename(&temporary, destination).map_err(io_error)?;
            sync_parent_directory(destination)?;
            Ok(())
        })();
        if write_result.is_err() {
            let _ = fs::remove_file(&temporary);
        }
        write_result
    }

    /// Load a snapshot only after validating its size, format, checksum and every document.
    pub fn load_from(path: impl AsRef<Path>) -> Result<Self, PersistenceError> {
        let file = File::open(path).map_err(io_error)?;
        let metadata = file.metadata().map_err(io_error)?;
        if metadata.len() > MAX_SNAPSHOT_BYTES as u64 + 28 {
            return Err(PersistenceError::SnapshotTooLarge);
        }
        let mut bytes = Vec::with_capacity(metadata.len() as usize);
        file.take((MAX_SNAPSHOT_BYTES as u64) + 29)
            .read_to_end(&mut bytes)
            .map_err(io_error)?;
        if bytes.len() > MAX_SNAPSHOT_BYTES + 28
            || bytes.len() < 28
            || &bytes[..8] != SNAPSHOT_MAGIC
        {
            return Err(PersistenceError::InvalidFormat);
        }
        let version = read_u32(&bytes, 8)?;
        if version != SNAPSHOT_VERSION {
            return Err(PersistenceError::UnsupportedVersion);
        }
        let payload_len = usize::try_from(read_u64(&bytes, 12)?)
            .map_err(|_| PersistenceError::SnapshotTooLarge)?;
        let expected_checksum = read_u64(&bytes, 20)?;
        if payload_len > MAX_SNAPSHOT_BYTES || bytes.len() != 28 + payload_len {
            return Err(PersistenceError::InvalidFormat);
        }
        let payload = &bytes[28..];
        if checksum(payload) != expected_checksum {
            return Err(PersistenceError::ChecksumMismatch);
        }

        let mut cursor = 0usize;
        let count = take_u32(payload, &mut cursor)? as usize;
        if count > MAX_SNAPSHOT_DOCUMENTS {
            return Err(PersistenceError::SnapshotTooLarge);
        }
        let mut index = Self::new();
        let mut seen_ids = HashSet::with_capacity(count);
        for _ in 0..count {
            let document = SearchDocument {
                id: take_string(payload, &mut cursor, MAX_ID_CHARS)?,
                url: take_string(payload, &mut cursor, MAX_URL_CHARS)?,
                title: take_string(payload, &mut cursor, MAX_TITLE_CHARS)?,
                snippet: take_string(payload, &mut cursor, MAX_SNIPPET_CHARS)?,
                body: take_string(payload, &mut cursor, MAX_BODY_CHARS)?,
            };
            if !seen_ids.insert(document.id.clone()) {
                return Err(PersistenceError::InvalidFormat);
            }
            index.upsert(document).map_err(PersistenceError::Index)?;
        }
        if cursor != payload.len() {
            return Err(PersistenceError::InvalidFormat);
        }
        Ok(index)
    }

    pub fn search(&self, query: &str, limit: usize) -> Result<Vec<SearchHit>, IndexError> {
        if query.chars().count() > MAX_QUERY_CHARS {
            return Err(IndexError::InvalidQuery);
        }
        let terms = tokenize(query);
        if terms.is_empty() || terms.len() > MAX_QUERY_TERMS {
            return Err(IndexError::InvalidQuery);
        }
        let query_terms = terms;
        let mut unique_terms = query_terms.clone();
        unique_terms.sort();
        unique_terms.dedup();
        let query_term_count = unique_terms.len();
        let document_count = self.documents.len() as f64;
        if document_count == 0.0 {
            return Ok(Vec::new());
        }
        let average_length = (self.total_body_terms as f64 / document_count).max(1.0);
        let mut scores: HashMap<String, f64> = HashMap::new();
        let mut matched_terms: HashMap<String, usize> = HashMap::new();

        for term in unique_terms {
            let Some(posting) = self.postings.get(&term) else {
                continue;
            };
            let df = posting.len() as f64;
            let idf = ((document_count - df + 0.5) / (df + 0.5) + 1.0).ln();
            for (id, tf) in posting {
                let Some(indexed) = self.documents.get(id) else {
                    continue;
                };
                let body_tf = tf.body as f64;
                let norm =
                    body_tf + K1 * (1.0 - B + B * indexed.body_length as f64 / average_length);
                let body_score = if body_tf > 0.0 {
                    idf * body_tf * (K1 + 1.0) / norm
                } else {
                    0.0
                };
                let title_score = idf * tf.title as f64 * 2.5;
                *scores.entry(id.clone()).or_default() += body_score + title_score;
                *matched_terms.entry(id.clone()).or_default() += 1;
            }
        }

        let mut hits: Vec<SearchHit> = scores
            .into_iter()
            .filter_map(|(id, score)| {
                let indexed = self.documents.get(&id)?;
                let coverage = matched_terms.get(&id).copied().unwrap_or(0) as f64
                    / query_term_count.max(1) as f64;
                // Title length is tightly bounded, so phrase matching stays cheap even
                // when a common query term matches a large portion of the index.
                let title_terms = tokenize(&indexed.document.title);
                let title_phrase = contains_token_phrase(&title_terms, &query_terms);
                let exact_title = title_terms == query_terms;
                let title_prefix =
                    title_terms.len() > query_terms.len() && title_terms.starts_with(&query_terms);
                let phrase_boost = if title_phrase { 4.0 } else { 0.0 };
                let title_match_boost = if exact_title {
                    8.0
                } else if title_prefix {
                    3.5
                } else {
                    0.0
                };
                let relevance_score =
                    score * (1.0 + coverage * 0.2) + phrase_boost + title_match_boost;
                Some(SearchHit {
                    id,
                    url: indexed.document.url.clone(),
                    title: indexed.document.title.clone(),
                    snippet: indexed.document.snippet.clone(),
                    score: relevance_score,
                })
            })
            .collect();
        hits.sort_by(|a, b| b.score.total_cmp(&a.score).then_with(|| a.url.cmp(&b.url)));
        hits.truncate(limit.clamp(1, 50));

        // Build query-aware snippets only for the final result set. This keeps
        // snippet extraction bounded by the requested page size, not the full
        // number of documents matching common terms.
        for hit in &mut hits {
            if let Some(indexed) = self.documents.get(&hit.id) {
                hit.snippet = query_snippet(
                    &indexed.document.body,
                    &query_terms,
                    &indexed.document.snippet,
                );
            }
        }
        Ok(hits)
    }
}

/// Errors returned by the disk-backed index owner.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum StoreError {
    Persistence(PersistenceError),
    Index(IndexError),
    LockPoisoned,
}

/// Owns a disk-backed index. Mutations are appended to a write-ahead log
/// and synced before becoming visible to readers. Snapshots are compacted
/// separately, so normal indexing does not rewrite the complete index.
pub struct PersistentSearchIndex {
    path: PathBuf,
    wal_path: PathBuf,
    // Held for the complete store lifetime. This prevents separate store
    // instances/processes from interleaving WAL writes or compacting each
    // other's snapshots. The OS releases this lock automatically on process
    // death; the persistent lock file is never unlinked.
    _writer_lock: StoreWriterLock,
    index: std::sync::Mutex<SearchIndex>,
}

struct StoreWriterLock {
    _file: File,
}

impl StoreWriterLock {
    fn acquire(snapshot_path: &Path) -> Result<Self, PersistenceError> {
        let mut lock_path = snapshot_path.as_os_str().to_os_string();
        lock_path.push(".lock");
        let lock_path = PathBuf::from(lock_path);
        let mut file = OpenOptions::new()
            .read(true)
            .write(true)
            .create(true)
            .truncate(false)
            .open(&lock_path)
            .map_err(io_error)?;

        file.try_lock().map_err(|error| {
            PersistenceError::Io(format!(
                "could not acquire search index writer lock: {error:?}"
            ))
        })?;

        // The OS releases this advisory lock automatically when the process
        // exits or crashes. Keep the lock file itself in place: unlinking a
        // locked file can let another process lock a different inode.
        file.set_len(0).map_err(io_error)?;
        file.seek(SeekFrom::Start(0)).map_err(io_error)?;
        let owner = format!("pid={}\n", std::process::id());
        file.write_all(owner.as_bytes()).map_err(io_error)?;
        file.sync_all().map_err(io_error)?;
        sync_parent_directory(&lock_path)?;

        Ok(Self { _file: file })
    }
}

impl PersistentSearchIndex {
    /// Open a snapshot and replay its WAL. An incomplete final WAL record is
    /// treated as a torn write and truncated; a complete corrupt record fails closed.
    pub fn open(path: impl Into<PathBuf>) -> Result<Self, PersistenceError> {
        let path = path.into();
        let writer_lock = StoreWriterLock::acquire(&path)?;
        let wal_path = wal_path(&path);
        let mut index = if path.exists() {
            SearchIndex::load_from(&path)?
        } else {
            SearchIndex::new()
        };
        replay_wal(&wal_path, &mut index)?;
        Ok(Self {
            path,
            wal_path,
            _writer_lock: writer_lock,
            index: std::sync::Mutex::new(index),
        })
    }

    /// Append and sync one transaction before publishing it in memory.
    pub fn upsert(&self, document: SearchDocument) -> Result<(), StoreError> {
        self.apply_batch(&[document], &[])
    }

    /// Apply a group of changes as one WAL transaction.
    /// Failed validation or disk writes leave the visible index unchanged.
    pub fn apply_batch(
        &self,
        upserts: &[SearchDocument],
        removals: &[String],
    ) -> Result<(), StoreError> {
        if upserts.len() > MAX_WAL_BATCH_DOCUMENTS || removals.len() > MAX_WAL_BATCH_DOCUMENTS {
            return Err(StoreError::Persistence(PersistenceError::WalRecordTooLarge));
        }
        // Validate the complete transaction before touching the WAL or live
        // index. Once the WAL is synced, applying these already-validated
        // operations is infallible and avoids cloning the entire index per page.
        for document in upserts {
            validate_indexable_document(document).map_err(StoreError::Index)?;
        }
        let record = encode_wal_transaction(upserts, removals).map_err(StoreError::Persistence)?;
        let mut current = self.index.lock().map_err(|_| StoreError::LockPoisoned)?;
        append_wal_record(&self.wal_path, &record).map_err(StoreError::Persistence)?;
        for id in removals {
            current.remove(id);
        }
        for document in upserts {
            current.upsert_validated(document.clone());
        }
        Ok(())
    }

    /// Commit a deletion to the WAL before publishing the deletion to readers.
    pub fn remove(&self, id: &str) -> Result<bool, StoreError> {
        let mut current = self.index.lock().map_err(|_| StoreError::LockPoisoned)?;
        if !current.documents.contains_key(id) {
            return Ok(false);
        }
        let record =
            encode_wal_transaction(&[], &[id.to_owned()]).map_err(StoreError::Persistence)?;
        append_wal_record(&self.wal_path, &record).map_err(StoreError::Persistence)?;
        current.remove(id);
        Ok(true)
    }

    /// Write a compacted snapshot, then clear the WAL. If interrupted after
    /// snapshot replacement but before WAL truncation, replaying the old
    /// transactions is safe because the log is an ordered sequence of
    /// idempotent upserts and removals.
    pub fn compact(&self) -> Result<(), StoreError> {
        let current = self.index.lock().map_err(|_| StoreError::LockPoisoned)?;
        compact_locked(&self.path, &self.wal_path, &current)
    }

    /// Compact when the WAL reaches the caller's operational threshold.
    /// The hard 512 MiB file limit remains enforced even if this is not called.
    pub fn compact_if_wal_exceeds(&self, threshold_bytes: u64) -> Result<bool, StoreError> {
        let current = self.index.lock().map_err(|_| StoreError::LockPoisoned)?;
        let size = match std::fs::metadata(&self.wal_path) {
            Ok(metadata) => metadata.len(),
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => 0,
            Err(error) => return Err(StoreError::Persistence(io_error(error))),
        };
        if size < threshold_bytes {
            return Ok(false);
        }
        compact_locked(&self.path, &self.wal_path, &current)?;
        Ok(true)
    }

    pub fn wal_size_bytes(&self) -> Result<u64, StoreError> {
        match std::fs::metadata(&self.wal_path) {
            Ok(metadata) => Ok(metadata.len()),
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(0),
            Err(error) => Err(StoreError::Persistence(io_error(error))),
        }
    }

    pub fn search(&self, query: &str, limit: usize) -> Result<Vec<SearchHit>, StoreError> {
        let current = self.index.lock().map_err(|_| StoreError::LockPoisoned)?;
        current.search(query, limit).map_err(StoreError::Index)
    }

    pub fn len(&self) -> Result<usize, StoreError> {
        self.index
            .lock()
            .map(|index| index.len())
            .map_err(|_| StoreError::LockPoisoned)
    }

    pub fn is_empty(&self) -> Result<bool, StoreError> {
        self.index
            .lock()
            .map(|index| index.is_empty())
            .map_err(|_| StoreError::LockPoisoned)
    }
}

fn compact_locked(
    snapshot_path: &Path,
    wal_file_path: &Path,
    index: &SearchIndex,
) -> Result<(), StoreError> {
    index
        .save_to(snapshot_path)
        .map_err(StoreError::Persistence)?;
    let (file, created) = match OpenOptions::new()
        .write(true)
        .create_new(true)
        .open(wal_file_path)
    {
        Ok(file) => (file, true),
        Err(error) if error.kind() == std::io::ErrorKind::AlreadyExists => (
            OpenOptions::new()
                .write(true)
                .truncate(true)
                .open(wal_file_path)
                .map_err(|error| StoreError::Persistence(io_error(error)))?,
            false,
        ),
        Err(error) => return Err(StoreError::Persistence(io_error(error))),
    };
    file.sync_all()
        .map_err(|error| StoreError::Persistence(io_error(error)))?;
    if created {
        sync_parent_directory(wal_file_path).map_err(StoreError::Persistence)?;
    }
    Ok(())
}

fn wal_path(snapshot: &Path) -> PathBuf {
    let mut name = snapshot.as_os_str().to_os_string();
    name.push(".wal");
    PathBuf::from(name)
}

fn encode_wal_transaction(
    upserts: &[SearchDocument],
    removals: &[String],
) -> Result<Vec<u8>, PersistenceError> {
    let mut payload = Vec::new();
    put_u32(&mut payload, removals.len() as u32);
    for id in removals {
        put_string(&mut payload, id)?;
    }
    put_u32(&mut payload, upserts.len() as u32);
    for document in upserts {
        put_string(&mut payload, &document.id)?;
        put_string(&mut payload, &document.url)?;
        put_string(&mut payload, &document.title)?;
        put_string(&mut payload, &document.snippet)?;
        put_string(&mut payload, &document.body)?;
        if payload.len() > MAX_WAL_RECORD_BYTES {
            return Err(PersistenceError::WalRecordTooLarge);
        }
    }
    if payload.len() > MAX_WAL_RECORD_BYTES {
        return Err(PersistenceError::WalRecordTooLarge);
    }
    Ok(payload)
}

fn decode_wal_transaction(payload: &[u8], index: &mut SearchIndex) -> Result<(), PersistenceError> {
    let mut cursor = 0usize;
    let removal_count = take_u32(payload, &mut cursor)? as usize;
    if removal_count > MAX_WAL_BATCH_DOCUMENTS {
        return Err(PersistenceError::InvalidFormat);
    }
    let mut removals = Vec::with_capacity(removal_count);
    for _ in 0..removal_count {
        removals.push(take_string(payload, &mut cursor, MAX_ID_CHARS)?);
    }
    let upsert_count = take_u32(payload, &mut cursor)? as usize;
    if upsert_count > MAX_WAL_BATCH_DOCUMENTS {
        return Err(PersistenceError::InvalidFormat);
    }
    let mut upserts = Vec::with_capacity(upsert_count);
    for _ in 0..upsert_count {
        upserts.push(SearchDocument {
            id: take_string(payload, &mut cursor, MAX_ID_CHARS)?,
            url: take_string(payload, &mut cursor, MAX_URL_CHARS)?,
            title: take_string(payload, &mut cursor, MAX_TITLE_CHARS)?,
            snippet: take_string(payload, &mut cursor, MAX_SNIPPET_CHARS)?,
            body: take_string(payload, &mut cursor, MAX_BODY_CHARS)?,
        });
    }
    if cursor != payload.len() {
        return Err(PersistenceError::InvalidFormat);
    }
    for id in removals {
        index.remove(&id);
    }
    for document in upserts {
        index.upsert(document).map_err(PersistenceError::Index)?;
    }
    Ok(())
}

fn append_wal_record(path: &Path, payload: &[u8]) -> Result<(), PersistenceError> {
    if payload.len() > MAX_WAL_RECORD_BYTES {
        return Err(PersistenceError::WalRecordTooLarge);
    }
    let (mut file, created) = match OpenOptions::new()
        .write(true)
        .read(true)
        .create_new(true)
        .open(path)
    {
        Ok(file) => (file, true),
        Err(error) if error.kind() == std::io::ErrorKind::AlreadyExists => (
            OpenOptions::new()
                .truncate(false)
                .read(true)
                .write(true)
                .open(path)
                .map_err(io_error)?,
            false,
        ),
        Err(error) => return Err(io_error(error)),
    };
    if created {
        if let Err(error) = sync_parent_directory(path) {
            drop(file);
            let _ = fs::remove_file(path);
            return Err(error);
        }
    }
    let start = file.seek(SeekFrom::End(0)).map_err(io_error)?;
    let record_size = 20u64
        .checked_add(payload.len() as u64)
        .ok_or(PersistenceError::WalTooLarge)?;
    if start
        .checked_add(record_size)
        .is_none_or(|size| size > MAX_WAL_FILE_BYTES)
    {
        return Err(PersistenceError::WalTooLarge);
    }
    let mut record = Vec::with_capacity(20 + payload.len());
    record.extend_from_slice(WAL_MAGIC);
    put_u32(&mut record, payload.len() as u32);
    put_u64(&mut record, checksum(payload));
    record.extend_from_slice(payload);
    if let Err(error) = file.write_all(&record).and_then(|_| file.sync_data()) {
        let _ = file.set_len(start);
        let _ = file.sync_data();
        return Err(io_error(error));
    }
    Ok(())
}

fn replay_wal(path: &Path, index: &mut SearchIndex) -> Result<(), PersistenceError> {
    if !path.exists() {
        return Ok(());
    }
    let mut file = OpenOptions::new()
        .read(true)
        .write(true)
        .open(path)
        .map_err(io_error)?;
    let file_len = file.metadata().map_err(io_error)?.len();
    if file_len > MAX_WAL_FILE_BYTES {
        return Err(PersistenceError::WalTooLarge);
    }
    let mut offset = 0u64;
    while offset < file_len {
        let remaining = file_len - offset;
        if remaining < 20 {
            file.set_len(offset).map_err(io_error)?;
            file.sync_all().map_err(io_error)?;
            break;
        }
        file.seek(SeekFrom::Start(offset)).map_err(io_error)?;
        let mut header = [0u8; 20];
        file.read_exact(&mut header).map_err(io_error)?;
        if &header[..8] != WAL_MAGIC {
            return Err(PersistenceError::InvalidFormat);
        }
        let length = u32::from_le_bytes(
            header[8..12]
                .try_into()
                .map_err(|_| PersistenceError::InvalidFormat)?,
        ) as usize;
        let expected_checksum = u64::from_le_bytes(
            header[12..20]
                .try_into()
                .map_err(|_| PersistenceError::InvalidFormat)?,
        );
        if length > MAX_WAL_RECORD_BYTES {
            return Err(PersistenceError::WalRecordTooLarge);
        }
        let record_end = offset
            .checked_add(20)
            .and_then(|value| value.checked_add(length as u64))
            .ok_or(PersistenceError::WalRecordTooLarge)?;
        if record_end > file_len {
            file.set_len(offset).map_err(io_error)?;
            file.sync_all().map_err(io_error)?;
            break;
        }
        let mut payload = vec![0u8; length];
        file.read_exact(&mut payload).map_err(io_error)?;
        if checksum(&payload) != expected_checksum {
            return Err(PersistenceError::ChecksumMismatch);
        }
        decode_wal_transaction(&payload, index)?;
        offset = record_end;
    }
    Ok(())
}

fn sync_parent_directory(path: &Path) -> Result<(), PersistenceError> {
    let parent = path
        .parent()
        .filter(|parent| !parent.as_os_str().is_empty())
        .unwrap_or_else(|| Path::new("."));
    File::open(parent)
        .and_then(|directory| directory.sync_all())
        .map_err(io_error)
}

fn io_error(error: std::io::Error) -> PersistenceError {
    PersistenceError::Io(error.to_string())
}

fn temporary_path(path: &Path) -> PathBuf {
    let mut name = path.as_os_str().to_os_string();
    let sequence = TEMP_FILE_COUNTER.fetch_add(1, Ordering::Relaxed);
    name.push(format!(".tmp-{}-{sequence}", std::process::id()));
    PathBuf::from(name)
}

fn put_u32(output: &mut Vec<u8>, value: u32) {
    output.extend_from_slice(&value.to_le_bytes());
}
fn put_u64(output: &mut Vec<u8>, value: u64) {
    output.extend_from_slice(&value.to_le_bytes());
}

fn put_string(output: &mut Vec<u8>, value: &str) -> Result<(), PersistenceError> {
    let length = u32::try_from(value.len()).map_err(|_| PersistenceError::SnapshotTooLarge)?;
    put_u32(output, length);
    output.extend_from_slice(value.as_bytes());
    Ok(())
}

fn read_u32(bytes: &[u8], offset: usize) -> Result<u32, PersistenceError> {
    let data = bytes
        .get(offset..offset + 4)
        .ok_or(PersistenceError::InvalidFormat)?;
    Ok(u32::from_le_bytes(
        data.try_into()
            .map_err(|_| PersistenceError::InvalidFormat)?,
    ))
}

fn read_u64(bytes: &[u8], offset: usize) -> Result<u64, PersistenceError> {
    let data = bytes
        .get(offset..offset + 8)
        .ok_or(PersistenceError::InvalidFormat)?;
    Ok(u64::from_le_bytes(
        data.try_into()
            .map_err(|_| PersistenceError::InvalidFormat)?,
    ))
}

fn take_u32(bytes: &[u8], cursor: &mut usize) -> Result<u32, PersistenceError> {
    let value = read_u32(bytes, *cursor)?;
    *cursor = (*cursor)
        .checked_add(4)
        .ok_or(PersistenceError::InvalidFormat)?;
    Ok(value)
}

fn take_string(
    bytes: &[u8],
    cursor: &mut usize,
    max_chars: usize,
) -> Result<String, PersistenceError> {
    let length = take_u32(bytes, cursor)? as usize;
    if length > MAX_BODY_CHARS * 4 || *cursor > bytes.len() || length > bytes.len() - *cursor {
        return Err(PersistenceError::InvalidFormat);
    }
    let value = std::str::from_utf8(&bytes[*cursor..*cursor + length])
        .map_err(|_| PersistenceError::InvalidFormat)?;
    if value.chars().count() > max_chars {
        return Err(PersistenceError::SnapshotTooLarge);
    }
    *cursor += length;
    Ok(value.to_owned())
}

// FNV-1a is used only for accidental-corruption detection, never for security decisions.
fn checksum(bytes: &[u8]) -> u64 {
    bytes.iter().fold(0xcbf29ce484222325u64, |hash, byte| {
        (hash ^ u64::from(*byte)).wrapping_mul(0x100000001b3)
    })
}

fn validate_indexable_document(document: &SearchDocument) -> Result<(), IndexError> {
    validate_document(document)?;
    if tokenize(&document.title).is_empty() && tokenize(&document.body).is_empty() {
        return Err(IndexError::EmptyDocument);
    }
    Ok(())
}

fn validate_document(document: &SearchDocument) -> Result<(), IndexError> {
    if document.id.is_empty()
        || document.id.chars().count() > MAX_ID_CHARS
        || document.id.chars().any(char::is_control)
    {
        return Err(IndexError::InvalidId);
    }
    let Some(authority_and_path) = document.url.strip_prefix("https://") else {
        return Err(IndexError::InvalidUrl);
    };
    let authority = authority_and_path
        .split(['/', '?', '#'])
        .next()
        .unwrap_or("");
    if authority.is_empty()
        || authority.contains('@')
        || authority
            .chars()
            .any(|character| character.is_whitespace() || character.is_control())
        || document.url.chars().any(char::is_control)
    {
        return Err(IndexError::InvalidUrl);
    }
    if document.url.chars().count() > MAX_URL_CHARS
        || document.title.chars().count() > MAX_TITLE_CHARS
        || document.snippet.chars().count() > MAX_SNIPPET_CHARS
        || document.body.chars().count() > MAX_BODY_CHARS
    {
        return Err(IndexError::FieldTooLong);
    }
    Ok(())
}

fn contains_token_phrase(haystack: &[String], needle: &[String]) -> bool {
    !needle.is_empty()
        && haystack
            .windows(needle.len())
            .any(|window| window == needle)
}

/// Extract a compact, Unicode-safe excerpt around the first query-term match.
/// The body is already bounded at ingestion; callers invoke this only for the
/// final, truncated result set. The stored snippet remains the fallback.
fn query_snippet(body: &str, query_terms: &[String], fallback: &str) -> String {
    const WINDOW_CHARS: usize = 220;
    // The visible excerpt begins one third of a window before its anchor,
    // leaving two thirds of the window available for later matches.
    const FORWARD_CHARS: usize = WINDOW_CHARS - WINDOW_CHARS / 3;

    // Deduplicate query terms: repeated words in a query must not count as
    // separate coverage when choosing the best excerpt.
    let mut unique_terms = Vec::new();
    let mut term_ids = HashMap::new();
    for term in query_terms {
        if !term_ids.contains_key(term.as_str()) {
            let id = unique_terms.len();
            unique_terms.push(term.as_str());
            term_ids.insert(term.as_str(), id);
        }
    }

    let mut matches: Vec<(usize, usize)> = Vec::new();
    let mut word = String::new();
    let mut word_start = 0usize;
    let mut char_position = 0usize;

    for character in body.chars() {
        if is_arabic_diacritic(character) || character == '\u{0640}' {
            char_position += 1;
            continue;
        }
        if character.is_alphanumeric() {
            if word.is_empty() {
                word_start = char_position;
            }
            let normalized = match character {
                'أ' | 'إ' | 'آ' | 'ٱ' => 'ا',
                'ى' => 'ي',
                '\u{06A9}' => 'ك',
                '\u{06CC}' => 'ي',
                other => other,
            };
            for lower in normalized.to_lowercase() {
                word.push(lower);
            }
        } else if !word.is_empty() {
            if let Some(term_id) = term_ids.get(word.as_str()) {
                matches.push((word_start, *term_id));
            }
            word.clear();
        }
        char_position += 1;
    }
    if !word.is_empty() {
        if let Some(term_id) = term_ids.get(word.as_str()) {
            matches.push((word_start, *term_id));
        }
    }
    if matches.is_empty() {
        return fallback.chars().take(WINDOW_CHARS).collect();
    }

    // A candidate excerpt anchored at the leftmost match can include matches
    // only within FORWARD_CHARS of that anchor. Keep the sliding window aligned
    // with the excerpt that will actually be returned.
    let mut counts = vec![0usize; unique_terms.len()];
    let mut distinct = 0usize;
    let mut left = 0usize;
    let mut best_left = 0usize;
    let mut best_distinct = 0usize;

    for right in 0..matches.len() {
        let (right_position, right_term) = matches[right];
        counts[right_term] += 1;
        if counts[right_term] == 1 {
            distinct += 1;
        }

        while right_position.saturating_sub(matches[left].0) > FORWARD_CHARS {
            let left_term = matches[left].1;
            counts[left_term] -= 1;
            if counts[left_term] == 0 {
                distinct -= 1;
            }
            left += 1;
        }
        if distinct > best_distinct {
            best_distinct = distinct;
            best_left = left;
        }
    }

    let characters: Vec<char> = body.chars().collect();
    let total_chars = characters.len();
    let match_position = matches[best_left].0;
    let mut start = match_position.saturating_sub(WINDOW_CHARS / 3);
    let mut end = (start + WINDOW_CHARS).min(total_chars);

    // Do not expose an Arabic combining mark without its base character.
    // Move the left edge back to the base, and extend the right edge to
    // include any marks attached to the final visible base character.
    while start > 0 && is_arabic_diacritic(characters[start]) {
        start -= 1;
    }
    while end < total_chars && is_arabic_diacritic(characters[end]) {
        end += 1;
    }

    let excerpt: String = characters[start..end].iter().collect();
    let excerpt = excerpt.trim();
    if excerpt.is_empty() {
        return fallback.chars().take(WINDOW_CHARS).collect();
    }
    let prefix = if start > 0 { "…" } else { "" };
    let suffix = if end < total_chars { "…" } else { "" };
    format!("{prefix}{excerpt}{suffix}")
}

fn tokenize(input: &str) -> Vec<String> {
    let mut output = Vec::new();
    let mut current = String::new();
    for character in input.chars() {
        // Arabic diacritics and tatweel are presentation marks, not word
        // boundaries. Ignore them so vocalized and unvocalized text match.
        if is_arabic_diacritic(character) || character == '\u{0640}' {
            continue;
        }
        if character.is_alphanumeric() {
            let normalized = match character {
                'أ' | 'إ' | 'آ' | 'ٱ' => 'ا',
                'ى' => 'ي',
                '\u{06A9}' => 'ك', // Persian kaf
                '\u{06CC}' => 'ي', // Persian yeh
                other => other,
            };
            for lower in normalized.to_lowercase() {
                current.push(lower);
            }
        } else if !current.is_empty() {
            output.push(std::mem::take(&mut current));
        }
    }
    if !current.is_empty() {
        output.push(current);
    }
    output
}

fn is_arabic_diacritic(character: char) -> bool {
    matches!(character as u32, 0x0610..=0x061A | 0x064B..=0x065F | 0x0670 | 0x06D6..=0x06ED)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn doc(id: &str, title: &str, body: &str) -> SearchDocument {
        SearchDocument {
            id: id.into(),
            url: format!("https://example.test/{id}"),
            title: title.into(),
            snippet: format!("Snippet for {title}"),
            body: body.into(),
        }
    }

    #[test]
    fn query_snippet_prefers_window_covering_more_distinct_query_terms() {
        let body = format!("alpha {} beta gamma", "filler ".repeat(40));
        let terms = vec!["alpha".to_owned(), "beta".to_owned(), "gamma".to_owned()];
        let snippet = query_snippet(&body, &terms, "fallback");
        assert!(snippet.contains("beta gamma"));
        assert!(!snippet.contains("alpha"));
    }

    #[test]
    fn arabic_snippet_start_does_not_split_combining_mark_from_base() {
        let body = format!("ب بَ{}target", "x ".repeat(36));
        let snippet = query_snippet(&body, &tokenize("target"), "fallback");
        assert!(snippet.contains("target"));
        assert!(!snippet.chars().next().is_some_and(is_arabic_diacritic));
        assert!(snippet.contains("بَ"));
    }

    #[test]
    fn arabic_snippet_end_keeps_combining_marks_with_visible_base() {
        let body = format!("{} target{}بَ", "x".repeat(72), " ".repeat(140));
        let snippet = query_snippet(&body, &tokenize("target"), "fallback");
        assert!(snippet.contains("target"));
        assert!(snippet.ends_with("بَ…") || snippet.ends_with("بَ"));
    }

    #[test]
    fn arabic_query_snippet_matches_vocalized_body_text() {
        let body = "مقدمة عن إِنْتِرْنِت ثم شرح طويل";
        let terms = tokenize("انترنت");
        let snippet = query_snippet(body, &terms, "fallback");
        assert!(snippet.contains("إِنْتِرْنِت"));
        assert_ne!(snippet, "fallback");
    }

    #[test]
    fn repeated_query_terms_do_not_inflate_snippet_coverage() {
        let body = format!("alpha {} beta", "filler ".repeat(40));
        let terms = vec!["alpha".to_owned(), "alpha".to_owned(), "beta".to_owned()];
        let snippet = query_snippet(&body, &terms, "fallback");
        assert!(snippet.contains("alpha"));
        assert!(!snippet.contains("beta"));
    }

    #[test]
    fn selected_snippet_window_contains_the_terms_it_counts() {
        let body = format!("alpha {} beta", "filler ".repeat(20));
        let terms = vec!["alpha".to_owned(), "beta".to_owned()];
        let snippet = query_snippet(&body, &terms, "fallback");
        assert!(snippet.contains("alpha"));
        assert!(snippet.contains("beta"));
    }

    #[test]
    fn query_snippet_keeps_first_window_when_term_coverage_ties() {
        let body = format!("alpha {} beta", "filler ".repeat(40));
        let terms = vec!["alpha".to_owned(), "beta".to_owned()];
        let snippet = query_snippet(&body, &terms, "fallback");
        assert!(snippet.contains("alpha"));
        assert!(!snippet.contains("beta"));
    }

    #[test]
    fn arabic_search_matches_vocalized_indexed_content() {
        let mut index = SearchIndex::new();
        index
            .upsert(doc(
                "arabic",
                "دليل الإنترنت",
                "مقدمة عن إِنْتِرْنِت وخدمات الشبكة",
            ))
            .unwrap();
        let hits = index.search("انترنت", 5).unwrap();
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].id, "arabic");
        assert!(hits[0].snippet.contains("إِنْتِرْنِت"));
    }

    #[test]
    fn multilingual_smoke_queries_rank_relevant_pages_first() {
        let mut index = SearchIndex::new();
        index
            .upsert(doc(
                "arabic-ai",
                "دليل الذكاء الاصطناعي",
                "شرح مبسط لتطبيقات الذكاء الاصطناعي والتعلم الآلي",
            ))
            .unwrap();
        index
            .upsert(doc(
                "arabic-noise",
                "دليل السفر",
                "معلومات عن المدن والفنادق والرحلات",
            ))
            .unwrap();
        index
            .upsert(doc(
                "english-browser",
                "Luo Browser Engine",
                "Independent browser rendering and navigation architecture",
            ))
            .unwrap();
        index
            .upsert(doc(
                "english-noise",
                "Cooking guide",
                "Recipes for bread and vegetables",
            ))
            .unwrap();

        let arabic_hits = index.search("الذَّكاء الاصطناعي", 5).unwrap();
        assert_eq!(
            arabic_hits.first().map(|hit| hit.id.as_str()),
            Some("arabic-ai")
        );

        let english_hits = index.search("browser rendering engine", 5).unwrap();
        assert_eq!(
            english_hits.first().map(|hit| hit.id.as_str()),
            Some("english-browser")
        );
    }

    #[test]
    fn exact_title_phrase_ranks_above_body_only_term_repetition() {
        let mut index = SearchIndex::new();
        index
            .upsert(doc(
                "title-match",
                "Luo Browser",
                "A concise overview of the product.",
            ))
            .unwrap();
        index
            .upsert(doc(
                "body-match",
                "Web platform notes",
                &"Luo Browser architecture and navigation. ".repeat(12),
            ))
            .unwrap();

        let hits = index.search("luo browser", 5).unwrap();
        assert_eq!(hits.first().map(|hit| hit.id.as_str()), Some("title-match"));
    }

    #[test]
    fn exact_title_match_ranks_above_a_longer_title_with_the_same_prefix() {
        let mut index = SearchIndex::new();
        index
            .upsert(doc("a-prefix", "Luo Browser Guide", "A short overview."))
            .unwrap();
        index
            .upsert(doc("z-exact", "Luo Browser", "A short overview."))
            .unwrap();

        let hits = index.search("luo browser", 5).unwrap();
        assert_eq!(hits.first().map(|hit| hit.id.as_str()), Some("z-exact"));
    }

    #[test]
    fn equal_relevance_results_have_stable_url_order_and_minimum_limit() {
        let mut index = SearchIndex::new();
        index
            .upsert(doc("z-page", "Common topic", "common phrase"))
            .unwrap();
        index
            .upsert(doc("a-page", "Common topic", "common phrase"))
            .unwrap();

        let hits = index.search("common", 0).unwrap();
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].id, "a-page");
    }

    #[test]
    fn mixed_arabic_english_query_prefers_documents_covering_both_scripts() {
        let mut index = SearchIndex::new();
        index
            .upsert(doc(
                "mixed",
                "Luo Browser محرك البحث",
                "Browser engine architecture with فهرسة وبحث عربي",
            ))
            .unwrap();
        index
            .upsert(doc(
                "english-only",
                "Browser engine architecture",
                "Rendering and navigation internals",
            ))
            .unwrap();
        index
            .upsert(doc(
                "arabic-only",
                "محرك البحث",
                "فهرسة المحتوى واسترجاع المعلومات",
            ))
            .unwrap();

        let hits = index.search("browser محرك", 5).unwrap();
        assert_eq!(hits.first().map(|hit| hit.id.as_str()), Some("mixed"));
    }

    #[test]
    fn punctuation_and_compound_separators_do_not_break_query_matching() {
        let mut index = SearchIndex::new();
        index
            .upsert(doc(
                "complete",
                "Browser Engine Security",
                "Secure browser engine design",
            ))
            .unwrap();
        index
            .upsert(doc(
                "partial",
                "Browser Security",
                "Safe browsing practices",
            ))
            .unwrap();

        let hits = index.search("browser-engine: security?", 5).unwrap();
        assert_eq!(hits.first().map(|hit| hit.id.as_str()), Some("complete"));
    }

    #[test]
    fn arabic_alef_variants_match_in_titles_and_body_text() {
        let mut index = SearchIndex::new();
        index
            .upsert(doc("arabic-title", "آثار ٱلْعِلْم", "مقال عن المعرفة والبحث"))
            .unwrap();

        let hits = index.search("اثار العلم", 5).unwrap();
        assert_eq!(
            hits.first().map(|hit| hit.id.as_str()),
            Some("arabic-title")
        );
    }

    #[test]
    fn tokenizer_normalizes_arabic_diacritics_and_letter_variants() {
        assert_eq!(tokenize("إِنْتِرْنِت"), vec!["انترنت"]);
        assert_eq!(tokenize("آثار ٱلْعِلْم"), vec!["اثار", "العلم"]);
        assert_eq!(tokenize("على"), vec!["علي"]);
    }

    #[test]
    fn wal_threshold_compaction_is_observable_and_idempotent() {
        let path = std::env::temp_dir().join(format!(
            "luo-search-{}-wal-threshold.idx",
            std::process::id()
        ));
        let wal = wal_path(&path);
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(&wal);
        let store = PersistentSearchIndex::open(&path).unwrap();
        store
            .upsert(doc("threshold", "Luo Search", "threshold compaction"))
            .unwrap();
        assert!(store.wal_size_bytes().unwrap() > 0);
        assert!(store.compact_if_wal_exceeds(1).unwrap());
        assert_eq!(store.wal_size_bytes().unwrap(), 0);
        assert!(!store.compact_if_wal_exceeds(1).unwrap());
        assert_eq!(store.search("threshold", 5).unwrap()[0].id, "threshold");
        drop(store);
        let reopened = PersistentSearchIndex::open(&path).unwrap();
        assert_eq!(reopened.search("compaction", 5).unwrap()[0].id, "threshold");
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(&wal);
    }

    #[test]
    fn wal_replays_transactions_and_compaction_preserves_search_results() {
        let path =
            std::env::temp_dir().join(format!("luo-search-{}-wal-compact.idx", std::process::id()));
        let wal = wal_path(&path);
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(&wal);
        {
            let store = PersistentSearchIndex::open(&path).unwrap();
            store
                .upsert(doc("wal-a", "Luo Browser", "durable write ahead log"))
                .unwrap();
            store
                .apply_batch(&[doc("wal-b", "Luo Search", "transaction replay")], &[])
                .unwrap();
            assert_eq!(store.len().unwrap(), 2);
            store.compact().unwrap();
            assert_eq!(std::fs::metadata(&wal).unwrap().len(), 0);
        }
        let reopened = PersistentSearchIndex::open(&path).unwrap();
        assert_eq!(reopened.search("durable", 5).unwrap()[0].id, "wal-a");
        assert_eq!(reopened.search("transaction", 5).unwrap()[0].id, "wal-b");
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(&wal);
    }

    #[test]
    fn empty_wal_is_a_valid_recovery_state() {
        let path =
            std::env::temp_dir().join(format!("luo-search-{}-wal-empty.idx", std::process::id()));
        let wal = wal_path(&path);
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(&wal);
        {
            let store = PersistentSearchIndex::open(&path).unwrap();
            store
                .upsert(doc("empty-wal", "Empty log", "snapshot and empty wal"))
                .unwrap();
            store.compact().unwrap();
        }
        let reopened = PersistentSearchIndex::open(&path).unwrap();
        assert_eq!(reopened.search("snapshot", 5).unwrap()[0].id, "empty-wal");
        assert_eq!(reopened.wal_size_bytes().unwrap(), 0);
        drop(reopened);
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(&wal);
    }

    #[test]
    fn wal_rejects_record_length_above_configured_limit() {
        let path =
            std::env::temp_dir().join(format!("luo-search-{}-wal-length.idx", std::process::id()));
        let wal = wal_path(&path);
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(&wal);
        let store = PersistentSearchIndex::open(&path).unwrap();
        drop(store);
        let mut file = File::create(&wal).unwrap();
        file.write_all(WAL_MAGIC).unwrap();
        file.write_all(&((MAX_WAL_RECORD_BYTES as u32) + 1).to_le_bytes())
            .unwrap();
        file.write_all(&0u64.to_le_bytes()).unwrap();
        file.sync_all().unwrap();
        assert!(matches!(
            PersistentSearchIndex::open(&path),
            Err(PersistenceError::WalRecordTooLarge)
        ));
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(&wal);
    }

    #[test]
    fn wal_hard_file_cap_blocks_new_commits() {
        let path =
            std::env::temp_dir().join(format!("luo-search-{}-wal-cap.idx", std::process::id()));
        let wal = wal_path(&path);
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(&wal);
        let store = PersistentSearchIndex::open(&path).unwrap();
        let file = OpenOptions::new()
            .write(true)
            .create_new(true)
            .open(&wal)
            .unwrap();
        file.set_len(MAX_WAL_FILE_BYTES).unwrap();
        assert!(matches!(
            store.upsert(doc("over-cap", "WAL cap", "must not commit")),
            Err(StoreError::Persistence(PersistenceError::WalTooLarge))
        ));
        assert_eq!(store.len().unwrap(), 0);
        drop(store);
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(&wal);
    }

    #[test]
    fn wal_discards_only_an_incomplete_final_record() {
        let path =
            std::env::temp_dir().join(format!("luo-search-{}-wal-torn.idx", std::process::id()));
        let wal = wal_path(&path);
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(&wal);
        {
            let store = PersistentSearchIndex::open(&path).unwrap();
            store
                .upsert(doc(
                    "wal-torn",
                    "Luo Search",
                    "recover after interrupted append",
                ))
                .unwrap();
        }
        let valid_length = std::fs::metadata(&wal).unwrap().len();
        {
            let mut file = OpenOptions::new().append(true).open(&wal).unwrap();
            file.write_all(b"LUOWAL").unwrap();
            file.sync_all().unwrap();
        }
        let reopened = PersistentSearchIndex::open(&path).unwrap();
        assert_eq!(reopened.search("interrupted", 5).unwrap()[0].id, "wal-torn");
        assert_eq!(std::fs::metadata(&wal).unwrap().len(), valid_length);
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(&wal);
    }

    #[test]
    fn wal_rejects_complete_record_with_invalid_checksum() {
        let path =
            std::env::temp_dir().join(format!("luo-search-{}-wal-corrupt.idx", std::process::id()));
        let wal = wal_path(&path);
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(&wal);
        {
            let store = PersistentSearchIndex::open(&path).unwrap();
            store
                .upsert(doc("wal-corrupt", "Luo Search", "checksum validation"))
                .unwrap();
        }
        let mut bytes = std::fs::read(&wal).unwrap();
        let last = bytes.len() - 1;
        bytes[last] ^= 0x40;
        std::fs::write(&wal, bytes).unwrap();
        assert!(matches!(
            PersistentSearchIndex::open(&path),
            Err(PersistenceError::ChecksumMismatch)
        ));
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(&wal);
    }

    #[test]
    fn persistent_store_rejects_a_second_writer_until_first_is_dropped() {
        let path =
            std::env::temp_dir().join(format!("luo-search-{}-writer-lock.idx", std::process::id()));
        let lock = PathBuf::from(format!("{}.lock", path.display()));
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(wal_path(&path));
        let _ = std::fs::remove_file(&lock);

        let first = PersistentSearchIndex::open(&path).unwrap();
        assert!(matches!(
            PersistentSearchIndex::open(&path),
            Err(PersistenceError::Io(message)) if message.contains("writer lock")
        ));
        drop(first);

        let second = PersistentSearchIndex::open(&path).unwrap();
        second
            .upsert(doc("locked", "Single writer", "serialized durable index"))
            .unwrap();
        drop(second);
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(wal_path(&path));
        let _ = std::fs::remove_file(&lock);
    }

    #[test]
    fn persistent_store_commits_updates_and_deletions_across_reopen() {
        let path =
            std::env::temp_dir().join(format!("luo-search-{}-store.idx", std::process::id()));
        let _ = std::fs::remove_file(&path);
        {
            let store = PersistentSearchIndex::open(&path).unwrap();
            store
                .upsert(doc("one", "Luo Browser", "independent rendering engine"))
                .unwrap();
            store
                .upsert(doc("two", "Luo Notes", "private documents"))
                .unwrap();
            assert_eq!(store.len().unwrap(), 2);
            assert!(store.remove("two").unwrap());
        }
        let reopened = PersistentSearchIndex::open(&path).unwrap();
        assert_eq!(reopened.len().unwrap(), 1);
        assert_eq!(reopened.search("rendering", 5).unwrap()[0].id, "one");
        assert!(reopened.search("private", 5).unwrap().is_empty());
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn batch_transaction_commits_multiple_changes_with_one_snapshot() {
        let path =
            std::env::temp_dir().join(format!("luo-search-{}-batch.idx", std::process::id()));
        let _ = std::fs::remove_file(&path);
        let store = PersistentSearchIndex::open(&path).unwrap();
        store
            .upsert(doc("old", "Old page", "obsolete content"))
            .unwrap();
        store
            .apply_batch(
                &[
                    doc("new-a", "Luo Browser", "rendering engine"),
                    doc("new-b", "Luo Search", "first party index"),
                ],
                &["old".to_owned()],
            )
            .unwrap();
        assert_eq!(store.len().unwrap(), 2);
        drop(store);
        let reopened = PersistentSearchIndex::open(&path).unwrap();
        assert!(reopened.search("obsolete", 5).unwrap().is_empty());
        assert_eq!(reopened.search("rendering", 5).unwrap()[0].id, "new-a");
        assert_eq!(reopened.search("first party", 5).unwrap()[0].id, "new-b");
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn invalid_batch_keeps_previous_snapshot_and_memory_unchanged() {
        let path = std::env::temp_dir().join(format!(
            "luo-search-{}-invalid-batch.idx",
            std::process::id()
        ));
        let _ = std::fs::remove_file(&path);
        let store = PersistentSearchIndex::open(&path).unwrap();
        store
            .upsert(doc("stable", "Stable page", "known searchable content"))
            .unwrap();
        let invalid = SearchDocument {
            id: "bad".into(),
            url: "http://not-https.test/".into(),
            title: "Invalid".into(),
            snippet: String::new(),
            body: "should not be committed".into(),
        };
        assert!(matches!(
            store.apply_batch(
                &[doc("temporary", "Temporary", "new data"), invalid],
                &["stable".into()]
            ),
            Err(StoreError::Index(IndexError::InvalidUrl))
        ));
        assert_eq!(store.len().unwrap(), 1);
        assert_eq!(store.search("known", 5).unwrap()[0].id, "stable");
        drop(store);
        let reopened = PersistentSearchIndex::open(&path).unwrap();
        assert_eq!(reopened.search("known", 5).unwrap()[0].id, "stable");
        assert!(reopened.search("temporary", 5).unwrap().is_empty());
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn failed_disk_commit_does_not_publish_mutation_in_memory() {
        let root = std::env::temp_dir().join(format!("luo-search-{}-missing", std::process::id()));
        let path = root.join("nested").join("index.idx");
        let _ = std::fs::remove_dir_all(&root);
        std::fs::create_dir_all(path.parent().unwrap()).unwrap();
        std::fs::File::create(wal_path(&path)).unwrap();
        let store = PersistentSearchIndex::open(&path).unwrap();
        // Replace the initialized WAL file with a directory after open. This
        // makes the next append fail while the store retains its writer lock.
        std::fs::remove_file(wal_path(&path)).unwrap();
        std::fs::create_dir(wal_path(&path)).unwrap();

        assert!(matches!(
            store.upsert(doc("one", "Luo Search", "must remain uncommitted")),
            Err(StoreError::Persistence(PersistenceError::Io(_)))
        ));
        assert_eq!(store.len().unwrap(), 0);
        assert!(store.search("uncommitted", 5).unwrap().is_empty());
        drop(store);
        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn snapshot_round_trip_preserves_searchable_documents() {
        let path =
            std::env::temp_dir().join(format!("luo-search-{}-roundtrip.idx", std::process::id()));
        let mut index = SearchIndex::new();
        index
            .upsert(doc("one", "Luo Browser", "independent engine"))
            .unwrap();
        index
            .upsert(doc("two", "Luo Notes", "private writing"))
            .unwrap();
        index.save_to(&path).unwrap();

        let restored = SearchIndex::load_from(&path).unwrap();
        let _ = std::fs::remove_file(&path);
        assert_eq!(restored.len(), 2);
        assert_eq!(restored.search("independent", 10).unwrap()[0].id, "one");
        assert_eq!(restored.search("private", 10).unwrap()[0].id, "two");
    }

    #[test]
    fn snapshot_rejects_corruption_and_trailing_data() {
        let path =
            std::env::temp_dir().join(format!("luo-search-{}-corrupt.idx", std::process::id()));
        let mut index = SearchIndex::new();
        index
            .upsert(doc("one", "Luo Browser", "independent engine"))
            .unwrap();
        index.save_to(&path).unwrap();

        let mut bytes = std::fs::read(&path).unwrap();
        let last = bytes.len() - 1;
        bytes[last] ^= 0x01;
        std::fs::write(&path, &bytes).unwrap();
        assert!(matches!(
            SearchIndex::load_from(&path),
            Err(PersistenceError::ChecksumMismatch)
        ));

        bytes.push(0);
        std::fs::write(&path, &bytes).unwrap();
        assert!(matches!(
            SearchIndex::load_from(&path),
            Err(PersistenceError::InvalidFormat)
        ));
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn query_snippet_centers_on_match_and_preserves_unicode_boundaries() {
        let body = format!(
            "{} القاهرة جميلة وتضم متاحف كثيرة {}",
            "مقدمة ".repeat(70),
            "نهاية ".repeat(70)
        );
        let snippet = query_snippet(&body, &["القاهرة".to_owned()], "fallback");
        assert!(snippet.contains("القاهرة"));
        assert!(snippet.starts_with('…'));
        assert!(snippet.chars().count() <= 222);
    }

    #[test]
    fn search_results_return_query_centered_body_snippets() {
        let mut index = SearchIndex::new();
        let body = format!(
            "{} Cairo has a rich history and remarkable architecture. {}",
            "Background material. ".repeat(40),
            "Additional reading. ".repeat(40)
        );
        let mut document = doc("cairo-page", "Travel guide", &body);
        document.snippet = "Original crawler excerpt".into();
        index.upsert(document).unwrap();

        let hits = index.search("cairo", 5).unwrap();
        assert_eq!(hits.len(), 1);
        assert!(hits[0].snippet.contains("Cairo"));
        assert_ne!(hits[0].snippet, "Original crawler excerpt");
        assert!(hits[0].snippet.starts_with('…'));
    }

    #[test]
    fn title_only_match_keeps_original_crawler_snippet() {
        let mut index = SearchIndex::new();
        let mut document = doc(
            "title-only",
            "Cairo travel guide",
            "The page discusses historic architecture",
        );
        document.snippet = "Original crawler excerpt".into();
        index.upsert(document).unwrap();

        let hits = index.search("cairo", 5).unwrap();
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].snippet, "Original crawler excerpt");
    }

    #[test]
    fn query_snippet_uses_stored_fallback_when_no_body_match_exists() {
        assert_eq!(
            query_snippet(
                "A page about other topics",
                &["missing".to_owned()],
                "Saved excerpt"
            ),
            "Saved excerpt"
        );
    }

    #[test]
    fn exact_title_phrase_ranks_above_partial_term_matches() {
        let mut index = SearchIndex::new();
        index
            .upsert(doc("exact", "Luo browser security", "independent software"))
            .unwrap();
        index
            .upsert(doc(
                "partial",
                "Luo notes",
                "browser extensions and security",
            ))
            .unwrap();
        let results = index.search("luo browser", 10).unwrap();
        assert_eq!(results[0].id, "exact");
    }

    #[test]
    fn full_query_term_coverage_improves_relevance() {
        let mut index = SearchIndex::new();
        index
            .upsert(doc("full", "Research", "alpha beta gamma"))
            .unwrap();
        index
            .upsert(doc("partial", "Research", "alpha gamma"))
            .unwrap();
        let results = index.search("alpha beta", 10).unwrap();
        assert_eq!(results[0].id, "full");
    }

    #[test]
    fn title_match_ranks_above_body_only_match() {
        let mut index = SearchIndex::new();
        index
            .upsert(doc("a", "Luo browser security", "independent software"))
            .unwrap();
        index
            .upsert(doc("b", "General software", "Luo browser security"))
            .unwrap();
        let hits = index.search("LUO browser", 10).unwrap();
        assert_eq!(hits[0].id, "a");
        assert_eq!(hits.len(), 2);
    }

    #[test]
    fn replacing_document_removes_stale_terms() {
        let mut index = SearchIndex::new();
        index
            .upsert(doc("a", "Old orchid", "orchid flower"))
            .unwrap();
        index
            .upsert(doc("a", "New mountain", "mountain trail"))
            .unwrap();
        assert!(index.search("orchid", 10).unwrap().is_empty());
        assert_eq!(index.search("mountain", 10).unwrap()[0].id, "a");
        assert_eq!(index.len(), 1);
    }

    #[test]
    fn rejected_empty_replacement_preserves_existing_document() {
        let mut index = SearchIndex::new();
        index
            .upsert(doc("stable", "Luo Search", "trusted indexed content"))
            .unwrap();

        let mut invalid = doc("stable", "   ", "!!!");
        assert_eq!(
            index.upsert(invalid.clone()),
            Err(IndexError::EmptyDocument)
        );
        assert_eq!(index.len(), 1);
        assert_eq!(index.search("trusted", 10).unwrap()[0].id, "stable");

        invalid.body = "replacement content".into();
        index.upsert(invalid).unwrap();
        assert!(index.search("trusted", 10).unwrap().is_empty());
        assert_eq!(index.search("replacement", 10).unwrap()[0].id, "stable");
    }

    #[test]
    fn rejects_oversized_urls() {
        let mut index = SearchIndex::new();
        let mut invalid = doc("large-url", "title", "body");
        invalid.url = format!("https://example.test/{}", "x".repeat(MAX_URL_CHARS));
        assert_eq!(index.upsert(invalid), Err(IndexError::FieldTooLong));
    }

    #[test]
    fn rejects_non_https_urls_and_oversized_queries() {
        let mut index = SearchIndex::new();
        let mut invalid = doc("a", "title", "body");
        invalid.url = "http://example.test".into();
        assert_eq!(index.upsert(invalid.clone()), Err(IndexError::InvalidUrl));
        invalid.url = "https://".into();
        assert_eq!(index.upsert(invalid.clone()), Err(IndexError::InvalidUrl));
        invalid.url = "https://user:pass@example.test/path".into();
        assert_eq!(index.upsert(invalid), Err(IndexError::InvalidUrl));
        assert_eq!(
            index.search(&"x".repeat(MAX_QUERY_CHARS + 1), 10),
            Err(IndexError::InvalidQuery)
        );
    }

    #[test]
    fn remove_cleans_index_and_empty_query_is_rejected() {
        let mut index = SearchIndex::new();
        index.upsert(doc("a", "Luo", "search engine")).unwrap();
        assert!(index.remove("a"));
        assert!(index.is_empty());
        assert!(index.search("   ", 10).is_err());
    }
}
