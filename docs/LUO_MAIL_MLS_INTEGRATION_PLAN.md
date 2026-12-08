# Luo Mail — MLS Integration Plan

**Status:** isolated OpenMLS Android integration probe passes on API 35 emulator (CI #454); no MLS runtime code is connected to Luo Mail
**Date:** 2026-12-09
**Prerequisite:** read LUO_MAIL_CRYPTO_LIBRARY_EVALUATION.md, LUO_MAIL_ACCOUNT_TRUST_PROTOCOL.md and LUO_MAIL_MLS_CREDENTIAL_IDENTITY_PROFILE.md

## 1. Initial integration target

Run a controlled two-client integration spike with stable OpenMLS 0.9.2 and one registered RFC 9420 ciphersuite:

MLS_128_DHKEMP256_AES128GCM_SHA256_P256

Why this suite is the first candidate:
- It is a registered RFC 9420 ciphersuite, not a draft PQ suite.
- OpenMLS documents support in its RustCrypto provider.
- It uses P-256 signatures, matching the curve family of Luo's existing Android Keystore device signing identity.
- It provides a 128-bit security-level baseline; it is not post-quantum secure.

The suite is only a spike target. Final selection still depends on Android performance, provider/dependency review, native ABI support and independent implementation review.

## 2. Signing-key integration — explicit design fork

OpenMLS expects a Signer implementation for MLS signatures. The existing Luo device identity uses a non-exportable Android Keystore P-256 key. Do not export its private key into Rust or Kotlin storage.

Evaluate two implementation paths:

### Path A — Android Keystore-backed MLS signer

Implement a narrowly scoped Rust Signer adapter that calls a registered JNI callback to sign the exact MLS transcript using Android Keystore's SHA256withECDSA operation.

Requirements:
- The callback can only sign under the fixed MLS P-256 signature profile and must not accept caller-selected algorithms.
- Return the DER-encoded ECDSA signature in the encoding expected by OpenMLS.
- The public key advertised in the MLS credential must be the matching P-256 SEC1 uncompressed point derived from the Keystore public key.
- Verify key correspondence with deterministic test vectors and real Android KeyStore integration tests on API 26, current Android, and hardware/software-backed implementations.
- Handle JNI exceptions, thread attachment, cancellation and key invalidation without panic or fallback to a different key.
- Never call back into UI code from cryptographic signing operations.

### Path B — separate MLS signing key protected at rest

If Path A is not reliable across Android API 26–35, generate a dedicated MLS P-256 signing key in the selected reviewed provider, then persist its private material only inside an authenticated encrypted storage envelope wrapped by a non-exportable Android Keystore key.

The existing Keystore device identity remains the device root identity. The account-root enrollment certificate must bind the MLS credential public key to the device ID and account ID. This path is simpler to integrate but does not keep the MLS signing key inside secure hardware; document that distinction clearly.

Do not silently mix the two paths or rotate keys without a signed account-state transition.

### 2.1 Exact OpenMLS signer boundary (pinned API review)

The pinned `openmls_traits 0.6.0` signer contract is deliberately narrow:

- `Signer::sign(payload)` returns signature bytes or a `SignerError`.
- `Signer::signature_scheme()` declares the fixed signature scheme.
- The signer is supplied to OpenMLS operations; it is separate from the `OpenMlsCrypto` provider.

This means the first integration should **not** replace or fork the full RustCrypto provider. Keep OpenMLS's reviewed hash, AEAD, HPKE and signature-verification implementation intact, and prototype only a narrowly scoped `Signer` adapter for the enrolled Android Keystore key. The adapter must hard-code `ECDSA_SECP256R1_SHA256`; it must not accept an algorithm from callers. Any JNI bridge should expose only the operation “sign these exact bytes with this registered alias”, enforce payload and result bounds, and convert Java/Keystore failures into a signing error without fallback.

The pinned RustCrypto provider's P-256 verifier parses the public key as an SEC1 encoded point and parses the signature as ASN.1 DER ECDSA before verification. Its P-256 signing path also emits DER. This matches the representation observed from Android `SHA256withECDSA` in the current instrumentation test, but source-level format agreement is **not yet an end-to-end interoperability pass**.

**Android-to-provider interoperability probe (implemented in the isolated test app; CI #454 passed):**

The probe now exercises the actual OpenMLS KeyPackage builder with a Keystore-backed signer callback. Rust constructs a `BoundedKeystoreSigner` whose backend synchronously calls the supplied Java callback, `LuoMailKeystoreSigner.signForMls(byte[])`. The Java callback retrieves one pre-registered Android Keystore alias and performs only `SHA256withECDSA`; no algorithm or alias is selected by Rust, and private-key bytes never cross JNI. The public key supplied to the MLS `CredentialWithKey` is the matching 65-byte SEC1 uncompressed P-256 point from that Keystore key. The instrumentation test asserts that the OpenMLS KeyPackage build succeeds, that the callback was actually invoked, and that the captured MLS transcript signature verifies against the same Keystore public key. The Rust signer now independently verifies every callback signature against the exact public key embedded in `CredentialWithKey`, before returning it to OpenMLS. A negative test deliberately supplies a different credential public key and expects KeyPackage construction to fail. A second negative test supplies a missing Keystore alias and expects failure without a software-key fallback.

This is an isolated integration probe, not production Luo Mail code. The JNI bridge currently uses narrowly scoped raw JNI function-table calls rather than a maintained JNI wrapper. It bounds inputs and outputs, deletes local references, clears Java exceptions and maps callback failures to a signing error without fallback. This low-level bridge must be replaced or independently reviewed before production use; it must never be copied into the application as-is. The test passed in CI #454 on an Android 15 / API 35 x86_64 emulator, including the real KeyPackage callback path and negative mismatched-key / missing-alias cases. API 26 coverage, physical-device testing, and hardware/software-backed coverage remain outstanding before Path A is accepted.

The earlier standalone signature-interoperability test remains useful as a lower-level check, but it is no longer the sole proof: the KeyPackage test exercises the real OpenMLS signing call path rather than passing a Java-created signature into a Rust adapter.

Pinned API references:
- `openmls_traits 0.6.0` Signer contract: https://docs.rs/openmls_traits/0.6.0/openmls_traits/signatures/trait.Signer.html
- `openmls_rust_crypto 0.6.0` provider implementation: https://docs.rs/openmls_rust_crypto/0.6.0/src/openmls_rust_crypto/provider.rs.html

### 2.2 Credential-bound signer and Android callback probe

The isolated probe crate contains a bounded adapter implementing the pinned OpenMLS `Signer` trait and a second credential-binding wrapper. The adapter fixes `ECDSA_SECP256R1_SHA256`, rejects empty or oversized inputs, bounds DER output, maps backend failures to `SignerError`, and has no software-key fallback. The credential-binding wrapper verifies every returned signature against the exact credential public key using the pinned OpenMLS RustCrypto verifier. Host tests cover matching and mismatched keypairs, malformed output, input bounds and backend failure.

The isolated Android test app now supplies a synchronous JNI callback backed by one registered, non-exportable Android Keystore alias. The real OpenMLS KeyPackage builder calls that callback. Android instrumentation verifies the signature against the Keystore public key and tests missing-alias and mismatched-credential-key failures. This is a successful API 35 emulator integration probe, **not production Luo Mail integration**. The callback still uses narrowly scoped raw JNI function-table calls; replace them with a maintained JNI wrapper or obtain an independent, documented review before production. API 26 and physical-device testing remain outstanding. Do not package this isolated probe crate into the app.

## 3. MLS identity and Authentication Service

The MLS BasicCredential is not, by itself, proof that a device belongs to a Luo account.

The application Authentication Service and each receiving client must:
1. Parse a versioned canonical credential identity containing immutable account ID and device ID.
2. Verify the account genesis anchor and current root-transition chain.
3. Verify the root-signed enrollment certificate binds that exact MLS signature public key to the device ID and account ID.
4. Check the latest signed account-state checkpoint and reject revoked, stale or conflicting device state.
5. Reject duplicate or ambiguous identity encodings.
6. Bind authorization decisions to the MLS group context and conversation identity.

A directory or Delivery Service may relay KeyPackages, Welcome messages and MLS messages, but it cannot invent or authorize a credential. A successful MLS signature proves control of the MLS signing key; the Luo enrollment chain establishes account/device authorization.

## 4. Conversation and multi-device model

- A direct conversation is represented as an MLS group with authenticated client leaves.
- A leaf represents one enrolled device, not an abstract account.
- A two-account conversation with multiple devices therefore has multiple leaves per account.
- Each user's additional device is enrolled through Luo's root-authorized device enrollment flow and added through an authorized MLS group operation.
- Device revocation must create an MLS membership change that removes all affected device leaves. Offline peers learn this only after receiving the new authenticated state.
- Group membership changes, commits and Welcome messages are persisted and delivered as protocol messages; the application must not update local UI membership optimistically before the relevant commit is accepted and merged.
- Message synchronization across a user's own devices is an explicit protocol requirement. Do not assume that one device's local inbox automatically appears on another device.

## 5. Delivery Service and offline behavior

The Delivery Service is an untrusted transport and store-and-forward component.

It may store:
- Opaque serialized MLS messages and Welcome/commit material.
- Randomized routing identifiers.
- Bounded expiry, size and delivery-state metadata.

It must not receive:
- Message plaintext, subject, attachment plaintext or content keys.
- MLS epoch secrets, private keys, recovery secrets or decrypted account credentials.

Delivery contract:
- If recipient is online/reachable, attempt immediate delivery.
- If recipient is offline, retain the encrypted envelope within a bounded TTL/size/quota policy and send a minimal wake-up hint where possible.
- Recipient fetches and processes the ciphertext after reconnecting.
- A network connection or push receipt is not proof of message delivery; only an authenticated recipient acknowledgement advances the sender's UI to Delivered.
- If sender is offline before creating/sending the message, the sender device cannot initiate it. The sender's local outbox resumes when the sender can run.

## 6. Transactional storage — a release blocker

MLS ratchets are stateful. The application must never treat a failed or unacknowledged send as permission to encrypt the same logical message again with a consumed message key.

The storage design must support atomic transactions across:
- MLS group state and secret-tree ratchet updates.
- The serialized outbound ciphertext and stable message ID.
- Pending commit / Welcome / proposal records.
- Inbound ciphertext deduplication and processed-message records.
- Delivery acknowledgements and retry state.

Required send transaction:
1. Create the MLS ciphertext using the current group state.
2. Persist the advanced MLS state and exact ciphertext bytes plus message ID in one durable transaction.
3. Only after transaction commit, attempt network delivery.
4. On timeout/retry, resend the exact same stored ciphertext bytes and message ID; do not call MLS encryption again for the same logical message.
5. Delete or mark delivered only after authenticated acknowledgement and retention policy.

Required receive transaction:
1. Deduplicate the envelope/message ID.
2. Process and authenticate the MLS message.
3. Persist the new MLS ratchet/group state and the resulting encrypted-at-rest message record atomically.
4. Commit the transaction before acknowledging delivery.
5. If storage fails, do not acknowledge and do not report the message as delivered to the inbox.

The upstream audit acknowledged a possible group-state/storage desynchronization issue in the reviewed version. Luo must not assume that a stock storage adapter automatically provides the transactional guarantees above. Implement and test a dedicated storage transaction boundary or prove the chosen provider's semantics with crash-injection tests.

## 7. Input and abuse controls

Before invoking MLS parsing on network input:
- Enforce a strict serialized message byte limit.
- Enforce per-account and per-device rate limits.
- Bound concurrent decode/processing work and queue depth.
- Reject unsupported protocol versions, ciphersuites, extension types and oversized vectors.
- Apply attachment-specific size, MIME, decompression and storage quotas outside MLS.
- Never enable draft extensions, external commits, or custom proposal types by default.
- Keep secrets and plaintext out of logs, crash reports, traces and analytics.

## 8. Test plan

### Host integration tests
- Two independent providers and storage contexts.
- Create credentials and key packages.
- Create a two-member group, add the second client, exchange the Commit and Welcome.
- Encrypt/decrypt in both directions.
- Reject invalid signature, wrong group, wrong epoch, modified ciphertext and wrong credential/account binding.
- Process duplicate and out-of-order delivery according to the configured ratchet policy.
- Verify state consistency after every commit and message.

### Crash and persistence tests
- Crash after ciphertext creation but before outbox persistence.
- Crash after transaction commit but before network send.
- Crash after server acceptance but before acknowledgement persistence.
- Crash after decrypt but before local message persistence.
- Disk full, corrupted storage, invalidated wrapping key, app restart and backup/restore.
- Ensure retries resend exact bytes and never reuse consumed message keys.

### Android integration tests
- CI now compile-checks the OpenMLS host test harness for aarch64-linux-android, armv7-linux-androideabi and x86_64-linux-android. All three compile-only checks passed in Luo Engine CI #373. This does not perform NDK linking, load a .so, or run on an Android device.
- CI builds and links the isolated OpenMLS native probe as Android .so files with pinned NDK 27.2.12479018 and API 26 linker wrappers for aarch64, armv7 and x86_64. The native probe creates two ephemeral clients, forms a two-member group, exchanges encrypted messages in both directions, and checks duplicate-message replay and modified-ciphertext rejection. CI #407 passed all three ABI links, the API 35 instrumentation APK build, and the x86_64 emulator JNI runtime test. CI #454 additionally passed Rust formatting, Clippy, Rust tests, Windows Release, all three Android ABI links, APK prebuild, and the API 35 x86_64 emulator instrumentation run, including the Keystore-backed KeyPackage signer callback, credential-key mismatch rejection, and missing-alias fail-closed checks. The probe libraries are test artifacts only and are not packaged into Luo Apps.
- Next gate: run the native probe on API 26 and a current Android physical device, then validate Android Keystore-backed signer integration and persistence across hardware-backed and software-backed implementations.
- API 26 and a current Android release at minimum.
- Keystore hardware-backed and software-backed keys.
- JNI signer behavior and signature encoding.
- Process death, Doze, battery saver, network handoff, no network and app force-stop.
- OEM background restrictions and low-storage behavior.

### Multi-device / lifecycle tests
- Add a second device to an existing account and conversation.
- Sync membership and messages across the user's devices.
- Revoke a lost device while some peers are offline.
- Verify stale checkpoints block silent trust.
- Root rotation and recovery transitions.
- Conflicting signed checkpoints and downgrade attempts.

## 9. Implementation sequence

1. [x] Create a host-only Rust spike with OpenMLS and two in-memory clients; no network or real user keys.
2. [x] Pin all crate versions and commit Cargo.lock. Use cargo --locked in CI.
3. [x] Confirm the selected ciphersuite and provider are available in the exact pinned release.
4. [x] Build native .so files for arm64, armv7 and x86_64, then load and call the JNI probe on an API 35 x86_64 emulator (CI #407).
5. [x: API 35 emulator probe only] Exercise a real OpenMLS KeyPackage build through an Android Keystore-backed P-256 signer callback in the isolated probe; CI #454 passed the API 35 x86_64 emulator tests, including mismatched-credential-key and missing-alias rejection. API 26, physical-device, and hardware/software-backed validation remain open before production acceptance.
6. [proposal + isolated parser spike] Review and freeze the canonical MLS credential identity profile in [LUO_MAIL_MLS_CREDENTIAL_IDENTITY_PROFILE.md](LUO_MAIL_MLS_CREDENTIAL_IDENTITY_PROFILE.md). An isolated cbor2 1.2.1 parser spike now validates the strict deterministic-CBOR subset and the four-field BasicCredential identity envelope; 21 tests and an independent cbor-core 0.10.1 differential corpus pass in CI #19. This is not production integration or a final library selection. Next, parse and validate the signed enrollment-certificate container and payload, complete fuzzing and independent review, then implement account-root-signed enrollment certificates and Authentication Service validation.
7. Build a crash-safe transactional MLS storage provider and prove its rollback, atomicity and process-death semantics.
8. Implement two-client encrypted message exchange in the Android runtime behind a disabled feature flag.
9. Add opaque store-and-forward relay and authenticated acknowledgements.
10. Add device membership, revocation, offline retry and multi-device consistency.
11. Complete independent cryptographic review and the physical-device/API/OEM matrix before enabling the Send control.

## 10. Current implementation boundary

The repository currently contains local draft encryption, per-installation P-256 signing identity, self-signed device identity records, a local challenge/response primitive, an encrypted local replay ledger and a deterministic genesis account-ID helper. It contains an isolated OpenMLS 0.9.2 host test crate at [engine/luo-engine/crates/luo_mail_mls_spike](../engine/luo-engine/crates/luo_mail_mls_spike), using development dependencies only and the registered P-256 ciphersuite. It creates a two-client group, exchanges encrypted application messages in both directions, rejects modified ciphertext and rejects replay of an already-processed message. The separate [Android native probe crate](../engine/luo-engine/crates/luo_mail_mls_android_probe) uses the production OpenMLS API, builds as .so for arm64, armv7 and x86_64 with NDK API 26, and passes a real JNI call on an API 35 x86_64 emulator through the isolated [Android probe app](../engine/luo-engine/android-probe). None of these probe artifacts are packaged into Luo Apps.

The OpenMLS spike is not linked into the Android app or production Luo Engine runtime. The repository now also contains a proposal for binding the immutable account ID, device ID, device-authentication key and exact MLS credential signing key through a root-signed enrollment certificate and strict BasicCredential identity envelope. An isolated CBOR parser experiment tests the envelope structure and deterministic encoding rules, but does not verify the certificate or establish trust; neither the proposal nor the spike is production integration. The repository still does not contain a production MLS group manager, an Authentication Service, a Delivery Service, a production MLS storage provider, account-root keys, issued device enrollment certificates, E2EE message sending or background delivery. No UI should claim that messages are end-to-end encrypted or delivered until these components are implemented and tested.
