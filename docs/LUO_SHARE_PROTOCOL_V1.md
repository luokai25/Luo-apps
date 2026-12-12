# Luo Share — Nearby Transfer Protocol v1

**Status:** Design specification only. No network listener, QR pairing or peer-transfer implementation is enabled by this document.

## 1. Scope and non-goals

Version 1 is a same-local-network transfer between two explicitly consenting Luo devices. It works without Google Play Services, cloud services or a file relay. Android Sharesheet remains a compatibility fallback.

Out of scope for v1: internet rendezvous, anonymous receive, background auto-accept, folder-tree transfer, desktop clients and permanent device trust. Future internet transport is direct P2P only; a relay is not an approved fallback.

## 2. Security invariants

1. No listener starts until the user opens Receive and explicitly chooses to make the device discoverable.
2. Bind the listener to the selected local-network interface; do not expose it as a public service or silently accept traffic from other networks.
3. The session is short-lived and single-use. Expire the invitation after 120 seconds and invalidate it after one successful pairing or cancellation.
4. QR data contains only connection metadata, a random invitation identifier, a cryptographically random one-time secret and the receiver certificate fingerprint. It never contains file names, content, account identifiers or long-lived credentials.
5. Use TLS 1.3 with certificate pinning to the fingerprint in the QR invitation. Do not implement cryptography, key exchange, TLS or certificate validation manually.
6. A connected sender is not trusted merely because it knows the QR secret. Both devices display the same short authentication string (SAS) derived from the authenticated TLS session and require explicit user confirmation.
7. The receiver approves every transfer request after seeing sender identity, item count, names, declared sizes and total size. No file is written to a user-visible destination before approval.
8. Treat every sender-supplied field as hostile. Enforce message, item, name, path, byte-count, concurrency and time limits before allocation or file creation.
9. Never overwrite an existing destination silently. Stage into Luo-private storage and publish atomically only after integrity verification.
10. No network receive path may bypass Android app lock, user confirmation, storage permissions or foreground-service requirements.
11. Luo Mail and Luo Share use the same device identity key, but peer trust still requires a fresh session proof. A device key alone does not authorize an account or transfer.

## 3. Invitation format

The QR payload is a versioned UTF-8 JSON envelope with a strict maximum encoded size of 2 KiB. Each endpoint is a numeric address/port pair. For this local protocol, endpoints must be RFC 1918 private IPv4 or IPv6 Unique Local Addresses (ULA), verified against the active Android Network. IPv4 link-local (169.254/16) and IPv6 link-local addresses are excluded; IPv6 link-local remains unsupported until the invitation format can safely encode and validate an interface scope identifier:

- `v`: protocol version, initially 1.
- `sid`: 128-bit random invitation/session identifier, base64url encoded.
- `secret`: 256-bit random one-time pairing secret, base64url encoded.
- `endpoints`: one or more local-network address/port candidates belonging to the active selected network.
- `cert_sha256`: SHA-256 fingerprint of the ephemeral receiver TLS certificate, lowercase hexadecimal.
- `expires_at`: Unix timestamp; receiver remains authoritative for expiry.
- `caps`: bounded protocol capability identifiers, not arbitrary feature names.

Reject unknown required versions, duplicate JSON keys, duplicate endpoints after binary-address normalization, oversized payloads, malformed base64url, non-local endpoints, expired invitations and invalid fingerprint encodings. Do not follow a URL or hostname supplied by the QR code.

The invitation is a bearer capability and must be shown only while the user is on the Receive screen. Clear it from memory and invalidate it on timeout, app background/lock, cancellation or successful pairing.

## 4. Pairing sequence

1. Receiver opens Receive. The app creates a fresh ephemeral TLS certificate/key pair, invitation ID and secret, then starts a short-lived listener bound to the selected local network.
2. Receiver displays a QR invitation and a human-readable device name.
3. Sender scans the QR code and connects only to validated endpoint candidates.
4. Sender establishes TLS 1.3 and verifies the receiver certificate SHA-256 fingerprint against the QR payload. Any mismatch aborts before application messages are exchanged.
5. Both peers prove possession of the one-time secret over the authenticated channel using a reviewed, protocol-defined HMAC challenge response. The secret is never sent as plaintext.
6. Both derive the same short authentication string from the TLS exporter/session transcript and invitation ID. Users compare and confirm the SAS on both ends.
7. Receiver shows a pending incoming request. Either user can cancel; cancellation invalidates the invitation and session.
8. Only after both confirmations does the receiver issue a fresh session-scoped transfer authorization.

The exact transcript, exporter label, HMAC encoding and proof flow remain in [Pairing Handshake Appendix (Draft)](LUO_SHARE_PAIRING_HANDSHAKE_DRAFT.md). It is explicitly not approved for implementation. The Conscrypt TLS 1.3 exporter behavior must pass the conformance gate and the protocol must receive independent security review before any listener or pairing is enabled. Do not improvise cryptography.

## 5. Transfer request and framing

Use a bounded, versioned binary frame envelope with fixed-width length prefix, message type, protocol version, transfer ID and payload. Reject lengths before allocation if they exceed the type-specific limit.

Initial message types:
- `HELLO`: protocol version and bounded capabilities.
- `PAIR_PROOF`: invitation proof material; no raw secret.
- `PAIR_ACCEPT` / `PAIR_REJECT`: explicit receiver decision.
- `TRANSFER_OFFER`: item metadata and aggregate byte count.
- `TRANSFER_ACCEPT` / `TRANSFER_REJECT`: receiver decision and limits.
- `CHUNK`: transfer ID, item index, offset and bounded chunk bytes.
- `ITEM_COMPLETE`: expected byte count and SHA-256 digest.
- `TRANSFER_COMPLETE`: final result after all items verify.
- `CANCEL`: bounded cancellation reason.
- `ERROR`: bounded machine-readable error code; never echo secrets or local paths.

Use a maximum 64 KiB chunk payload in v1. Stream chunks directly to staging; never buffer an entire item in memory. The receiver validates declared sizes and aggregate arithmetic independently.

The app now contains a bounded frame-codec primitive (`LuoShareFrameCodec`) with a fixed 18-byte header, magic/version/type validation, non-negative sequence numbers, a 64 KiB payload ceiling and exact-length reads. Its unit tests cover round trips, malformed headers/types, oversized declared lengths and truncated input. This is only a serialization primitive: it does not open a socket, authenticate a peer, encrypt traffic, enforce transfer ordering across a session or publish received files. The codec still applies one global payload ceiling; stricter per-message-type payload limits must be defined alongside the finalized message schemas before network integration. A separate `SequenceGuard` primitive now enforces a configured initial sequence (zero by default), exact contiguous progression, duplicate/gap rejection and exhaustion without integer wrap. It is not yet wired into a live session because no network session exists. The protocol message mapping must be finalized during the reviewed handshake/transport integration. The codec's current internal type names (`SESSION_METADATA`, `FILE_METADATA`, `FILE_CHUNK`, `FILE_COMPLETE`, `TRANSFER_COMPLETE`, `CANCEL`, `ACKNOWLEDGEMENT`) are provisional primitive labels, not the wire-level message set listed above; they do not yet implement `HELLO`, `PAIR_PROOF`, transfer authorization, `TRANSFER_OFFER`, `ITEM_COMPLETE` or `ERROR`. The current 18-byte codec header also has no transfer-ID field. Do not treat these enums or header as a finalized protocol implementation; define and test the exact payload schemas, transfer-ID binding and per-type limits before any network session uses this codec.

The proposed per-message payload layouts, transfer-ID header binding, type-specific byte ceilings, and state-machine authorization rules are specified in [Wire Message Schema v1](LUO_SHARE_MESSAGE_SCHEMA_V1.md). That document is design-only and does not change the current prototype codec or authorize network integration. Its 34-byte header proposal intentionally supersedes the current 18-byte prototype only after independent review and implementation tests.

## 6. File safety and publication

- Sanitize display names and generate receiver-owned destination names.
- Reject absolute paths, path separators, traversal segments, control characters and duplicate normalized names.
- Never trust MIME type or extension to determine safe handling.
- Do not impose a fixed product-level byte ceiling on local transfers. Use non-negative 64-bit sizes and offsets with overflow-checked arithmetic. Actual size is bounded by source/provider availability, receiver storage, filesystem/provider limits, Android execution constraints and user-selected policy.
- Compute SHA-256 incrementally while writing and compare the final digest in constant time.
- Flush and close staging output before publication. Use atomic rename where supported; otherwise publish to a new destination and verify before reporting success.
- On cancellation, corruption, rejection or interruption, delete only staging files created by this session.
- Never overwrite existing files silently.

## 7. Large-file policy

Local transfers have no arbitrary fixed file-size cap. Streaming remains bounded to one 64 KiB chunk plus small metadata. Unknown source sizes are permitted; the receiver tracks actual bytes and applies storage/provider policy while streaming. Provider failures must stop safely without leaving a partial user-visible file.

No cloud relay or object storage is used for file payloads. Direct internet P2P, if added later, has no relay fallback. If network policy prevents a direct route, Luo Share reports that direct connectivity is unavailable.

## 8. Resume policy

Resume is deferred until v1 pairing and transfer correctness are proven. A future resume token must bind the authenticated peer identity, transfer ID, item metadata, destination staging record and verified byte offset. Resume re-authenticates both peers and re-checks the staged file.

## 9. Abuse controls

- One active invitation per receiver.
- Rate-limit failed pairing proofs and pending requests.
- Cap simultaneous sockets and handshake duration.
- Apply idle timeouts and an absolute session deadline.
- Close sockets and remove temporary credentials on app lock, user cancellation, network change or process shutdown.
- Never log invitation secrets, session keys, raw file contents or private destination paths.
- Keep network receive disabled when app security policy or required foreground execution is unavailable.

## 10. Required tests and release gates

### Unit tests
- QR schema, size bounds, duplicate keys, expiry and malformed fields.
- Endpoint validation against loopback, link-local, private IPv4/IPv6 and active-network constraints.
- Certificate fingerprint mismatch and TLS version downgrade rejection.
- Pairing secret replay, expiry, invalid proof and rate limiting.
- SAS transcript binding and equality across both peers.
- Frame length overflow, unknown message types, malformed frames and oversized metadata.
- Path traversal, Unicode normalization collisions, duplicate names and overwrite attempts.
- Chunk ordering, offset mismatch, truncated streams and SHA-256 mismatch.
- Cancellation cleanup and storage-provider failure.

### Two-device integration tests
- Successful pairing with matching SAS.
- Wrong QR secret, wrong certificate fingerprint and mismatched SAS.
- Receiver rejection and cancellation at every transfer phase.
- Wi-Fi/network change, disconnect, low storage and process death.
- Large multi-file transfer without whole-file memory buffering.
- Repeated invitation use and replayed transfer IDs.
- API 26–35 permission, app-lock and background-execution behavior.

### Release gates

Do not enable Nearby Receive in a production build until the pairing appendix is reviewed, two-device tests pass, network exposure is audited and an independent security review is completed.

## 11. Implementation sequence

1. Implement strict invitation encoding/decoding and local endpoint validation with unit tests.
2. Add an isolated receiver screen that creates and expires invitations but does not yet open a socket.
3. Review QR library license, maintenance status and Android compatibility.
4. Implement TLS 1.3 certificate pinning and a protocol-reviewed pairing handshake.
5. Add explicit dual-device SAS confirmation and incoming-offer approval.
6. Implement bounded streaming, staging, SHA-256 verification and safe publication.
7. Add network interruption tests; only then design verified resume.
