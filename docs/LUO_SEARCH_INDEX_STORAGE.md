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

Saving writes to a uniquely named temporary file in the destination directory, syncs
that file, then renames it over the destination. A failed write leaves the old destination
untouched and attempts to remove the temporary file.

`PersistentSearchIndex` owns a mutex-protected in-memory snapshot. Its `upsert`, `remove`,
and `apply_batch` operations clone the current index, apply and validate changes on the
candidate, persist the candidate, and only then publish it to readers. A failed validation
or disk write therefore leaves the current in-memory snapshot unchanged. `apply_batch`
supports multiple replacements and removals in one snapshot commit, avoiding a full disk
rewrite for every page in a crawl batch.

## Security and operational boundaries

- The checksum detects accidental corruption; it is **not** a cryptographic signature and
  does not authenticate a snapshot against a malicious writer.
- The caller must place snapshots in a private application-owned directory with suitable
  filesystem permissions. This format does not encrypt indexed page content.
- Do not persist raw user search queries or private browsing history in this index.
- Do not load snapshots supplied by untrusted users or downloaded from arbitrary websites.
- Snapshot loading is bounded to 256 MiB and 100,000 documents; each document is validated
  with the same constraints as a newly indexed document.
- This is a storage primitive, not a deployed search service. The Android app does not yet
  use this file format, and Luo Search does not yet crawl or index the public web.

## Next integration work

1. Add crash-recovery tests around interrupted writes and stale temporary files.
2. Add a Luo-owned ingestion service that validates crawler output and calls `apply_batch`.
3. Add authenticated/authorized administration for index updates and deletion.
4. Connect the mobile UI only after a Luo-controlled HTTPS API is deployed and audited.
