# Luo Share — Wire Message Schema v1

**Status: DESIGN ONLY — NOT IMPLEMENTED OR APPROVED FOR NETWORK USE.**

This document resolves the message and transfer-ID gaps identified in the frame-codec review. It is subordinate to `LUO_SHARE_PROTOCOL_V1.md` and the unapproved pairing appendix. No listener, socket, or receive path may be enabled based on this document alone. Independent security review and interoperability tests remain mandatory.

## 1. Encoding rules

- All integer fields are big-endian. Sequence numbers, sizes, totals and offsets use non-negative signed 64-bit values (0 through 9,223,372,036,854,775,807) so they map exactly to Kotlin/Java `Long` and overflow-checked stream arithmetic. The 32-bit frame length and item index fields are unsigned.
- Reject truncated values, trailing bytes, unknown mandatory message types, invalid UTF-8, duplicate JSON object keys, and non-canonical encodings.
- UTF-8 text is decoded with malformed/unmappable input set to REPORT; never replace invalid bytes silently.
- No message contains a filesystem path, absolute URI, credential, invitation secret, TLS exporter output, or raw private key.
- Every parser validates declared lengths and arithmetic before allocating or reading the corresponding body.
- Message limits are byte limits, not character counts.

## 2. Frame envelope

The current 18-byte codec header is a prototype and is not the v1 wire header. The reviewed v1 candidate header is exactly 34 bytes:

| Offset | Width | Field | Rule |
|---:|---:|---|---|
| 0 | 4 | Magic | ASCII `LUOS` |
| 4 | 1 | Version | `1` |
| 5 | 1 | Message type | Assigned in section 3 |
| 6 | 8 | Sequence | Non-negative signed 64-bit; starts at zero independently in each direction and increases by exactly one; values above Long.MAX_VALUE are invalid |
| 14 | 16 | Transfer ID | All zero for session/pairing messages; non-zero random 128-bit ID for transfer-scoped messages |
| 30 | 4 | Payload length | Unsigned 32-bit; validate against message-specific limit before allocation |
| 34 | N | Payload | Exact declared length; next frame begins immediately afterward |

The sender generates each transfer ID with the platform cryptographically secure random generator. A transfer ID is never reused in a session. The receiver binds the ID to exactly one accepted offer and one authenticated session. Any message carrying an unknown, rejected, completed, or cancelled transfer ID is rejected. Session messages must carry the all-zero transfer ID. Transfer messages must carry a non-zero transfer ID.

Sequence numbers are independent per direction. A duplicate, gap, reorder, or sequence exhaustion closes the session. Sequence validation occurs before message state mutation. There is no sequence wrap.

## 3. Message type registry and payload limits

The values below are provisional assignments for review. Unknown values are fatal in v1; there is no optional-extension range in the initial version.

| Code | Message | Transfer ID | Max payload |
|---:|---|---|---:|
| 1 | HELLO | zero | 256 B |
| 2 | PAIR_HELLO | zero | 64 B |
| 3 | PAIR_CHALLENGE | zero | 64 B |
| 4 | PAIR_PROOF | zero | 32 B |
| 5 | PAIR_RESULT | zero | 1 B |
| 6 | PAIR_CONFIRM | zero | 1 B |
| 7 | TRANSFER_OFFER | non-zero | 16 KiB |
| 8 | TRANSFER_DECISION | non-zero | 1 B |
| 9 | CHUNK | non-zero | 64 KiB |
| 10 | ITEM_COMPLETE | non-zero | 44 B |
| 11 | TRANSFER_COMPLETE | non-zero | 1 B |
| 12 | CANCEL | zero or non-zero | 2 B |
| 13 | ERROR | zero or non-zero | 2 B |

The 64 KiB CHUNK ceiling includes its 12-byte chunk prefix, so file data per CHUNK is at most 65,524 bytes. The implementation may choose a smaller chunk size for memory, latency, or Android execution constraints, but may not exceed the wire limit.

## 4. Payload layouts

### 4.1 HELLO — canonical UTF-8 JSON, max 256 bytes

Exact keys: `v`, `caps`.

- `v`: integer protocol version, exactly 1.
- `caps`: array of at most 8 unique lowercase capability identifiers. Each identifier matches `[a-z0-9][a-z0-9._-]{0,31}`.

The message does not contain a device name or identity assertion. Identity presentation is a separate bounded, user-visible pairing property and must not silently establish account trust.

### 4.2 Pairing messages

- `PAIR_HELLO`: exactly 32 bytes client nonce. The version is already bound by HELLO.
- `PAIR_CHALLENGE`: exactly 32 bytes server nonce.
- `PAIR_PROOF`: exactly 32 bytes HMAC proof, with role and transcript construction defined only by the reviewed pairing appendix.
- `PAIR_RESULT`: exactly one byte: `0` reject/failure, `1` proof accepted. No detailed failure reason is exposed.
- `PAIR_CONFIRM`: exactly one byte: `0` user rejected/mismatch, `1` user confirmed matching SAS.

Pairing message order and cryptographic construction remain subject to independent review. This schema does not approve the current draft handshake.

### 4.3 TRANSFER_OFFER — canonical UTF-8 JSON, max 16 KiB

Exact top-level keys: `v`, `items`, `total_bytes`.

- `v`: integer 1.
- `items`: array containing 1–64 entries.
- `total_bytes`: non-negative signed 64-bit aggregate declared size represented as a canonical decimal string to avoid JSON number precision loss.

Each item has exact keys: `index`, `name`, `size`, `mime`.

- `index`: integer in 0–63, unique and contiguous starting at zero.
- `name`: display name only, 1–180 Unicode code points after normalization; reject path separators, control characters, dot segments, and names that normalize to a duplicate under the receiver's documented normalization policy. The receiver still generates the destination name.
- `size`: non-negative signed 64-bit declared byte count as a canonical decimal string, no greater than Long.MAX_VALUE.
- `mime`: optional advisory media type, max 127 ASCII bytes; never use it as a safety decision.

The receiver recomputes the aggregate using overflow-checked arithmetic and requires exact equality with `total_bytes`. It enforces local free-space and user policy independently. No fixed product-wide file-size ceiling is implied by this schema.

### 4.4 TRANSFER_DECISION

Exactly one byte: `0` reject, `1` accept. Acceptance is scoped to the transfer ID in the frame header and the authenticated peer session. A decision cannot be replayed for another ID or session.

### 4.5 CHUNK

Payload layout:

| Offset | Width | Field |
|---:|---:|---|
| 0 | 4 | Item index, unsigned 32-bit |
| 4 | 8 | Item offset, non-negative signed 64-bit |
| 12 | 1–65,524 | Raw file bytes |

The item index must exist in the accepted offer. Offset must equal the receiver's next expected byte offset for that item. Empty chunks are invalid. The receiver checks offset plus data length for overflow and against the declared item size before writing. Chunks for different items may not interleave in v1; the sender completes one item before beginning the next. This deliberately simplifies state and staging correctness.

### 4.6 ITEM_COMPLETE

Exactly 44 bytes:

- Item index: 4-byte unsigned integer.
- Final item size: 8-byte unsigned integer.
- SHA-256 digest: 32 bytes.

The index and size must match the accepted offer and bytes actually written. Compare digests in constant time. An item cannot complete twice.

### 4.7 TRANSFER_COMPLETE

Exactly one byte, value `1`. It is valid only after every offered item has a verified ITEM_COMPLETE. The receiver then finalizes staging and publishes the accepted items using the atomic/no-overwrite rules in Protocol v1. A successful frame write alone is not evidence that publication succeeded.

### 4.8 CANCEL and ERROR

Exactly two bytes:

- First byte: code.
- Second byte: reserved, must be zero in v1.

CANCEL codes: `1` user cancelled, `2` timeout, `3` network changed.
ERROR codes: `1` malformed message, `2` invalid state, `3` resource limit.

Never include exception strings, local paths, provider URIs, secrets, or peer-supplied text. Close the session after a fatal ERROR. A CANCEL is terminal for the identified transfer; a session-scoped CANCEL with zero transfer ID cancels the entire session.

## 5. State machine and authorization binding

1. TLS 1.3 handshake and certificate pin validation complete.
2. Pairing proof succeeds and both users confirm the same SAS.
3. Receiver issues a fresh in-memory authorization bound to the TLS connection, peer key proof (if supplied), invitation ID, and session ID.
4. Sender sends TRANSFER_OFFER with a fresh non-zero transfer ID.
5. Receiver validates all metadata and explicitly accepts or rejects that exact ID.
6. Only accepted transfer IDs may carry CHUNK, ITEM_COMPLETE, or TRANSFER_COMPLETE.
7. Completion, cancellation, connection close, app lock, or network change revokes the authorization and all active transfer IDs.

The device-key proof from Luo Mail is optional device identity binding only. It does not establish account enrollment, contact trust, or transfer approval. The transfer decision remains a separate receiver action.

## 6. Resource and lifecycle limits

- Maximum one active transfer per session in v1.
- Maximum 64 items per offer.
- Maximum 16 KiB offer metadata.
- Maximum 64 KiB complete CHUNK payload including its 12-byte prefix.
- Maximum 180 Unicode code points per display name; enforce the 16 KiB encoded offer limit as well.
- One bounded frame allocation at a time; never allocate from an unvalidated length.
- Session deadline, idle timeout, pairing-attempt rate limit, and receiver storage policy must be enforced independently of these wire limits.
- No resume, concurrent item streams, compression, symlinks, directory trees, or arbitrary extension messages in v1.

## 7. Required tests before implementation

- Header exact length, all-zero/non-zero transfer ID rules, unknown types and version rejection.
- Per-type payload boundary at max and max+1, before allocation.
- Sequence duplicate/gap/reorder and exhaustion independently in each direction.
- Session messages with non-zero transfer ID and transfer messages with zero ID.
- Offer duplicate keys, malformed UTF-8, invalid decimal strings, duplicate/non-contiguous item indices, Unicode-normalization collisions, aggregate overflow and total mismatch.
- CHUNK wrong transfer ID, wrong item, offset gap/overlap, zero data, arithmetic overflow and declared-size overrun.
- ITEM_COMPLETE duplicate, wrong size, wrong digest and completion before all bytes arrive.
- TRANSFER_COMPLETE before all items verify, repeated completion and replay after cancellation.
- Rejected, completed, cancelled, or prior-session transfer IDs cannot be reused.
- Two-device tests for simultaneous attempts, reconnect, app lock, network switch and low storage.

**Implementation gate:** update the codec and tests only after the schema is independently reviewed. Until then, the current 18-byte codec remains a non-networked prototype and Nearby Receive remains unavailable.
