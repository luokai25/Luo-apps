# Luo Share — Nearby Transfer Protocol v1

**Status:** Design specification only. No network listener, QR pairing or peer-transfer implementation is enabled by this document.

## 1. Scope and non-goals

Version 1 is a same-local-network transfer between two explicitly consenting Luo devices. It must work without Google Play Services and without a cloud relay. Android Sharesheet remains the fallback for other destinations.

Out of scope for v1: internet rendezvous, cloud relay, anonymous receive, background auto-accept, folder-tree transfer, desktop clients and permanent device trust.

## 2. Security invariants

1. No listener is started until the user opens **Receive** and explicitly chooses to make the device discoverable.
2. Bind the listener to the selected local-network interface; do not expose it as a public service or silently accept traffic from other networks.
3. The session is short-lived and single-use. Expire the invitation after 120 seconds and invalidate it after one successful pairing or cancellation.
4. QR data contains only connection metadata, a random invitation identifier, a cryptographically random one-time secret and the receiver certificate fingerprint. It never contains file names, content, account identifiers or long-lived credentials.
5. Use TLS 1.3 with certificate pinning to the fingerprint in the QR invitation. Do not implement cryptography, key exchange, TLS or certificate validation manually.
6. A connected sender is not trusted merely because it knows the QR secret. Both devices must display the same short authentication string (SAS) derived from the authenticated TLS session and require explicit user confirmation.
7. The receiver approves every transfer request after seeing sender identity, item count, names, declared sizes and total size. No file is written to a user-visible destination before approval.
8. Treat every sender-supplied field as hostile. Enforce message, item, name, path, byte-count, concurrency and time limits before allocation or file creation.
9. Never overwrite an existing destination silently. Stage into Luo-private storage and publish atomically only after integrity verification.
10. No network receive path may bypass Android app lock, user confirmation, storage permissions or foreground-service requirements.

## 3. Invitation format

The QR payload is a versioned UTF-8 JSON envelope with a strict maximum encoded size of 2 KiB:

- `v`: protocol version, initially `1`.
- `sid`: 128-bit random invitation/session identifier, base64url encoded.
- `secret`: 256-bit random one-time pairing secret, base64url encoded.
- `endpoints`: one or more local-network address/port candidates; only addresses belonging to the active selected network are allowed.
- `cert_sha256`: SHA-256 fingerprint of the ephemeral receiver TLS certificate, lowercase hexadecimal.
- `expires_at`: Unix timestamp; receiver remains authoritative for expiry.
- `caps`: bounded protocol capability identifiers, not arbitrary feature names.

Reject unknown required versions, duplicate JSON keys, oversized payloads, malformed base64url, non-local endpoints, expired invitations and invalid fingerprint encodings. Do not follow a URL or hostname supplied by the QR code.

The invitation is a bearer capability and must be shown only while the user is on the Receive screen. Clear it from memory and invalidate it on timeout, app background/lock, cancellation or successful pairing.

## 4. Pairing sequence

1. Receiver opens Receive. The app creates a fresh ephemeral TLS certificate/key pair, invitation ID and secret, then starts a short-lived listener bound to the selected local network.
2. Receiver displays a QR invitation and a human-readable device name. The UI clearly states that nearby devices can request to connect until the invitation expires.
3. Sender scans the QR code and connects only to one of its validated local endpoint candidates.
4. Sender establishes TLS 1.3 and verifies the receiver certificate SHA-256 fingerprint against the QR payload. Any mismatch aborts before application messages are exchanged.
5. Both peers prove possession of the one-time secret over the authenticated channel using a constant-time comparison of a protocol-defined HMAC challenge response. The secret is never sent as plaintext.
6. Both derive the same short authentication string from the TLS exporter/session transcript and invitation ID. Display the SAS on both devices; users must compare and confirm it on both ends.
7. Receiver shows a pending incoming request. Sender shows a waiting state. Either user can cancel; the invitation and session are invalidated on cancellation.
8. Only after both confirmations does the receiver issue a fresh session-scoped authorization for the transfer request.

The exact transcript, exporter label, HMAC input encoding and constant-time comparison implementation must be specified in a reviewed protocol appendix before coding. Prefer a vetted protocol library where possible; do not improvise message authentication or key derivation.

## 5. Transfer request and framing

Use a bounded, versioned binary frame envelope. A frame has a fixed-width length prefix, message type, protocol version, transfer ID and payload. Reject a length before allocating if it exceeds the type-specific limit.

Initial message types:

- `HELLO`: protocol version and bounded capabilities.
- `PAIR_PROOF`: invitation proof material; no raw secret.
- `PAIR_ACCEPT` / `PAIR_REJECT`: explicit receiver decision.
- `TRANSFER_OFFER`: item metadata and aggregate byte count.
- `TRANSFER_ACCEPT` / `TRANSFER_REJECT`: receiver decision and limits.
- `CHUNK`: transfer ID, item index, offset and bounded chunk bytes.
- `ITEM_COMPLETE`: expected byte count and SHA-256 digest.
- `TRANSFER_COMPLETE`: final result after all items verify.
- `CANCEL`: cancellation reason from a bounded enum.
- `ERROR`: bounded machine-readable error code; never echo secrets or local paths.

Use a maximum 64 KiB chunk payload in v1. Stream chunks directly to a staging file; never buffer an entire item in memory. The receiver enforces total transfer limits independently of sender metadata.

## 6. File safety and publication

- Sanitize display names and generate receiver-owned destination names.
- Reject absolute paths, path separators, traversal segments, control characters and duplicate normalized names.
- Never trust MIME type or extension to determine safe handling.
- Apply configurable defaults: 100 items, 2 GiB total transfer, 1 GiB per item, 64 KiB chunk and 2 concurrent transfers. Product settings may lower these limits; increases require tests and review.
- Compute SHA-256 incrementally while writing. Compare the final digest in constant time.
- Flush and close staging output before publication. Use an atomic rename where the storage provider supports it; otherwise copy to a new destination and verify the published result before reporting success.
- If the transfer is cancelled, corrupted, rejected or interrupted, delete only the staging files created by this session.
- Never overwrite existing files. Ask the receiver to choose a new name or cancel.

## 7. Resume policy

Resume is deferred until v1 pairing and transfer correctness are proven. A future resume token must be bound to the authenticated peer identity, transfer ID, item metadata, destination staging record and verified byte offset. Resume must re-authenticate both peers and re-check the staged file; it must not trust an offset supplied only by the sender.

## 8. Abuse controls

- One active invitation per receiver.
- Rate-limit failed pairing proofs and pending requests.
- Cap simultaneous sockets and handshake duration.
- Apply idle timeouts and an absolute session deadline.
- Close sockets and remove temporary credentials on app lock, user cancellation, network change or process shutdown.
- Never log invitation secrets, session keys, raw file contents or private destination paths.
- Keep network receive disabled when app security policy or required foreground execution is unavailable.

## 9. Required tests and release gates

### Unit tests
- QR schema, size bounds, duplicate keys, expiry and malformed fields.
- Endpoint validation against loopback, link-local, private IPv4/IPv6 and active-network constraints.
- Certificate fingerprint mismatch and TLS version downgrade rejection.
- Pairing secret replay, expiry, invalid proof and rate limiting.
- SAS transcript binding and equality across both peers.
- Frame length overflow, unknown message types, malformed CBOR/JSON, truncated frames and oversized metadata.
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
Do not enable Nearby Receive in a production build until the protocol appendix is reviewed, the two-device test matrix passes, network exposure has been audited, and an independent security review has been completed.

## 10. Implementation sequence

1. Implement strict invitation encoding/decoding and local endpoint validation with unit tests.
2. Add an isolated receiver screen that creates and expires invitations but does not yet open a socket.
3. Integrate QR generation/scanning only after the selected library's exact license, maintenance status and Android compatibility are reviewed.
4. Implement TLS 1.3 certificate pinning and a protocol-reviewed pairing handshake.
5. Add explicit dual-device SAS confirmation and incoming-offer approval.
6. Implement bounded streaming, staging, SHA-256 verification and safe publication.
7. Add network interruption tests; only then design resumable transfer.
