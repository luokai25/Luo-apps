# Luo Search index storage

## Current implementation

The `luo_search::SearchIndex` crate can save and restore its indexed documents through
`SearchIndex::save_to` and `SearchIndex::load_from`. The snapshot stores documents only;
postings and BM25 statistics are rebuilt through the normal validated insertion path.

The format is versioned and bounded:

- 8-byte magic: `LUOIDX01`
- 4-byte little-endian format version
- 8-byte little-endian payload length
- 8-byte little-endian FNV-1a checksum of the payload
- Payload: a document count followed by length-prefixed UTF-8 fields

Documents are serialized in ID order so identical index contents produce deterministic
snapshot bytes. Loading validates the total file size, version, payload length, checksum,
UTF-8, field limits, document constraints, duplicate IDs, and trailing bytes before
returning an index.

Saving writes to an exclusively created temporary file in the destination directory, syncs
that file, then renames it over the destination. Stale temporary-name collisions are retried;
`create_new` prevents following a pre-existing symlink. A failed write leaves the old destination
untouched and attempts to remove the temporary file.

`PersistentSearchIndex` owns a mutex-protected in-memory index plus a write-ahead log
(`<snapshot>.wal`). Opening a store acquires an exclusive OS-level lock on `<snapshot>.lock` using
`File::try_lock`; a second store/process for the same snapshot fails closed instead of
interleaving WAL writes or compacting another writer's state. The file handle is held for the
store lifetime. The lock file itself remains on disk and is deliberately never unlinked:
the OS releases the lock when the handle closes or the process exits, including an unclean
crash, so a later process can safely resume without manual stale-lock deletion. If the
snapshot's parent directory does not exist, the lock cannot be created and opening fails
closed until the application provisions that directory. Mutations are validated, encoded as
one transaction, appended to the WAL, and synced before changes are published to readers.
Normal upserts and removals therefore append only the changed records instead of rewriting
the complete index. `apply_batch` writes multiple replacements and removals as one WAL
transaction.

Each WAL record contains an 8-byte magic (`LUOWAL01`), a bounded payload length, an
FNV-1a checksum, and a transaction payload. On open, the snapshot is loaded first and
complete WAL transactions are replayed in order. An incomplete final header or payload is
treated as a torn append and truncated to the last valid record; a complete record with an
invalid magic, malformed payload, or checksum mismatch fails closed.

`PersistentSearchIndex::compact` writes the current state to a new snapshot and then
truncates and syncs the WAL. `compact_if_wal_exceeds` provides threshold-based compaction, and `wal_size_bytes` exposes the current log
size. The crawler coordinator invokes compaction after durable page ingestion when the WAL reaches
32 MiB. Compaction is best-effort maintenance: a failed snapshot rewrite is recorded in coordinator
maintenance diagnostics and does not turn an already committed page into a crawl failure. The WAL
remains authoritative and the hard 512 MiB cap prevents unbounded disk growth. If
the process stops after the snapshot rename but before WAL truncation, replaying the older
ordered transactions is safe: upserts replace by stable ID and removals are idempotent.

## Security and operational boundaries

- The checksum detects accidental corruption; it is **not** a cryptographic signature and
  does not authenticate a snapshot against a malicious writer.
- The caller must place snapshots in a private application-owned directory with suitable
  filesystem permissions. This format does not encrypt indexed page content.
- Do not persist raw user search queries or private browsing history in this index.
- Do not load snapshots supplied by untrusted users or downloaded from arbitrary websites.
- Snapshot loading is bounded to 256 MiB and 100,000 documents; each document is validated
  with the same constraints as a newly indexed document.
- This is a storage primitive plus a first runnable local crawler/query CLI, not a deployed
  public search service. The Android app does not yet use this file format; no production
  public-web crawl has been run or verified.

## Next integration work

1. Add fault-injection tests around snapshot replacement, WAL truncation, and filesystem sync
   failures; verify OS file-lock behavior on Android and desktop.
2. Run the first controlled HTTPS crawl against an origin the operator owns or is authorized
   to crawl, then verify persisted results after restart.
3. Add a Luo-owned query/ingestion API and authenticated administration for index updates
   and deletion.
4. Connect the mobile UI only after a Luo-controlled HTTPS API is deployed and audited.
