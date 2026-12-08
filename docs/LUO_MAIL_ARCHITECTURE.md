# Luo Mail — Decentralized Delivery and Cryptography Architecture

**Decision record:** 2026-12-08  
**Status:** approved product direction; partial local identity and encrypted-draft implementation; network messaging pending  
**Scope:** Luo-to-Luo private messaging in Luo Apps

## 1. Decision summary

Luo Mail will be designed as an end-to-end encrypted, device-centric messaging system. The sender's device owns the pending outbox. Delivery prefers authenticated direct device-to-device transport. Decentralized/federated discovery and short-lived signed presence help peers find each other. Optional wake-up hints may improve reachability, but neither push nor discovery services receive plaintext.

The user-facing offline choice is:
- **Send when active:** retain an encrypted pending envelope locally and retry automatically when the OS permits and a verified recipient route is reachable.
- **Don't send:** cancel sending and preserve the composition as a draft.

The product must not equate "recipient has internet" with "recipient is reachable." Android background limits, NAT/CGNAT, carrier firewalls and OEM battery management can delay or prevent direct delivery.

## 2. Why this is the selected model

- Keeps message plaintext and primary mailbox state on user devices.
- Avoids requiring a central plaintext mail server or public email domain.
- Gives the sender control over pending messages and cancellation.
- Supports direct delivery when both peers are reachable.
- Leaves room for encrypted store-and-forward relays if availability requirements later demand them.

## 3. Trust boundaries

| Component | May see | Must never see |
|---|---|---|
| Sender device | Sender plaintext, sender keys, recipient public keys | Other users' private keys |
| Recipient device | Decrypted messages addressed to enrolled device | Sender private keys |
| Discovery/bootstrap node | Signed identity records, expiring endpoint/presence hints, limited metadata | Message plaintext, private keys |
| Push provider | Opaque wake-up token/hint and platform token | Message body, subject, attachment key or private key |
| Optional relay | End-to-end encrypted envelope, expiry and routing token | Plaintext, decryption keys |
| Network operator | Network traffic and endpoint metadata | E2EE plaintext |

## 4. Cryptographic protocol direction

Use a reviewed protocol and maintained cryptographic libraries; do not invent primitives or a custom hybrid combiner.

Protocol candidate and current direction:
- Stable OpenMLS 0.9.2 / MLS 1.0 (RFC 9420) is the preferred candidate for a controlled integration spike. It is Rust-based and MIT-licensed, but upstream Android targets are built rather than tested/supported; Luo must provide Android ABI and device integration tests.
- Start with one explicitly selected, registered RFC 9420 ciphersuite. Do not enable experimental or draft post-quantum suites in production.
- Re-evaluate hybrid ML-KEM suites only after the relevant IETF draft is published as a stable standard, code points are registered, and the chosen crypto provider and Android implementation are reviewed.
- Use the protocol's specified AEAD, KDF, signature and ratchet constructions; do not independently combine algorithms or invent a hybrid.
- Require forward secrecy, post-compromise security, replay protection, authenticated device credentials, key rotation and downgrade resistance.

OpenMLS is only a candidate, not an approved production dependency. Its application still needs a reviewed cryptographic provider, crash-safe state storage, Authentication Service, Delivery Service, and Android integration. See [Luo Mail Cryptographic Protocol and Library Evaluation](LUO_MAIL_CRYPTO_LIBRARY_EVALUATION.md) and [Luo Mail MLS Integration Plan](LUO_MAIL_MLS_INTEGRATION_PLAN.md).

No "unbreakable", "quantum-proof" or "strongest on Earth" claim is permitted. Endpoint compromise, metadata leakage, weak recovery and implementation flaws remain risks.

Android Keystore protects local wrapping keys. API 26 devices do not natively expose every post-quantum key type, so any stored PQ private material requires a reviewed encrypted-at-rest strategy and compatibility testing.

## 5. Delivery lifecycle

`Draft → Encrypt → OutboxPending → Discovering → Connecting → Sending → Delivered`

Alternate terminal/paused states: `Canceled`, `Expired`, `Failed`, `WaitingForNetwork`, `WaitingForRecipient`.

- The encrypted envelope and retry state are durably stored in the sender's app-private encrypted outbox.
- WorkManager schedules bounded retries; foreground use can attempt immediately.
- Recipient presence is a short-lived signed hint, not proof of identity.
- Direct transport authenticates the peer and verifies the envelope.
- Recipient returns an authenticated acknowledgement; only then may sender show Delivered.
- Retry uses exponential backoff with jitter and idempotent message/device IDs.
- User cancellation and expiry are enforced before another attempt.

## 6. Availability truth table

| Sender can run | Recipient reachable | Relay available | Expected result |
|---|---|---|---|
| Yes | Yes | Not needed | Direct delivery can proceed |
| Yes | No | No | Remain queued; retry later |
| No | Yes | No | No delivery; sender cannot initiate |
| Yes/No | No direct route | Yes, if relay is deployed | Relay may hold ciphertext until recipient fetches |
| Recipient app suspended | Unknown | Wake hint may help | Best effort only; no instant guarantee |

A DHT or peer directory does not wake a suspended process. Android WorkManager is deferred background work, not a real-time push guarantee. If the product requires reliable delivery while the sender is offline, an encrypted store-and-forward relay or another always-online participant is necessary.

## 7. Privacy and abuse requirements

- Encrypt subject, body, attachment contents and sensitive metadata client-side.
- Minimize routing metadata and retention.
- Push payloads contain only opaque wake-up hints; no message content.
- Relay ciphertext has strict TTL, quotas and deletion receipts.
- Contact blocking, rate limits, invite controls, attachment limits and abuse reporting.
- Device enrollment and revocation are authenticated and auditable.
- Logs and crash reports never contain message content, private keys, tokens or recovery secrets.

## 8. Implementation order

1. Replace SharedPreferences JSON drafts with encrypted local persistence.
2. Define Luo identity and enrolled devices; implement signed identity records, freshness challenges, verified fingerprints, key-change and recovery UX.
3. Complete the OpenMLS integration spike, Android ABI/device tests, provider and storage review; then obtain approval for the exact RFC 9420 ciphersuite.
4. Implement the versioned MLS envelope, secure outbox and delivery-state machine; re-evaluate standardized post-quantum MLS suites separately when available.
5. Implement signed discovery/presence and authenticated direct transport.
6. Add WorkManager retry and best-effort wake-up integration.
7. Evaluate encrypted relay only after real-world connectivity testing.
8. Complete independent cryptographic review and penetration testing.

## 9. Explicit non-goals

- Public SMTP/IMAP or arbitrary external email delivery.
- A central plaintext mailbox server.
- Custom cryptographic algorithms.
- Guaranteed instant delivery solely because a device is connected to the internet.
- Claims of unbreakable or universally strongest encryption.

## 10. First identity implementation milestone

The app now has a device-local identity primitive:
- P-256 ECDSA signing key generated and retained by Android Keystore.
- Device ID is `luo1:` plus the SHA-256 digest of the encoded public key.
- The app displays the derived device ID and formatted public-key fingerprint in the Luo Mail details panel, plus the reported Android Keystore hardware-backing status.
- A bounded SHA256withECDSA challenge signer and verification helper are available for the later authenticated identity protocol.

Security boundaries:
- This is a device signing identity, not a Luo account root identity.
- It does not provide encryption, key agreement, E2EE, post-quantum security, device enrollment, recovery or revocation.
- Android Keystore hardware-backed status is not assumed; it must be queried and tested before making a hardware security claim.

## 11. Signed device identity record — first format

A version-1 local record format binds:
- Protocol version and a domain separator.
- Device ID derived from SHA-256 of the DER-encoded public key.
- Base64-encoded public key.
- Issue and expiry timestamps.
- ECDSA signature over deterministic, length-prefixed binary canonical bytes.

The verifier enforces the version, ID shape and public-key-derived ID, bounded key/signature sizes, the protocol's P-256 curve profile, signature validity, a maximum seven-day lifetime, expiry, and a five-minute future-clock tolerance. It rejects otherwise-valid EC signatures made with a different curve rather than silently widening the v1 profile. Time comparisons are written to avoid integer overflow.

**This is not yet a trust protocol.** Anyone can create a self-signed keypair and a mathematically valid record. A receiving device must compare a fingerprint through an authenticated out-of-band channel or validate an account-root-signed enrollment statement before trusting it.

## 12. Fresh device-possession challenge

A challenge/response helper creates a fresh 256-bit random nonce and a random 128-bit challenge identifier. The signed response binds a domain separator, challenge ID, nonce, requester identity ID, expected responder identity ID, and issue/expiry timestamps. Challenge ID and nonce encodings are decoded, length-checked, and required to round-trip to one canonical unpadded URL-safe Base64 representation before use; this prevents alternate textual encodings from creating distinct replay-ledger keys for the same random bytes.

The challenge lifetime is capped at two minutes with a 30-second future-clock tolerance. The responder checks that the challenge targets its own device identity before signing. Verification checks the response challenge ID and responder ID, validates the signed device identity record, and verifies the response signature with the public key from that record.

### 12.1 One-time replay ledger

A device-local replay ledger now stores successfully verified challenge IDs with their expiry times. The ledger:
- Is encrypted with AES-256-GCM using a non-exportable Android Keystore key.
- Uses authenticated additional data and an atomic file replacement.
- Removes expired entries, has a strict entry/file-size limit, and never evicts a live entry to make room.
- Serializes consumption and rejects a challenge ID already recorded.
- Fails closed if the ledger is corrupt, the key is invalidated, or storage fails.

The `verifyAndConsume` entry point verifies the signed identity record and response before recording the challenge ID. Concurrent duplicate responses cannot both consume the same ID. The caller must treat a false result as unverified and must not bypass the replay ledger. Because this ledger is local app storage, it is not a hardware monotonic counter: a fully compromised/rooted device able to roll back or delete app-private state may defeat local replay history. Network protocol security must also enforce short challenge expiry, session binding and server/peer-side replay controls; the local ledger is defense in depth, not a global anti-rollback guarantee.

**Remaining protocol limits:** this is still a local primitive, not a network handshake. The requester identity must be authenticated independently, the exchange must be bound to an authenticated session, and the peer fingerprint must already be trusted or enrolled. No account root, enrollment/revocation flow, peer trust UI, E2EE message protocol, or transport is implemented yet.


## 13. Account root, enrollment, recovery and revocation design

A separate protocol specification now defines the account-root trust model, mutually authenticated device enrollment with transcript/session binding and out-of-band short-authentication-string confirmation, root-signed device enrollment, trusted-device approval, recovery authority, device revocation, root rotation, transparency/checkpoint requirements and trust UI states.

Design boundary: this is a specification only. No account-root keypair, portable recovery key, enrollment certificate, revocation state or transparency service has been implemented. The device-local P-256 identity and challenge helpers remain primitives and must not be treated as account authentication.

See [Luo Mail Account Trust Protocol](LUO_MAIL_ACCOUNT_TRUST_PROTOCOL.md). Cryptographic library/profile selection and independent review remain blockers before implementation.


## Account identifier primitive

Added `LuoAccountIdentity` for deterministic, versioned derivation of the immutable account ID from caller-supplied canonical **genesis account-root** public-key bytes, plus strict format validation and a human-comparison fingerprint. This ID is anchored to the first root and must remain unchanged across later root rotations; the helper must not be called with a rotated active-root key to create a replacement ID. It does not generate or store a root key and does not authenticate or establish trust in an account. Root key lifecycle remains blocked on the reviewed protocol profile.

## Device identity and challenge verification hardening

The signed device identity record now uses the standard JVM Base64 codec and rejects non-canonical encoded public keys/signatures by decode-and-re-encode comparison. This keeps the verification logic testable without Android Base64 stubs and gives the wire representation one accepted spelling.

JVM tests now generate a temporary P-256 keypair, sign a device identity record and a device-possession challenge response, then verify valid signatures and reject altered identity IDs, signed fields, challenge fields, signatures and alternate Base64 padding. These tests exercise cryptographic verification primitives only; they do not establish account trust or implement a network handshake.