# Luo Mail — Product and Security Architecture Contract

**Status:** product architecture approved; implementation and independent security review pending  
**Product:** Luo Apps / Luo Mail  
**Android package:** `com.luo.apps`  
**Minimum Android:** API 26  
**Scope:** private messaging between Luo identities; not public SMTP/IMAP email

## Product definition

Luo Mail is a first-party, private Luo-to-Luo messaging system. A user addresses another Luo identity (a stable cryptographic identity with a human-readable handle), composes a message, and can choose to send immediately or queue it until the recipient becomes reachable.

Luo Mail is not a Gmail/Outlook wrapper. It does not require an externally routable email domain. A Luo handle is a discovery alias only; it is never proof of identity. Identity is verified cryptographically using pinned public-key fingerprints and authenticated device enrollment.

## Product decisions

1. **Luo-to-Luo only for the first release.** External SMTP/IMAP and public email interoperability are out of scope.
2. **Decentralized delivery as the design goal.** No central service should hold plaintext messages or be the authoritative mailbox for every user. Discovery/bootstrap infrastructure may be used, but it must not be able to decrypt content.
3. **Deferred sending.** If the recipient cannot be reached, offer:
   - **Send when active:** keep a locally encrypted, durable pending message in the sender's Outbox and retry automatically when Android grants background execution and a route to the recipient becomes available.
   - **Don't send:** cancel the send attempt and preserve the content as a Draft.
4. **Truthful delivery states.** Use Draft, Waiting for recipient, Connecting, Sending, Delivered, Failed, Expired and Canceled. "Delivered" requires an authenticated recipient-device acknowledgement. Internet connectivity alone is not delivery.
5. **No false instant-delivery promise.** Android may suspend background work; NAT/CGNAT/firewalls can prevent inbound P2P connections; push delivery is best-effort. Without a reachable sender, reachable recipient, or an available encrypted store-and-forward relay, a message cannot be delivered.
6. **Privacy-first notifications.** Notifications contain no message body by default. Users may explicitly opt into previews.
7. **No custom cryptographic primitives.** Luo owns the product protocol, identity model, implementation boundaries and UX, but uses established algorithms and reviewed implementations. Never invent a cipher, key-exchange construction, signature scheme or KDF.

## Identity and trust model

- Each Luo account has a stable random identity ID and one or more enrolled devices.
- Each device has its own cryptographic key material; adding a device requires authenticated approval from an existing device or a separately designed recovery process.
- Human-readable handles resolve to signed, expiring identity records. Handle resolution is not authentication.
- First contact uses a safety-number / key-fingerprint verification flow. Key changes are visible and require explicit user confirmation according to policy.
- Users can revoke a lost device. Revocation propagates through signed identity updates when devices reconnect.
- Recovery must be designed before production: recovery keys or a user-controlled recovery phrase must not silently weaken end-to-end encryption.

## Cryptographic design direction

The target is modern, crypto-agile, end-to-end encryption with a post-quantum migration path. The exact protocol and library versions must be selected through an implementation review before production.

### Required properties

- End-to-end confidentiality: only authorized sender and recipient devices can decrypt message content.
- Authenticated key agreement and sender/device authentication.
- Forward secrecy and post-compromise recovery through regularly refreshed message keys.
- Replay protection, message ordering metadata, unique nonces and authenticated associated data.
- Hybrid classical + post-quantum key establishment, using standardized components such as X25519 and NIST ML-KEM (FIPS 203), combined only through a reviewed, standardized protocol construction.
- Post-quantum-capable identity/signature migration using standardized components such as ML-DSA (FIPS 204), after library and protocol compatibility review.
- AEAD message encryption using a vetted implementation (for example AES-256-GCM or ChaCha20-Poly1305); no homemade encryption mode.
- Explicit key rotation, device revocation, backup/recovery and algorithm-version negotiation.
- Cryptographic agility: every encrypted envelope identifies a protocol version and algorithm suite; downgrade attempts are rejected or require an explicit safe migration.
- Constant-time, memory-safe or otherwise audited cryptographic implementations wherever available.

### Non-negotiable implementation rules

- Do not implement primitives, random-number generators, KDFs, signature verification or hybrid key combiners from scratch.
- Do not claim "quantum-proof", "unbreakable", or "strongest in the world". Post-quantum algorithms reduce specified future risks; they do not protect compromised endpoints, weak recovery, metadata leakage or implementation bugs.
- Android Keystore can protect local wrapping keys, but Android API 26 devices do not natively provide every post-quantum key type. PQ private material may need encrypted-at-rest wrapping under a hardware-backed Keystore key where supported; this must be reviewed for each platform.
- Do not silently fall back from a negotiated hybrid suite to classical-only encryption. Unsupported clients must show a clear compatibility/security state.
- No plaintext message bodies, attachments, private keys, recovery secrets or session tokens in logs, analytics, crash reports or push payloads.
- Independent cryptographic protocol review and implementation penetration testing are release blockers.

## Delivery architecture

### 1. Sender outbox

- Compose and save drafts locally.
- On Send, encrypt the message for the recipient's verified device keys before any network transport.
- Persist the encrypted envelope and retry metadata in an app-private encrypted outbox.
- If the recipient is unavailable, show the two explicit choices: **Send when active** and **Don't send**.
- "Don't send" cancels the send operation and retains the message as a draft.
- "Send when active" schedules bounded background retries using Android WorkManager and opportunistic foreground execution. It must respect battery/network constraints and user cancellation/expiry.
- Pending messages survive process death and device restart, but remain protected by local encryption.

### 2. Discovery and presence

- Resolve the recipient's signed identity and current device endpoints through a decentralized or federated discovery layer.
- Presence records are signed, short-lived leases and expose the minimum metadata needed to establish a connection.
- Presence is an availability hint, not proof of identity or delivery.
- Bootstrap nodes may help peers find one another; they must not receive plaintext or private keys.
- Do not rely on a DHT alone to wake a suspended Android application. A DHT is discovery, not push notification.

### 3. Direct transport

- Prefer authenticated direct device-to-device connections when network topology allows.
- Use authenticated key agreement before exchanging encrypted envelopes.
- Use connection timeouts, bounded retries, replay protection, rate limits and explicit peer authentication.
- NAT traversal may fail on mobile networks and restrictive routers. Never represent a failed direct path as a delivered message.

### 4. Wake-up and store-and-forward policy

- Android background execution is opportunistic, not guaranteed. WorkManager can retry when the OS permits; it cannot guarantee an exact send time.
- Optional platform push (for example, a privacy-preserving wake-up hint) may notify a recipient device that a peer is trying to connect. Push payloads must not contain message content or secrets. Push is a best-effort transport hint, not the mailbox.
- If the product later requires delivery while the sender is offline or while the recipient cannot accept direct connections, introduce opt-in or protocol-governed store-and-forward relays that hold **only end-to-end encrypted envelopes**, with bounded retention, quotas, expiry, deletion receipts and abuse controls. A relay is not a plaintext mailbox.
- A fully decentralized relay network cannot guarantee availability unless enough relay peers are online. A managed relay improves availability but introduces an infrastructure trust/availability dependency. This trade-off must be visible and documented.
- The first implementation must not claim that "recipient has internet" alone guarantees delivery.

### 5. Acknowledgements and status

- Recipient devices authenticate and acknowledge successful envelope receipt.
- Sender marks Delivered only after verifying the acknowledgement.
- Read receipts are separate, optional and user-controlled; receipt of a message is not proof it was read.
- Duplicate transport attempts are idempotent by message ID and recipient-device ID.
- Retry with exponential backoff and jitter; stop on cancellation, expiry, permanent key failure or recipient block.

## Message and attachment format

- Use a versioned, authenticated envelope with opaque message ID, sender identity/device ID, recipient device key ID, creation/expiry metadata, protocol suite, nonce and ciphertext.
- Keep routing metadata minimal; encrypt subject/body and sensitive attachment metadata.
- Attachments are encrypted client-side with per-attachment random keys; the message envelope transports the encrypted attachment key to authorized recipient devices.
- Chunk large attachments, authenticate each chunk and verify the complete object before exposing it.
- Filenames and MIME types are untrusted metadata and must be sanitized.
- Do not place plaintext content in URLs, push messages, relay logs or discovery records.

## Android local security

- Expand the initial Keystore-backed encrypted draft file into a transactional encrypted database/outbox with a Keystore-protected key hierarchy, migrations, concurrency controls and recovery semantics.
- Exclude private mail data and keys from Android cloud backup/device transfer unless an explicit end-to-end encrypted backup format is designed and tested.
- Protect key material with Android Keystore; prefer hardware-backed storage when available and report the actual security level rather than assuming it.
- Handle key invalidation, device migration, app reinstall and recovery without silently deleting ciphertext.
- Support screen-lock/biometric re-authentication as a local access control, not as a substitute for E2EE.
- Minimize notification content and clipboard exposure.

## Threat model and abuse controls

Protect against network eavesdropping, malicious discovery nodes, relay compromise, message tampering/replay, spoofed identities, unauthorized device enrollment, lost devices, duplicate delivery, malicious attachments, spam, denial of service and cross-account data access.

Explicit residual risks:
- A compromised or unlocked endpoint can expose plaintext.
- Recipients can copy, photograph or forward messages after decryption.
- Traffic timing, approximate peer IP addresses and some routing metadata may remain observable.
- Denial of service and network blocking cannot be eliminated by encryption.
- Android OEM power management can delay background work.
- A decentralized system still needs bootstrap/discovery availability and sufficient online peers.

Required controls include device revocation, key transparency/auditable identity changes, contact blocking, invite/rate limits, message/attachment quotas, expiry, abuse reporting, safe attachment handling, replay protection, protocol downgrade prevention, minimal telemetry and security event auditing without content.

## Current implementation status

- Native mailbox shell and local draft UX exist.
- Current drafts use AES-256-GCM with a non-exportable Android Keystore key and atomic ciphertext storage in `noBackupFilesDir`. Legacy SharedPreferences drafts are migrated only after encrypted persistence succeeds. This protects local drafts at rest; it is not the final E2EE protocol or encrypted multi-device outbox.
- Cross-user send is disabled.
- No account identity, key enrollment, E2EE protocol, discovery network, P2P transport, push wake-up or relay is implemented.
- The architecture in this document is a design contract, not a claim of a working secure network.

## Milestones and release gates

### M0 — Architecture and threat model
- Approve identity, key lifecycle, delivery semantics, metadata policy and relay trade-offs.
- Select audited protocol/library versions; document licenses and supported Android APIs.
- Complete a threat model and protocol review.

### M1 — Local secure foundation
- Encrypted local drafts/outbox using Keystore-wrapped keys.
- Identity/device model and key enrollment UX.
- Unit tests for persistence, key invalidation, cancellation and recovery.
- No network sending yet.

### M2 — Secure direct-message alpha
- Implement reviewed E2EE session protocol and versioned encrypted envelopes.
- Device-to-device authenticated transport and signed discovery/presence.
- WorkManager retry queue and truthful delivery states.
- Two accounts on separate physical devices exchange messages with airplane-mode, process-death, duplicate and key-change tests.

### M3 — Reachability and wake-up
- Test NAT traversal across Wi-Fi, carrier networks and restrictive routers.
- Add privacy-preserving best-effort wake-up hints where supported.
- Measure Android Doze/OEM delay behavior. Do not promise instant background delivery.

### M4 — Encrypted relay option (only if needed)
- Specify relay trust boundaries, encrypted retention, expiry, quotas and deletion receipts.
- Test sender-offline and recipient-offline scenarios.
- Decide whether relay participation is decentralized, federated or managed; document availability trade-offs.

### M5 — Security and release readiness
- Independent cryptographic protocol audit and Android implementation penetration test.
- Fuzz parsers/envelopes; test replay, downgrade, malformed ciphertext, revoked keys/devices, corrupted storage, backup/restore and malicious attachments.
- Complete privacy, retention, abuse response, operational and incident-recovery plans.
- No production E2EE or post-quantum security claim before the audit gates pass.

## Acceptance criteria

1. Two independently enrolled Luo identities exchange an encrypted message across separate devices.
2. Network captures, discovery nodes, push providers and relays cannot read message content or attachment plaintext.
3. Recipient device identity and message integrity are cryptographically verified.
4. Sender's pending queue survives process death/reboot and can be canceled or expired.
5. "Delivered" appears only after a valid recipient-device acknowledgement.
6. Direct connection failures and Android background delays are surfaced honestly.
7. Replay, duplicate delivery, key change, device revocation, downgrade and malformed-envelope tests pass.
8. No sensitive message data or key material appears in logs, analytics, crash reports or push payloads.
9. Independent review findings are resolved before production release.


## Device identity implementation milestone

The first implementation uses a per-installation P-256 ECDSA signing key generated inside Android Keystore. The app derives a stable device ID from the SHA-256 digest of the encoded public key and displays the ID plus public-key fingerprint for future out-of-band verification. The private signing key is not exported. The app queries and displays the Android Keystore hardware-backing status rather than assuming the key is hardware protected. A bounded challenge-signing helper and public-key verification helper are present.

This is not yet the full Luo identity system: there is no account-root key, signed discovery record, peer challenge/session protocol, key transparency, multi-device enrollment, recovery, revocation propagation, or message encryption key agreement. The device key must not be described as post-quantum or as an end-to-end encryption implementation. Hardware-backed protection is not assumed until the platform reports and tests confirm it.


## Account trust and multi-device lifecycle

The account-root and device trust lifecycle is specified separately in [Luo Mail Account Trust Protocol](../../docs/LUO_MAIL_ACCOUNT_TRUST_PROTOCOL.md). The product must distinguish account identity from per-installation device identity, require explicit trusted-device approval or user-controlled recovery for enrollment, and make revocation, root rotation, stale state and key changes visible.

This protocol is currently design-only. Do not enable account enrollment, recovery or cross-user sending until the cryptographic profile, recovery format, transparency/checkpoint rules and independent review gates are complete.
