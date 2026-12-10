# Luo Mail — Account Root and Device Trust Protocol

**Status:** protocol design proposal; not implemented; cryptographic review required before code or production use  
**Date:** 2026-12-08  
**Scope:** account identity, multi-device enrollment, recovery, revocation and identity-change verification for Luo-to-Luo messaging

## 1. Purpose and security boundary

Luo Mail needs a stable account identity that can authorize multiple independently keyed devices. A device signing key proves control of one installation; it must not silently become the account identity.

This protocol separates:

- **Account root identity:** long-lived authority that binds an account to enrolled device keys and signs lifecycle changes.
- **Device identity:** per-installation signing key held by Android Keystore, used for device authentication and protocol sessions.
- **Recovery authority:** user-held recovery material capable of restoring or rotating the account root after all trusted devices are lost.
- **Handle:** human-readable discovery alias only. A handle, username, email address or server response is never proof of account ownership.

The root key must not be used for routine message encryption or every message signature. It is a high-value authorization key used only for enrollment, revocation, root rotation and recovery transitions.

## 2. Stable account identifier

The account identifier is derived exactly once from the canonical public-key encoding of the **genesis (first) account root**, using a versioned domain separator:

`accountId = "luo-account:v1:" || HEX(SHA-256("LUO-ACCOUNT-ROOT-v1" || genesisRootPublicKey))`

The exact public-key encoding and genesis-root signature profile are protocol-version fields and must be fixed by the reviewed protocol profile. IDs are not based on handles or mutable profile data.

**Critical rotation rule:** the account ID is permanently anchored to the genesis root public key. It is not re-derived from the currently active root after a rotation. Each normal rotation must be authorized by the previous active root and bind the same immutable account ID, the new root public key/fingerprint, and the next monotonic account-state sequence. A recovery-authorized rotation must bind that same account ID and prove authority under the separately reviewed recovery mechanism. Peers validate the transition chain from the previously trusted root (or the trusted genesis anchor) to the current root. A new root key therefore changes the active authorization key, not the account ID.

The local `LuoAccountIdentity.deriveAccountId` helper is only for deriving this genesis account ID from caller-supplied canonical public-key bytes. Callers must not pass a rotated root key to derive a replacement ID.

## 3. Device enrollment certificate

An enrollment statement binds at least:

- Protocol version and domain separator.
- Stable account ID and root-key fingerprint.
- Device ID derived from the device public key.
- Device signing public key and supported key-purpose/profile identifiers.
- Enrollment sequence number and issuance time.
- Optional user-visible device label (untrusted display metadata).
- Root signature over deterministic, length-prefixed canonical bytes.

The device certificate must have a bounded lifetime or be refreshed through a signed account-state checkpoint. The exact expiry/renewal model must not allow an expired certificate to become valid merely by changing a client clock.

A device may be trusted only when:
1. Its certificate signature verifies against the already trusted account root.
2. The account ID and root fingerprint match the account being opened.
3. Its device ID matches the hash of the included device public key.
4. Its enrollment sequence is not superseded by a later revocation or account-state checkpoint.
5. The peer proves current possession of the enrolled device private key in a fresh, session-bound challenge.

A self-signed device record is not an enrollment certificate.

## 4. First-device bootstrap

1. Generate a new account root keypair using a reviewed cryptographic provider and a fixed, versioned profile.
2. Generate the first device signing key inside Android Keystore.
3. Derive the account ID from the root public key and the device ID from the device public key.
4. Create a root-signed enrollment certificate for the first device.
5. Persist the root private key only in an encrypted, access-controlled form. Never log, export to analytics, or include it in ordinary Android backup.
6. Show the account recovery setup and verify that the user has saved the recovery material before presenting recovery as enabled.
7. Show account and device fingerprints in a verification screen. A user may compare a short authentication string/QR with another trusted channel.

Root-key algorithm, private-key wrapping, user-authentication policy and recovery format are implementation gates; do not silently choose an ad hoc cryptographic construction.

## 5. Adding another device

Preferred path: approval by an already enrolled device.

1. The new installation creates its device signing keypair locally. It creates a short-lived request containing the immutable account ID, the currently trusted root fingerprint, device public key and derived device ID, a cryptographically random 256-bit nonce, protocol/profile version, and expiry. It contains no private key, recovery secret or bearer token.
2. The request is transferred by QR or another authenticated channel. A QR code is only a transport for the request; copying or photographing it must not grant enrollment authority.
3. The existing trusted device checks that the account ID, current-root fingerprint and latest account-state sequence match its own verified state. The devices establish an authenticated ephemeral session using the selected reviewed protocol profile. Both devices prove possession of their enrolled signing keys: the new device proves its new private key, and the approving device proves its existing enrolled key. Each proof signs a canonical transcript that binds both device IDs and public-key fingerprints, both ephemeral session keys, the nonce, account ID, active-root fingerprint, protocol/profile version, expiry, current account-state sequence and a cryptographic session-binding value from the authenticated transport. A plain caller-supplied session label is not an acceptable binding.
4. Both devices derive a short authentication string from the exact same canonical transcript and display it at the same time. The user compares the values over the trusted channel and explicitly approves on the existing device; the new device must also confirm the expected account and approving-device fingerprint. A mismatch, timeout, background interruption or changed transcript aborts enrollment. The requested label and device type are untrusted display metadata; they never affect authorization.
5. The approving device checks nonce freshness, expiry, expected device identity, mutual proof of possession, account-state freshness and user approval. A request ID/nonce may be accepted only once; duplicate, expired, cancelled or superseded requests are rejected. The user can cancel without creating a certificate.
6. The account root signs a new enrollment certificate with a monotonically increasing account-state sequence. The certificate binds the same immutable account ID, the active root fingerprint, new device key and ID, key purposes, issuance/expiry and sequence. The signature must cover a versioned, unambiguous canonical encoding; parsing must reject duplicate fields, unknown critical fields and non-canonical encodings.
7. The new device receives the genesis account anchor, verifiable root-transition chain (if any), signed certificate and latest signed account-state checkpoint. It validates the complete chain and confirms that the checkpoint is not older than the state observed during the ceremony before showing the account as trusted.
8. Existing devices learn the new signed state and may verify it independently. Devices that cannot confirm the latest state must show stale/limited trust rather than silently accepting an older enrollment list. Conflicting valid checkpoints at the same sequence are evidence of equivocation and must trigger a fork warning and block automatic trust changes.

No discovery server, push provider, QR payload or untrusted relay can authorize a device. The enrollment request is not itself an authorization. A normal account password or successful handle lookup is not a substitute for approval by an enrolled root authority.

### 5.1 Enrollment transcript and confirmation requirements

The protocol profile must define one canonical binary encoding for the complete ceremony transcript before implementation. At minimum, it must include a domain separator, protocol version, immutable account ID, active-root fingerprint, current account-state sequence, requester and approver device IDs, both device public-key fingerprints, both ephemeral session public keys, request nonce/ID, issued-at and expiry values, negotiated key-purpose/profile identifiers, and authenticated-session channel binding. Every field must be length-delimited or fixed-width, ordered by the versioned schema, and covered by both device proofs and the short-authentication-string derivation.

The short authentication string is a human comparison aid, not a replacement for cryptographic verification. The selected profile must specify its derivation, displayed length/alphabet, normalization, and mismatch handling. Both devices must display the same value and require explicit user confirmation; neither side may infer approval from a QR scan, network connection, successful signature alone, or timeout.

The authenticated transport and channel-binding mechanism must come from the selected reviewed protocol/library. Until that choice is made, the fields above are protocol requirements, not an implemented cryptographic handshake.

## 6. Recovery and root-key portability

Recovery is the highest-risk part of the design. A weak recovery path can undo strong message encryption.

Required properties:

- Recovery material is generated with a cryptographically secure random source and has enough entropy to resist offline guessing.
- The recovery secret is user-controlled and is never sent to Luo servers in plaintext.
- If a remote encrypted backup is offered, servers store only authenticated ciphertext and metadata minimized to support retrieval.
- The root private key is wrapped using a reviewed KDF/key-wrapping construction and authenticated encryption. Do not invent a custom KDF, phrase encoding, wordlist or cipher composition.
- The user must complete a restore verification ceremony before recovery is considered configured.
- A lost recovery secret cannot be reconstructed by Luo support, a handle, a phone number or a normal login.
- Recovery does not restore old device private keys; each replacement device generates a new device keypair and receives a new enrollment certificate.
- Recovery events generate a signed, auditable account-state transition and notify remaining devices where possible.

Two distinct paths must be documented and tested:
- **Trusted-device recovery:** an existing enrolled device authorizes a replacement device.
- **Recovery-secret recovery:** no trusted device remains; user-held recovery material unlocks the protected root authority or authorizes a root rotation.

Do not ship recovery until the threat model covers malware, phishing, shoulder-surfing, cloud-backup exposure, device compromise, user loss and malicious support/social-engineering attempts.

## 7. Device revocation

A revocation statement is root-signed and binds:

- Account ID and root-key fingerprint.
- Revoked device ID and public-key fingerprint.
- Monotonic account-state sequence number.
- Revocation time and reason code (avoid sensitive free-text).
- Previous state/checkpoint hash where applicable.

After revocation:
- The device must not be accepted for new sessions or new message-key distribution.
- Peers reject its stale enrollment certificate when they have a newer signed checkpoint.
- The sender stops routing new messages to the revoked device.
- Other devices receive the revocation update when reachable.
- Existing conversations require a reviewed key-rotation/rekey policy; revocation alone does not erase keys already copied by a compromised device.
- The UI must say that offline peers may not learn of revocation until they receive an updated checkpoint. Revocation cannot remotely erase data already stored or copied on a lost device.

## 8. Root rotation and compromise

Root rotation must be explicit and chained:
- Normal rotation: old root signs a transition to a new root, including the new public-key fingerprint and next state sequence.
- Recovery rotation: recovery authority proves control under the reviewed recovery protocol and creates a new root; this is visibly marked as a recovery event and requires stronger peer re-verification.
- Suspected compromise: freeze new enrollments where possible, publish the signed transition/revocation checkpoint, notify all reachable devices and contacts, and require fresh verification for high-risk contacts.

A directory must not be able to rewrite history or present different account roots to different contacts without detection. Design for signed checkpoints, monotonic sequence numbers and an append-only transparency mechanism with independent gossip/consistency checks. A single server's statement is not sufficient proof of the latest account state.

## 9. Trust UI requirements

The UI must distinguish:
- **Unverified:** handle or record found, but no trust anchor exists.
- **Verified account:** root fingerprint verified and signed account state valid.
- **Verified device:** device certificate valid and possession challenge completed.
- **Changed key:** previously trusted fingerprint differs; block automatic trust and show a high-signal warning.
- **Revoked:** signed revocation is known; do not establish new sessions.
- **Stale state:** latest account checkpoint cannot be confirmed; show limited trust and avoid silently treating old state as current.
- **Recovery event:** explain that the account authority was restored/rotated and require contact re-verification according to policy.

Never use a green "verified" indicator based only on a valid self-signature or a matching handle.

## 10. Threat model and residual risks

Controls must address:
- Malicious discovery/bootstrap servers and relay operators.
- Device-key substitution and QR/enrollment request replay.
- Unauthorized enrollment by a stolen unlocked device.
- Root-key theft, recovery-secret phishing and malicious backup apps.
- Rollback/equivocation by a directory withholding newer revocations.
- Stale offline devices and delayed revocation propagation.
- Compromised Android endpoints and malware with accessibility/screen capture privileges.
- Social engineering and support impersonation.

Residual risks remain: a compromised trusted device can authorize an attacker while unlocked; users can be tricked into approving a malicious device; revocation cannot recall copied plaintext; availability and transparency gossip depend on reachable infrastructure/peers.

## 11. Implementation gates

Do not implement production enrollment or recovery until all gates are satisfied:

1. Select a maintained, audited cryptographic library and protocol profile compatible with Android API 26–35.
2. Decide root signing algorithm and portable private-key representation with an explicit portability/security analysis.
3. Select and review KDF and authenticated key-wrapping format for recovery.
4. Specify canonical serialization, version negotiation, expiry, sequence and rollback rules.
5. Define signed account-state checkpoints and transparency/gossip behavior.
6. Review the complete enrollment, recovery and revocation state machines.
7. Add deterministic vectors, malformed-input fuzzing, replay/rollback/equivocation tests and multi-device integration tests.
8. Obtain independent cryptographic review before enabling real sending.

## 12. Current implementation boundary

Implemented locally today:
- Per-installation P-256 ECDSA signing identity in Android Keystore.
- Self-signed device identity record.
- Fresh device-possession challenge helper.
- Encrypted local one-time challenge replay ledger.

Implemented as a local deterministic helper only:
- Versioned account-ID derivation and validation from caller-supplied canonical root public-key bytes (`LuoAccountIdentity`). This does not generate, store, authenticate or trust an account root.

Not implemented:
- Account-root keypair generation/storage or authenticated root bootstrap.
- Root-signed device enrollment certificates.
- Multi-device approval.
- Recovery secret or portable root backup.
- Signed revocation/checkpoint state.
- Transparency log/gossip.
- Peer trust UI or network-bound authenticated handshake.
- End-to-end message encryption, network transport or message delivery.

The existing device challenge helper is not a substitute for authenticated enrollment. Its requester identity must be authenticated independently, and its exchange must be bound to an authenticated session before any network use.

## Current helper coverage update

The repository now includes a deterministic account-ID derivation helper (`LuoAccountIdentity`) and JVM tests that verify its versioned format, stable derivation, changed-key separation and input bounds. It consumes caller-supplied canonical root-public-key bytes only; it does not create, store, protect, recover or authenticate a root key.

The device identity-record verifier also enforces canonical standard Base64 and has JVM-generated P-256 signature tests. Challenge-response tests now verify that a valid device signature is bound to the complete challenge transcript and reject tampered challenge/device fields. These are local verification primitives, not a production enrollment flow or authenticated network protocol.

## Isolated CBOR enrollment-payload experiment

The repository also contains an isolated Rust experiment at `engine/luo-engine/experiments/luo_mail_cbor_spike/`. It evaluates a strict deterministic-CBOR subset and the structural shape of a proposed version-1, eleven-field unsigned enrollment-certificate payload.

The experiment currently enforces:
- A 16 KiB encoded-input limit and a maximum nesting depth of 16.
- Deterministic encoding, no trailing items, no duplicate map keys, integer-only map keys, and rejection of tags, floats, and unsupported simple values.
- Exact certificate field count and version, bounded device-auth SPKI byte length, fixed-size identifiers/fingerprints, a provisional MLS signature-profile identifier, a 65-byte SEC1 key field, nonzero account-state sequence and issue timestamp, increasing expiry, and a bounded sorted/unique key-purpose list.
- Independent strict-parser test vectors and malformed-input regression tests.

**This is not production certificate verification.** The payload parser does not parse or cryptographically validate the SPKI DER structure. A separate helper can compare the device ID with a SHA-256 SPKI digest supplied by a caller, but that caller must first validate the exact DER SPKI with the selected crypto provider; the Rust helper does not calculate or authenticate that digest. The parser checks only the SEC1 uncompressed-point prefix and length, not that the coordinates form a valid P-256 point. It also does not verify an Account Root signature, validate a root-rotation chain, confirm the latest account-state checkpoint, or enforce revocation. The MLS signature-profile identifier remains provisional. No application send path or trust decision may rely on this experiment.

CI run #24 passed formatting, Clippy, and the expanded adversarial test suite (including empty/oversized SPKI, empty/excessive purpose lists, and invalid field-key types) for commit `ee5576a5e86904e3bbbc0ad76f7d8f2bcc265bf7`. CI run #26 also passed formatting, Clippy, and the expanded suite for commit `99264a1184272ede68d44fedd0acfc20ee52e712`, including the SPKI-digest binding comparison and SEC1 uncompressed-prefix checks.


The latest parser experiment adds two narrow checks: it rejects MLS SEC1 key encodings without the uncompressed-point prefix, and it exposes a comparison helper for a caller-validated SHA-256 digest of the exact device-auth SPKI DER. These are structural/binding checks only; neither proves that the SPKI or SEC1 point is cryptographically valid. The caller/provider boundary must be reviewed and tested before production integration.


## Android device SPKI validation helper

A JVM-compatible Android-side helper now exists at `app/src/main/java/com/luo/apps/LuoDevicePublicKeyBinding.kt`. It parses X.509 SubjectPublicKeyInfo with the platform EC `KeyFactory`, requires the NIST P-256 parameter set, independently checks that the affine public point satisfies the P-256 curve equation and lies within the field, requires byte-for-byte provider re-encoding equality, computes SHA-256 over the exact DER SPKI bytes, and compares that digest with a 32-byte device ID using constant-time digest comparison.

Its tests generate real P-256 and P-384 keypairs and cover valid P-256 parsing, exact digest derivation, ID mismatch, wrong curve, an off-curve P-256 point, malformed/oversized SPKI, and wrong ID length. The Android instrumentation suite also tests rejection of an off-curve point using the Android EC provider. This is a local validation primitive only. It does not create or enroll a device, authenticate an Account Root, or prove a peer currently possesses the corresponding private key. Android-provider behavior across API 26–35 still needs device/emulator verification.


### Signed device-record verifier integration

The existing local self-signed device-record verifier now delegates public-key parsing, P-256 curve enforcement, canonical SPKI re-encoding and exact-SPKI SHA-256 derivation to `LuoDevicePublicKeyBinding`. It compares the resulting digest to the record's `luo1:` device ID before checking the ECDSA signature. A regression test rejects canonically Base64-encoded but malformed SPKI bytes. This removes the verifier's duplicate curve-parameter implementation and gives the record verifier one strict SPKI validation path.

This still verifies only a self-signed device identity and possession of its private signing key. It does not confer account trust or prove that the device is enrolled by a Luo Account Root. Android CI run 42 for commit `9dfe0b6756fe7f5360fb584d9bb096a87fc128e0` is in progress; do not treat the new integration as validated until its unit-test and APK-build steps complete.


The signed device-record verifier now reuses the Android-side SPKI validator rather than maintaining a second P-256 parameter check. CI run 44 passed the debug JVM unit-test suite and debug APK build for the integrated verifier after a malformed-SPKI test exposed a provider exception-type mismatch; the validator now normalizes malformed/unsupported SPKI parsing failures to `IllegalArgumentException`.

Android instrumentation tests have also been added. On an API 35 emulator they obtain the real public certificate from Android Keystore, check the device-ID/SPKI digest binding, sign and verify a fresh challenge with the Android Keystore P-256 private key and parsed public key (then reject a modified challenge), and reject a P-384 key generated by the Android EC provider. The Android CI now uses the same `reactivecircus/android-emulator-runner@v2` pattern already used by Luo Engine CI, with KVM enabled and a 15-minute boot timeout. Run #52 is exercising this replacement; JVM success alone is not evidence that Android Keystore/provider behavior has passed.


## Android Keystore ↔ OpenMLS RustCrypto interoperability probe

The isolated native Android probe contains an instrumentation test that generates a P-256 signing key inside Android Keystore, confirms the private key is non-exportable, signs a challenge with `SHA256withECDSA`, and passes the DER signature plus the SEC1 uncompressed public key into the pinned OpenMLS RustCrypto provider. RustCrypto must verify the signature; modified signatures and modified messages must be rejected. The test also builds a real MLS KeyPackage through a JNI callback backed by the Android Keystore signer, rejects a credential/public-key mismatch, and fails closed when the Keystore alias is missing. Hardware-backed status is reported from `KeyInfo`; the test does not assume every device has secure hardware.

Luo Engine CI run `48203188655` completed successfully, including the Android ABI builds and API 35 emulator JNI probe. This proves the tested P-256 Android Keystore signature format interoperates with the pinned OpenMLS RustCrypto implementation in the isolated probe. It does not mean the probe is packaged in Luo Apps, does not establish Account Root trust, and does not complete production enrollment or E2EE. The Account Root signature profile still requires a separate protocol decision and threat review.


## Local genesis Account Root Keystore prototype

`app/src/main/java/com/luo/apps/LuoAccountRootKeyStore.kt` adds a separate Android Keystore P-256 ECDSA/SHA-256 root-signing primitive. Genesis creation is explicit; loading returns `null` only when no root alias exists. An existing but unreadable entry fails closed, and creation refuses to replace an existing root. The Account ID is derived from the validated canonical P-256 SPKI using the existing versioned genesis-root derivation. Signing requires the caller to supply the expected Account ID, preventing an unexpected local root from silently signing an account statement. Every signature covers a domain-separated, length-delimited message that includes the derived Account ID and the caller's statement bytes, preventing cross-protocol and cross-account signature reuse. The hardware-backed property is reported as nullable and is never assumed.

This is a local key-lifecycle prototype, not production account trust. It currently has no recovery/backup, multi-account aliasing, root rotation, signed enrollment certificate, transparency checkpoint, or network integration. The prototype also sets `userAuthenticationRequired(false)`, so root signing is not yet gated by a biometric prompt or device credential; production root-authority operations must add an explicit user-presence policy. Loss or invalidation of the Keystore root must not trigger silent regeneration; recovery semantics must be designed before this store is used to create a user-visible account. The Android instrumentation test checks stable loading, Account ID binding, P-256 signature verification, modified-statement rejection, mismatched-account rejection, refusal to overwrite an existing root, non-exportability of the root private key (`PrivateKey.encoded == null`), and separation between the root and per-device public keys.

The provisional local root signature profile is `ECDSA_SECP256R1_SHA256`, selected for Android Keystore support and demonstrated interoperability with the pinned OpenMLS RustCrypto provider. The exact bytes hashed and signed are: UTF-8 `LUO-ACCOUNT-ROOT-SIGNATURE-v1`, one `0x00` byte, a 4-byte unsigned big-endian Account ID byte length, the UTF-8 Account ID, a 4-byte unsigned big-endian statement length, then the statement bytes. Callers must supply a versioned canonical statement encoding; this store does not parse or canonicalize the statement. The ECDSA signature is DER-encoded. The wire-level Account Root profile remains subject to a separate protocol review; this local primitive does not itself establish peer trust.


### Account Root Android CI verification

Android CI run `48204163171` (run #52, commit `39bab3e0051afa2cb38b4d64ef8c497797fd7ae1`) completed successfully on 2026-12-09. The API 35 Android emulator instrumentation step, debug JVM unit tests, debug APK build, and artifact upload all passed. This validates the then-current local root-store behavior on that emulator; it does not validate biometric/user-presence gating, backup/recovery, enrollment, root rotation, or production E2EE. The follow-up test hardening now makes non-exportability and root/device key separation explicit assertions rather than relying on implementation intent.

### Exact Account Root transcript interoperability probe

The isolated Android OpenMLS probe now additionally constructs the same `LUO-ACCOUNT-ROOT-SIGNATURE-v1` transcript used by `LuoAccountRootKeyStore`: UTF-8 domain separator, `0x00`, unsigned big-endian 32-bit Account ID byte length, Account ID UTF-8 bytes, unsigned big-endian 32-bit statement length, and statement bytes. An Android Keystore P-256 key signs that exact transcript with `SHA256withECDSA`; the pinned OpenMLS RustCrypto verifier must accept it and reject the same signature when either the Account ID or statement is changed. This is a cross-provider regression for the local byte-format/signature compatibility only. It does not make the root profile a finalized wire protocol, parse CBOR, validate enrollment certificates, or establish account trust. The test remains in the isolated engine probe and does not package the probe into Luo Apps.



## Isolated enrollment-key validation spike (2026-12-09)

The experimental CBOR parser now has a strict P-256 DER SubjectPublicKeyInfo validation step, implemented with the already pinned Luo Engine `p256` 0.13.2 and `sha2` 0.10.9 crates. It rejects empty/oversized SPKI values, non-P-256 or malformed keys, and any SPKI whose provider re-encoding is not byte-for-byte identical to the supplied DER. The resulting device-key digest is SHA-256 over those exact canonical DER bytes; the enrollment payload's Device ID must equal that digest. The parser exposes a combined validation function so callers cannot accidentally compare the Device ID to a digest of different key bytes.

The same P-256 point parser now validates the MLS signature public key's uncompressed SEC1 encoding and rejects invalid/off-curve points, rather than checking only the `0x04` prefix and byte length. Account ID derivation in the spike validates the genesis root SPKI first, then computes SHA-256 over `LUO-ACCOUNT-ROOT-v1 || exact-SPKI-DER`, matching the Android prototype's account-root domain separation.

Issuer-root fingerprint semantics are now explicitly defined for this experiment as SHA-256 over the exact canonical DER P-256 issuer-root SPKI. A helper compares a payload fingerprint to a digest supplied only after that issuer SPKI has independently passed the strict parser. This does **not** establish that the issuer is trusted: a caller must still validate the genesis/root-transition chain and verify the certificate signature over the exact signed transcript. The unsigned payload parser still does not authenticate a certificate, enforce freshness against trusted time, or persist/compare monotonic account state.

This remains an isolated evaluation spike, not production Luo Mail code. The `cbor2` parser and this certificate field registry remain provisional. The new P-256 validation and binding tests require the Luo Engine CI run to pass before treating even the spike implementation as validated. No network enrollment handshake, root-authority user-presence gate, recovery, revocation, or production E2EE is implied.


## Exact-byte enrollment signature verifier spike (2026-12-09)

The isolated Rust experiment now includes a high-level detached-signature verifier for the proposed enrollment payload. It accepts the exact deterministic-CBOR payload bytes, a DER ECDSA signature, the genesis-root SPKI and an issuer-root SPKI that the caller has already established as trusted. The verifier decodes and validates the exact received bytes, derives the immutable Account ID from the validated genesis P-256 SPKI, checks that the payload Account ID matches, validates the issuer SPKI and its SHA-256 fingerprint binding, validates the enrolled device SPKI/Device ID binding, and verifies the signature.

The signed transcript is byte-compatible with the Android Account Root prototype: `UTF8("LUO-ACCOUNT-ROOT-SIGNATURE-v1") || 0x00 || u32be(accountIdUtf8.length) || accountIdUtf8 || u32be(payload.length) || exactPayloadBytes`. The account identifier is formatted as `luo-account:v1:<lowercase-hex-digest>`. Crucially, the verifier signs/verifies the original canonical-CBOR payload bytes; it does not decode fields and re-encode a potentially different object before signature verification. Signature parsing is bounded to the P-256 DER size, requires canonical DER re-encoding and rejects high-S signatures in this provisional profile.

Adversarial tests cover a valid root-signed payload, payload modification with otherwise parseable fields, a different genesis root, a mismatched issuer fingerprint, corrupted/malformed signature DER, and transcript domain separation/length delimiting. These tests are source additions pending the next CI run.

**Trust boundary:** successful signature verification proves only that the supplied issuer key signed these exact claims. It does not prove that the issuer is authorized. The caller must authenticate the genesis anchor and, when issuer differs from genesis, validate the complete root-transition chain before passing the issuer SPKI. This helper does not yet compare expiry to trusted time, persist or enforce the latest monotonic account-state sequence, consult revocation/transparency checkpoints, or establish a network enrollment ceremony. It remains an isolated experimental spike, not production Luo Mail code.

The preceding Luo Engine CI run for commit `1efe210c` completed the Rust tests, Windows build, Android ABI builds and the Android API 35 JNI instrumentation step successfully. This is probe evidence only and does not change the production-readiness status.


## Trusted-time and anti-rollback validation spike (2026-12-09)

A separate freshness guard now requires two inputs that are not taken from the certificate itself: (1) trusted current Unix time and (2) a minimum account-state sequence from a previously verified checkpoint. The provisional policy rejects zero/missing trust inputs, issue times more than five minutes ahead of trusted time, certificates whose expiry is at or before trusted time, and certificates whose sequence is below the already-trusted checkpoint. Equal sequence is allowed for a certificate already represented by that checkpoint. The full helper composes this guard with exact-byte signature verification.

The trusted-time source and checkpoint persistence/verification are deliberately external to this pure helper. A device wall clock alone is not a trusted time source, and a caller must not supply a checkpoint sequence that was not authenticated through the account's signed state/transparency process. The five-minute future tolerance is a provisional experiment parameter, not a final interoperable protocol constant.

Tests now cover valid time/checkpoint, expiry, excessive future issue time, stale sequence rollback, and missing trusted inputs. The isolated CBOR workflow has been restored to `cargo metadata --locked` and `cargo fmt --check`; its generated lockfile artifact remains review-only.


## Signed account-state checkpoint chain spike (2026-12-09)

The isolated Rust experiment now defines a version-1 six-field deterministic-CBOR account-state checkpoint: version, immutable Account ID, sequence, issue time, previous checkpoint SHA-256, and issuer-root fingerprint. The signature is detached and covers the exact original CBOR bytes using a separate domain-separated `LUO-ACCOUNT-STATE-CHECKPOINT-v1` transcript with the same Account ID and 32-bit big-endian length framing used by the local root-signature family. Checkpoint hashes are SHA-256 over the exact validated canonical-CBOR payload bytes.

The verifier requires the caller to supply an already authenticated chain tip (previous sequence and exact previous checkpoint hash). It accepts only the exact next sequence, checks the previous-hash link, derives the immutable Account ID from the validated genesis P-256 SPKI, checks the issuer fingerprint against a separately validated P-256 issuer SPKI, and verifies canonical low-S DER ECDSA. Bootstrap is sequence 1 with an all-zero previous hash; later checkpoints must reference a nonzero prior hash. The genesis/root-transition trust chain remains an explicit caller responsibility.

Tests cover valid genesis bootstrap, a valid second checkpoint linked to the first, sequence gaps, rollback, mismatched previous hashes, payload tampering, wrong genesis root, wrong issuer fingerprint, invalid signature, and invalid genesis/non-genesis previous-hash conventions. These additions require the next strict CI run before they are considered validated.

**Important limitation:** this verifier does not itself persist the latest checkpoint, protect it against local storage rollback/rooted-device attacks, obtain trusted time, publish transparency proofs, detect equivocation across peers, or authorize a non-genesis issuer through a root-transition chain. A caller-supplied sequence/hash is not trustworthy merely because it is well-formed. Production anti-rollback needs independently authenticated checkpoint acquisition plus durable monotonic/transparent state and recovery behavior. This remains an isolated protocol spike, not production Luo Mail.


### Trusted-time policy for account-state checkpoints

Checkpoint v1 now has a composed verifier that requires a caller-supplied trusted current time in addition to the authenticated previous chain tip. It rejects a zero/missing trusted time and an issue timestamp more than five minutes ahead of trusted time. This five-minute skew is provisional. Checkpoint v1 deliberately has no expiry field, so the verifier does **not** reject an old but correctly signed checkpoint; a freshness/max-age policy would need a separately specified profile rule. Device wall-clock time alone is not sufficient.

The strict CBOR workflow uses locked dependency resolution and `cargo fmt --check`; the latest checkpoint-chain CI run passed the formatter, Clippy, and adversarial tests before the trusted-time addition. The new trusted-time helper and tests are pending their own strict CI run.


## Experimental root rotation and device revocation (2026-12-09)

The isolated Rust spike now defines two signed statement profiles:

- **Root rotation v1:** a six-field deterministic-CBOR payload binds the immutable genesis-derived Account ID, exact next rotation sequence, issue time, previous active-root SPKI fingerprint, and new-root SPKI fingerprint. The current active root signs the exact-byte, domain-separated `LUO-ROOT-ROTATION-v1` transcript to authorize the transition. The proposed new root signs the same transcript to prove possession of its private key. Both signatures must be canonical low-S DER ECDSA P-256. The verifier checks both SPKIs, both fingerprints, the genesis Account ID, exact next rotation sequence, and trusted-time future skew. Account ID is never recomputed from the new active root.
- **Device revocation v1:** a five-field deterministic-CBOR payload binds the immutable Account ID, exact next revocation sequence, issue time and target Device ID. The currently active root signs the exact-byte, domain-separated `LUO-DEVICE-REVOCATION-v1` transcript. The verifier checks account, target device, active-root signature, sequence and trusted-time future skew.

A revoked device must remain revoked in durable account state. A new enrollment certificate must not clear revocation implicitly. Root rotation and revocation sequence floors, current active-root SPKI, revoked-device set, and accepted transition history must be persisted in rollback-resistant or independently witnessed state. The caller must authenticate the current active root and supply the expected counters; passing arbitrary caller-controlled values is not a trust anchor.

**Not yet implemented:** root-transition history persistence and replay across restarts; root recovery when the old key is lost; multi-device/account-owner approval policy; transparency log inclusion and equivocation detection; hardware-backed monotonic state; durable revocation distribution to offline devices; and recovery/appeal for mistaken revocation. The verifier is an experimental primitive, not a complete production trust system.


## 11. Verified trust-state reducer (experimental)

The isolated Rust spike now includes `AccountTrustState`, a pure in-memory projection that accepts only statements which have already passed the corresponding cryptographic verifier. It tracks the immutable Account ID, active-root fingerprint, root-rotation sequence, revocation sequence, and a set of revoked device IDs.

- A root transition is applied only at the exact next rotation sequence and only when its predecessor fingerprint equals the currently active root.
- A revocation is applied only for the same account, under the current active-root fingerprint, and at the exact next revocation sequence.
- Duplicate, skipped, foreign-account, and wrong-predecessor transitions are rejected.
- The reducer exposes a revocation query for enrollment policy. There is deliberately no implicit un-revoke operation; a later enrollment certificate cannot resurrect a revoked device.

**Critical boundary:** this reducer is not durable storage, a cryptographic verifier, or anti-rollback protection. The caller must verify signatures before applying statements and persist the resulting state in authenticated, rollback-resistant storage (or use an independently witnessed transparency/checkpoint mechanism). Restoring an older snapshot can otherwise roll back counters and the revoked-device set. Recovery/un-revocation requires a separately specified and reviewed recovery protocol; it must not be implemented as ordinary enrollment.

Tests cover applying a valid rotation once, replay rejection, predecessor/account mismatch, revocation replay rejection, and persistence of the revoked status across ordinary state operations. This remains an isolated experiment and is not production-ready.


## 12. Signed durable trust snapshots (experimental)

The Rust spike now encodes `AccountTrustState` as a versioned, deterministic-CBOR snapshot containing the account ID, active-root fingerprint, rotation and revocation sequence numbers, a monotonically increasing local generation, and the sorted set of revoked device IDs. The revoked-device list is bounded (256 entries), IDs must be strictly sorted and unique, the active-root fingerprint cannot be zero, and the generation must be at least the sum of the two accepted sequence counters. The whole CBOR profile remains subject to the parser's existing input-size and canonical-encoding limits.

The snapshot is authenticated over its exact encoded bytes using the domain-separated `LUO-TRUST-SNAPSHOT-v1` transcript and a device-local P-256 signing identity. The corresponding public key and its expected SHA-256 SPKI fingerprint are supplied by the authenticated device-enrollment context; the verifier rejects a signer-key substitution. Private key material must remain in the platform keystore/secure hardware and is not part of the snapshot. Decoding rejects malformed or noncanonical CBOR, wrong account IDs, unsorted/duplicate device IDs, oversized lists, invalid signatures, and snapshots below a caller-supplied minimum generation.

**Rollback boundary:** a valid signature proves that a snapshot was created by the device storage identity, but it does not prove that it is the newest snapshot. The minimum generation must be anchored outside the snapshot in rollback-resistant platform storage or an independently witnessed remote checkpoint. If that external floor is unavailable, the caller must fail closed or explicitly treat the restored state as untrusted and reconcile it before accepting enrollments. A plain file plus signature is not anti-rollback protection.

The snapshot also carries the latest account-state checkpoint sequence and exact-payload SHA-256 chain tip. `apply_verified_checkpoint` requires the caller to first verify the checkpoint signature, issuer chain, and trusted time; it then re-decodes the exact bytes, checks account and current-root binding, enforces the next sequence and previous-hash link, and advances the generation. Snapshot decoding rejects inconsistent checkpoint sequence/hash pairs and includes the checkpoint sequence in the generation consistency floor. This is still a protocol spike: platform keystore adapters, atomic durable writes, cross-device checkpoint witnessing, crash consistency, and recovery from loss of the local signing key are not integrated. No production security claim should be made until those layers are implemented and independently reviewed.

### Android device-key snapshot signer (native adapter milestone)

The Android app's `LuoDeviceIdentityStore.signTrustSnapshot` signs the exact deterministic-CBOR snapshot bytes with the already-enrolled, non-exportable P-256 device identity key. Its transcript is byte-compatible with Rust `canonical_signed_profile_message`: ASCII domain `LUO-TRUST-SNAPSHOT-v1`, NUL separator, big-endian u32 length plus ASCII `luo-account:v1:<lowercase-hex-account-digest>`, then big-endian u32 payload length and the exact original bytes. The adapter strictly parses the Android provider's ECDSA DER result and normalizes `s` to the P-256 low-S range before returning it, matching the Rust verifier's canonical-signature requirement.

Android instrumentation coverage verifies the signature against the enrolled device public key, rejects transcript/account substitution and tampering, checks low-S output, and enforces payload bounds. This is a signer bridge only: the atomic snapshot file envelope, fsync/crash recovery, external monotonic generation floor, remote checkpoint witnessing, and hardware-backed assurance on each device model remain separate tasks. The `hardwareBacked` property is informational and may be unknown; never claim hardware-backed protection unless the platform reports it and policy requires it.

### Atomic local snapshot envelope

`LuoTrustSnapshotFileStore` stores the exact CBOR bytes, detached DER signature, and SHA-256 SPKI fingerprint in a bounded versioned envelope under Android `noBackupFilesDir`, using `AtomicFile` with file-descriptor sync and rollback-on-write-failure. Snapshot writes require `LuoDeviceIdentityStore.loadExisting`; they fail closed if the enrolled identity alias is missing or unavailable and never silently generate a replacement signer. The public read operation is intentionally named `readUnverified`: parsing the envelope does not authenticate it. The caller must pass the exact bytes/signature, authenticated device SPKI and pinned fingerprint to the Rust verifier, then compare the Rust-decoded snapshot generation with the envelope's untrusted generation field. The file itself is never an anti-rollback authority; a separately protected monotonic floor or independently witnessed checkpoint remains mandatory.

### Rust snapshot verifier JNI bridge (isolated Android probe)

The OpenMLS Android native probe now links the existing `luo_mail_cbor_spike` verifier as a path dependency rather than implementing a second CBOR parser. `LuoMailNativeProbe.nativeVerifyTrustSnapshot` accepts bounded byte arrays for the exact snapshot, DER signature, signer SPKI, expected signer fingerprint and expected account ID, plus a caller-supplied minimum generation. It invokes `verify_trust_state_snapshot` in Rust and returns the generation decoded from the authenticated CBOR payload; `-1` means any parse, key-binding, signature, account-binding, or generation-floor check failed. The untrusted generation field in the Android envelope is not passed as the floor.

The Android Emulator instrumentation test generates a non-exportable P-256 key in Android Keystore, signs the exact domain-separated transcript, normalizes the DER signature to low-S, and asks the native Rust verifier to authenticate a deterministic nine-field snapshot. Negative cases cover payload tampering, signer fingerprint substitution, account substitution, a generation floor above the signed snapshot, negative floors, and malformed signatures. This validates the Java/JNI/Rust boundary in the isolated probe only; it does not yet link the verifier into the production Luo Apps app module. The bridge uses a hand-written JNI function-table adapter and must receive independent memory-safety/ABI review before production adoption.

A caller-provided `minimum_generation` is only as trustworthy as its source. Supplying a value read from the same replaceable snapshot file does not prevent rollback. Production restore must obtain the floor from an independently protected hardware-backed anchor where available or a remote consistency witness, and must not silently downgrade when that source is unavailable.

## 13. Independent checkpoint witness quorum (experimental)

The isolated Rust verifier now defines a seven-field deterministic-CBOR witness receipt: version, immutable Account ID, exact checkpoint-payload SHA-256, checkpoint sequence, witness SPKI fingerprint, issue time, and expiry time. Each receipt is detached-signed by an independent P-256 witness key over the exact receipt bytes using the domain-separated `LUO-ACCOUNT-STATE-WITNESS-v1` transcript. The verifier accepts a caller-provided witness policy containing 1–16 distinct canonical P-256 SPKIs and an explicit threshold. Policy keys must come from authenticated client configuration or a separately verified policy update; they must never be trusted merely because they arrive alongside server-supplied receipts.

`verify_account_state_witness_quorum` checks every supplied receipt, requires all receipts to bind the same expected account, checkpoint hash and sequence, verifies each SPKI fingerprint and canonical low-S signature, rejects unpinned keys and duplicate witnesses, requires trusted time, rejects receipts issued more than five minutes in the future or already expired, and limits each receipt's issue-to-expiry interval to 24 hours. For example, a client policy can require two distinct signatures from three independently operated witnesses. The function returns the number of unique verified witnesses only after the full supplied set passes; one invalid or conflicting receipt fails the set closed. A composed `verify_account_state_checkpoint_with_witness_quorum` entry point first verifies the account-root signature, authenticated prior hash-chain tip and trusted timestamp, then derives the exact checkpoint hash itself and verifies the witness quorum against those verified fields. This reduces the risk that a caller accidentally passes unchecked checkpoint metadata to the quorum routine.

Tests cover a valid 2-of-3 quorum, duplicate signer rejection, conflicting checkpoint hashes, untrusted witness keys, expired receipts, invalid thresholds, and duplicate keys in the configured policy. Local strict validation currently reports 74 passing Rust tests, `cargo fmt --all -- --check` clean, and Clippy clean for the experimental verifier crate. These tests do not imply that independent witness services exist or are deployed.

**Deployment and security boundary:** this is a verifier primitive, not a transparency network. Production still needs independently operated witness services with separate administrative/control planes, authenticated and versioned witness-key policy distribution, key rotation/recovery, durable witness observations, consistency proofs or gossip to detect equivocation, privacy-preserving account lookup, reliable offline receipt refresh, and a fail-closed recovery policy when quorum cannot be reached. A quorum only resists compromise to the extent that the witness operators and their signing infrastructure are genuinely independent. The server must not be able to choose the client's witness keys or threshold. This experimental implementation is not yet wired into the Android JNI interface or production Luo Mail.

### Account-root-authorized witness policy (experimental)

To avoid leaving witness keys and threshold as unauthenticated caller configuration, the Rust spike now defines a version-1 eight-field deterministic-CBOR witness policy. It binds the immutable Account ID, exact next policy epoch, effective checkpoint sequence, issue time, quorum threshold, complete list of canonical P-256 witness SPKIs sorted by their SHA-256 fingerprints, and active-root fingerprint. The current authenticated account root signs the exact policy bytes using the `LUO-ACCOUNT-STATE-WITNESS-POLICY-v1` domain-separated transcript. Verification checks the immutable genesis Account ID, current active-root fingerprint, exact next policy epoch, nonzero trusted time and exact next-checkpoint effective sequence, future-skew bound, canonical sorted unique witness keys, and threshold bounds.

Clients must persist the accepted policy epoch and only apply a policy at or after its declared effective checkpoint sequence. The epoch floor must live in the authenticated trust state and be covered by the independent checkpoint/rollback mechanism; a valid old root signature alone does not make an old policy current. Root rotation must be resolved before policy verification, and the caller must provide the active root from its authenticated root-transition history. Local strict validation now reports 77 passing tests, with Rust formatting and Clippy clean for the experimental crate.

The current profile has no policy expiry or automated key-rotation distribution yet. Policy replacement, root recovery, multi-owner approval, key compromise response, and offline policy refresh remain to be specified and tested before deployment.

### Verified-policy API boundary

The composed checkpoint verifier now consumes a `VerifiedAccountStateWitnessPolicy` value rather than arbitrary caller-supplied witness keys and threshold. Its fields are private and it can only be created by `verify_account_state_witness_policy`, which validates the account-root signature, active-root fingerprint, exact next policy epoch, trusted time, and minimum effective checkpoint sequence. The composed verifier then checks that the policy belongs to the verified checkpoint's account and is effective at that checkpoint sequence before deriving the witness-key list and threshold itself. This makes the recommended path harder to misuse by accidentally passing unauthenticated server-provided keys. The lower-level quorum function remains available for protocol tests and specialized callers, but production callers should use the verified-policy and composed-checkpoint APIs.

### Trust snapshot v2: durable witness-policy rollback floor

The local Rust trust-state snapshot has moved to deterministic-CBOR version 2. In addition to the previous account/root/rotation/revocation/checkpoint state, it stores the accepted witness-policy epoch, the checkpoint sequence at which that policy becomes effective, and SHA-256 of the exact root-signed policy payload. `apply_verified_witness_policy` accepts only a `VerifiedAccountStateWitnessPolicy`, re-decodes and re-hashes the exact signed bytes, checks account binding and exact next epoch, requires the policy to become effective at exactly the next checkpoint, and increments the snapshot generation. A repeated or substituted policy is rejected.

Snapshot v2 rejects inconsistent policy metadata (an empty epoch must have zero effective sequence and zero policy hash; an initialized epoch must have both a nonzero effective sequence and nonzero exact-payload hash). The generation consistency floor now includes the witness-policy epoch. The verifier still accepts signed v1 snapshots for migration, but maps them to an empty policy floor (epoch zero); clients must authenticate and persist a fresh witness policy before relying on quorum validation. Re-encoding a migrated state produces v2. This is essential because a valid old policy signature must not become current again after restoring an old local snapshot.

The Android JNI instrumentation suite now constructs both a legacy v1 and a v2 snapshot, signs each with an Android Keystore P-256 key, and verifies the decoded generation and external rollback floor through Rust. This exercises the snapshot migration boundary at the Java/JNI/Rust interface as well as in Rust unit tests.

## 14. Challenge-bound trust-snapshot witness quorum (experimental)

A second witness receipt profile now protects the entire signed local trust snapshot, not only the account checkpoint. The twelve-field deterministic-CBOR receipt binds the immutable Account ID, a fresh 32-byte client challenge, SHA-256 of the exact snapshot bytes, trust-state generation, checkpoint sequence/hash, witness-policy epoch/hash, witness SPKI fingerprint, issue time and expiry. Each receipt is signed with the `LUO-TRUST-SNAPSHOT-WITNESS-v1` domain. The client verifies the Android/device snapshot signature first, then verifies that a threshold of distinct keys from the already verified account-root-authorized witness policy signed the exact same snapshot and all its generation/policy metadata.

The challenge nonce is mandatory and nonzero; clients must generate a fresh cryptographically random nonce for each witness query and send the request directly to independent witness operators. A receipt is valid for at most five minutes, must not be from the future, and must not be expired. This prevents an intermediary from replaying an old receipt for a previous snapshot or a previous challenge. Witness keys must be distinct from both the Android device signer and active account root key. Tests cover a valid 2-of-3 quorum, wrong/replayed challenge, stale snapshot substitution, duplicate witness, and exact generation/policy binding. The Rust spike currently has 82 passing tests, with formatting and Clippy clean.

**Important implementation boundary:** this is the client-side receipt verifier only. Independent witness services, their durable monotonic observation database, atomic “persist-before-sign” behavior, authenticated direct query transport, operator separation, and recovery when quorum is unavailable have not yet been built. A witness must refuse to sign a lower generation or a different snapshot at an already observed generation; otherwise the receipt format alone cannot stop a malicious or compromised witness from endorsing rollback. The next implementation stage is the witness-side monotonic observation state machine and durable service adapter, followed by JNI integration of this challenge-response flow. This remains experimental and is not production Luo Mail yet.

### Witness-side monotonic observation reducer (experimental)

The Rust spike also includes a pure witness-side observation reducer. It accepts only a `RootAuthorizedTrustSnapshot` produced after the exact snapshot bytes have passed both the enrolled-device signature and active-account-root authorization checks. Given the witness's previous head, it allows an identical snapshot at the same generation as an idempotent retry; rejects a lower generation, a different snapshot at the same generation (equivocation), and any skipped generation; and requires each next generation to represent exactly one monotonic transition among root rotation, device revocation, account checkpoint, or witness-policy update. It also checks the related root fingerprint, revoked-device set, checkpoint hash and policy hash invariants. Tests now cover first observation, idempotence, a one-step revocation, rollback, equivocation, generation gaps and multiple transitions hidden inside one generation. The experimental crate currently has 85 passing tests, with formatting and Clippy clean.

This reducer is not a durable witness service. Operators must persist the returned head atomically **before** signing a receipt, restore it safely after restart, and refuse to sign if persistence fails. The root-authorization verifier binds the snapshot's active-root fingerprint to the active root supplied by the authenticated root-transition history; witness services must still validate the underlying rotation/revocation/policy transition chain and checkpoint hash chain before accepting the opaque verified result. Durable database adapters, direct witness endpoints, service authentication, operational independence and disaster recovery remain unimplemented.


### Composed witness verification and Android JNI probe (experimental)

The Rust verifier now has a single composed entry point that accepts the exact device-signed snapshot, the exact account-root-signed witness-policy payload and signature, and a bounded deterministic-CBOR bundle of witness receipts. It first verifies the policy against the caller's authenticated genesis/active root and previous policy epoch, then verifies the exact snapshot and the independent challenge-bound witness quorum against the verified policy. Witness SPKIs in the bundle are not trusted merely because they are supplied by the server: every key must match a key pinned by the root-authorized policy. The bundle parser caps entry count and every payload, signature, and SPKI length.

An experimental JNI method has been added to the isolated Android native probe. It copies bounded Java byte arrays, rejects invalid scalar lengths and negative sequence/time inputs, invokes the composed Rust verifier, and returns only the verified snapshot generation (`-1` on failure). The Java declaration is in the probe application; this does not yet connect the production Luo Mail repository or UI. The caller must still provide independently authenticated account-root history, trusted time, a fresh challenge nonce, and a durable generation/policy floor. The native probe has not yet been confirmed by Android instrumentation CI for this change, and no production witness service, database-backed monotonic head, witness key operations, or network protocol is implemented.


The Android probe instrumentation suite now includes an end-to-end fixture for this JNI method. It creates a device signing key in Android Keystore, separate software P-256 account-root and three witness keys, sorts and pins the witness set by fingerprint, signs the policy and two challenge-bound receipts, and checks that the native verifier returns the exact generation. It also changes the challenge and tampers with the policy payload to confirm both cases fail closed. This remains an isolated test harness, not a production Luo Mail integration.


### Durable witness-side anti-rollback head (storage contract)

The Rust trust spike now exposes `WitnessSnapshotHeadStore` and `persist_verified_witness_snapshot`. A witness service must first cryptographically verify the submitted device-signed snapshot, then load its persisted account head, run the monotonic transition validator, and atomically compare-and-swap the new head using the expected prior `(generation, exact_snapshot_sha256)`. The head includes the active-root fingerprint, rotation and revocation counters, complete revoked-device set, checkpoint sequence/hash, and witness-policy epoch/effective sequence/hash. A witness receipt must not be signed until the CAS confirms a durable commit.

Same-generation/same-hash retries are idempotent. Lower generations, same-generation different hashes, skipped generations, invalid transition combinations, and CAS conflicts fail closed. On a conflict the service must reload the head, re-verify and revalidate the submitted transition; it must not blindly retry the old write. The contract deliberately leaves storage implementation to each independent witness operator: production implementations need a transactional database or equivalent durable conditional write, unique account-head constraint, backups and restore procedures that preserve monotonicity. A process-local mutex, cache, ordinary file overwrite, or one central service replicated without independent trust domains does not satisfy the contract.

The Rust tests use a deterministic in-memory fake only to exercise the CAS contract and conflict handling. This is not a deployed witness server, and it does not prove database durability, independent operator control, availability, or protection against an operator restoring its own database backup. Independent witnesses still need separately administered durable stores and clients must require the policy threshold.


### Account-root authorization of trust snapshots (mandatory witness gate)

A device-local signature proves that a snapshot was written by the enrolled local storage identity; it does not prove that the account owner authorized its active-root identity, revoked-device set, or account-level trust counters. Therefore, witness bootstrap and witness-head advancement now require two independent signatures over the exact same deterministic-CBOR snapshot bytes: (1) the enrolled device identity under `LUO-TRUST-SNAPSHOT-v1`, and (2) the currently authenticated active account root under `LUO-TRUST-SNAPSHOT-ROOT-AUTH-v1`. The verifier also requires the snapshot's active-root fingerprint to equal the active root supplied from the separately authenticated root-rotation history.

The Rust API returns an opaque `RootAuthorizedTrustSnapshot` only after both signatures pass. `persist_verified_witness_snapshot` and `validate_witness_snapshot_progress` now accept this stronger type, not the device-only wrapper. The composed JNI verifier also accepts the detached root signature and returns the opaque root-authorized result. A device-only signature or a signature from a different key is rejected. This is an additional owner-approval gate for each account-level trust snapshot; the active root private key must remain under the account owner's control and must not be placed on the witness service.

### Standalone account-trust verifier crate (validated extraction)

The account-trust verifier has been extracted into the dedicated workspace crate `luo_mail_account_trust` under `engine/luo-engine/crates/`. It contains the bounded deterministic-CBOR snapshot decoder, canonical P-256 SPKI and low-S DER signature validation, device snapshot authentication, and active-account-root authorization. It also now exposes an authenticated root-transition primitive: `AuthenticatedAccountRoot` anchors the immutable account ID to the genesis SPKI and advances only after the previous root signs the exact canonical transition bytes and the new root proves possession with a second signature. Rotation sequence must be exactly next, the active previous-root fingerprint must match, and the new-root fingerprint must match the supplied SPKI. Snapshot verification still returns an opaque `RootAuthorizedTrustSnapshot`; callers cannot construct that type directly.

The isolated Android JNI probe now has a separate entry point backed by this crate. Instrumentation coverage creates a real Android Keystore device key and a distinct account-root key, verifies the valid dual-signature case, and rejects device-key substitution, active-root mismatch, and altered snapshot bytes. The old device-only JNI method remains solely as a low-level storage-integrity probe and must not be used as account authorization or to advance a witness head.

This is a controlled extraction, not a completed account-trust lifecycle. The root-transition primitive is now wired into the production Android JNI boundary and replayed by the Kotlin history adapter, but authenticated durable root-history storage is still outstanding; callers must not treat a process-local `AuthenticatedAccountRoot` value as a persistent trust anchor. Witness-policy parsing and quorum receipt issuance remain separate from this verifier crate. The witness-head CAS contract has since been added to the production crate, while its durable database adapter and service are still outstanding. CI results must be evaluated against the exact current commit; earlier successful runs do not validate later changes.

### Android application bridge (integration milestone)

The standalone verifier now has a small production JNI crate, `luo_mail_account_trust_android`, separate from the OpenMLS probe. The Android app Gradle build invokes `cargo ndk` and packages its native library for `arm64-v8a`, `armeabi-v7a`, and `x86_64`. The Android CI workflow installs the matching Rust targets and NDK before running the app build.

The app-facing Java JNI class and Kotlin `LuoMailTrustVerifier` wrapper accept the exact stored snapshot, device signature, account-root signature, device SPKI, externally authenticated active-root SPKI, expected account ID, and an external minimum generation. The wrapper first checks the device fingerprint against the local enrolled Keystore identity, then requires Rust to verify both signatures, the account binding and active-root fingerprint; finally it compares the generation decoded from the signed CBOR with the untrusted local envelope generation. It returns failure on any mismatch.

The genesis-root Keystore prototype can now sign the root-authorization transcript, but this operation is explicitly valid only while the genesis root remains active. After rotation, authorization must come from the active root established by authenticated root-transition history. The app verifier does not infer that history from a local snapshot or trust a root key supplied by the snapshot.

The `LuoTrustSnapshotFileStore` now reads legacy version-1 device-only envelopes and writes version-2 envelopes that persist both the device signature and account-root authorization signature. `writeGenesisRootAuthorized` can create the second signature while the genesis root remains active; `writeRootAuthorized` accepts a detached signature from an externally authenticated active root. The app verifier now reads the persisted root signature and verifies the restored envelope through the production JNI bridge. Android unit tests, all ten emulator instrumentation tests, and the debug APK build passed after this change.

**Remaining integration gap:** version-2 persistence does not authenticate the active-root history by itself. After root rotation, callers must still obtain the active root from a separately authenticated transition chain. A remote witness service, durable remote monotonic generation floor, root recovery and multi-device enrollment/approval lifecycle remain outstanding. The Android bridge is an integrated verification primitive, not yet a complete multi-device account-trust lifecycle.



### Android root-history replay bridge

The production Android JNI boundary now exposes the same dual-signature root-transition verifier as the Rust trust crate. LuoMailRootRotationHistory replays a bounded history (maximum 256 records) from the caller-supplied immutable genesis SPKI, checks each transition against the currently active root and exact next sequence, and advances the active key only after the native verifier returns the expected sequence. Payload bytes are passed through unchanged; this layer does not decode/re-encode signed CBOR. It rejects oversized records, malformed signature bounds, invalid trusted time, sequence overflow, and any failed native transition.

This is a replay/verification adapter, not yet durable root-history storage or a rollback-resistant trust anchor. The genesis key and trusted time must come from independently authenticated state. The caller must persist and retrieve the exact transition records from a protected source and compare the resulting sequence/root against an external witness checkpoint before treating the returned root as current. Android CI run 48384667078 passed the Java/Kotlin debug unit-test task, Android API 35 instrumentation tests, native Android build, and debug APK packaging for the preceding JNI bridge commit. The new history adapter commit requires its own CI run before being considered validated.


### Monotonic root-rotation history timestamps

The Android JNI root-rotation verifier now receives the previously accepted signed issue timestamp in addition to the trusted current time and expected sequence. It rejects a transition whose signed issue time is earlier than the preceding accepted transition, and returns the verified issue timestamp only after both old-root authorization and new-root proof-of-possession succeed. Android history replay advances its local sequence only after the native verifier succeeds and carries the verified timestamp into the next transition. This prevents a correctly signed but time-regressing history from being silently replayed as an ordered current history. It does not replace an authenticated trusted clock or an external witness checkpoint; local timestamps alone are not anti-rollback state.


### Production verifier witness-head CAS contract

The standalone production verifier crate now defines a typed `WitnessHead`, a `WitnessHeadStore` transactional storage interface, and `advance_witness_head`. Only a `RootAuthorizedTrustSnapshot` returned by successful dual-signature verification can be submitted. The head binds the account ID, generation, exact snapshot hash, checkpoint sequence/hash, active-root fingerprint and rotation sequence, revocation sequence, the complete sorted revoked-device set and its domain-separated hash, and witness-policy epoch/hash/effective checkpoint. Each transition must preserve the previous revoked-device set as a subset of the next set: a newer sequence permits adding revocations, never removing one. PostgreSQL persists the exact set as a bounded canonical byte sequence; legacy rows without this field fail closed and require authenticated rebootstrap before further advancement.

The transition function accepts exact same-generation/same-hash retries idempotently; rejects same-generation equivocation, skipped generations, checkpoint rollback or same-sequence hash changes, root changes without a newer rotation, revocation rollback, and witness-policy rollback or mutation without an epoch change; and reports a compare-and-swap conflict instead of blindly retrying. The storage trait is a contract, not a deployed database implementation: each independent witness operator still needs a durable transactional backend with a unique account head, restore protections, independent administration, and signed receipts issued only after durable CAS success. A memory fake in unit tests validates the state-machine semantics only; it is not evidence of production persistence or multi-witness availability.


A PostgreSQL schema draft now exists at `engine/luo-engine/migrations/0001_luo_mail_witness_heads.sql`. It enforces one head per account and fixed 32-byte cryptographic digests, and uses `NUMERIC(20,0)` so persisted unsigned 64-bit counters do not overflow PostgreSQL's signed `BIGINT`. This is a migration/schema artifact only: no network service, database connection pool, transaction implementation, operator deployment, or receipt-signing endpoint has been connected yet. The production adapter must implement load plus conditional insert/update in one database transaction and must not emit a witness receipt until commit is durable.


A second PostgreSQL migration, `0002_luo_mail_witness_head_cas.sql`, now adds an atomic conditional insert/update function. Initial enrollment accepts generation 1 only; subsequent writes require the exact expected generation and snapshot hash and a next generation of exactly +1. The SQL predicate independently enforces monotonic checkpoint, root, revocation, and witness-policy fields while the Rust layer verifies the cryptographic snapshot and external history. The function returns false on a stale CAS token or competing initial insert. This is still an unexecuted migration artifact: it has not been applied to a PostgreSQL instance, exercised under concurrent transactions, or connected to a receipt-signing service. The witness must sign a receipt only after the surrounding transaction has committed durably.


### PostgreSQL adapter implementation and local verification

The `luo_mail_witness_postgres` workspace crate now implements `WitnessHeadStore` using a PostgreSQL client protected by a process mutex and database transactions. Existing heads are selected `FOR UPDATE`; updates compare the full expected in-memory head and then use the expected generation plus exact snapshot digest as the SQL CAS token. Initial enrollment is a conditional insert at generation 1. The adapter parses unsigned 64-bit counters from PostgreSQL `NUMERIC` text to avoid signed-`BIGINT` overflow, rejects malformed digest lengths, and requires `sslmode=require` with a native-TLS connector that validates the certificate chain and hostname. Schema application is explicit through `apply_migrations()`, not automatic at service startup.

Local verification on the repository checkout: workspace `cargo fmt --all -- --check` passed; `cargo test -p luo_mail_witness_postgres` passed (2 unit tests); `cargo test -p luo_mail_account_trust` passed (10 unit tests). These tests compile the adapter and exercise its pure transition validation, but they do not connect to a live PostgreSQL server, execute the migrations, test crash durability, or exercise concurrent database transactions. No CI run has yet been confirmed for the latest commit. The HTTP witness service, independent witness receipt signing, quorum protocol, and deployment remain outstanding.


### Durable monotonic revocation history

The witness head now stores both the domain-separated SHA-256 digest and the complete sorted set of revoked 32-byte device signing-key SPKI fingerprints. Each accepted transition must preserve the previous set as a subset of the next set, even when the revocation sequence increases. A newer revocation sequence can add revoked devices; it can never resurrect one by omission. The PostgreSQL adapter serializes this set as a bounded canonical byte sequence, rejects unsorted, duplicate, oversized, malformed, or digest-mismatched data, and verifies the replacement digest before every CAS. The HTTP attestation boundary also rejects a request when the authenticated submitter's fingerprint appears in the root-authorized snapshot's revoked set, before attempting challenge consumption or receipt signing.

Migrations `0006_luo_mail_witness_revoked_device_set.sql` and `0007_luo_mail_witness_revocation_cas.sql` add the durable set and apply the same monotonic subset rule to the database-side CAS function. Migration `0008_luo_mail_witness_restrict_cas_function.sql` revokes PUBLIC execution of that privileged helper; the production service uses the Rust transaction adapter, and any direct database-function grant must be an explicit DBA decision. Existing rows are deliberately left with a NULL set because their prior digest cannot be reversed into the original device IDs. Such rows fail closed during head loading and require an operator-controlled rebootstrap from an independently authenticated root-authorized snapshot; silently treating them as an empty set would be unsafe. Tests cover attempted resurrection, valid additions, canonical encoding, and legacy NULL handling.


### Challenge-bound witness-head receipts

The production trust crate now defines a version-1 deterministic-CBOR witness-head receipt with ten authenticated fields: account ID, generation, exact snapshot SHA-256, checkpoint sequence/hash, witness SPKI fingerprint, issue/expiry times, and a 32-byte request challenge. Receipts are domain-separated under `LUO-WITNESS-HEAD-RECEIPT-v1`, signed with P-256 ECDSA in canonical low-S DER, and limited to a ten-minute validity window. Client verification requires an independently pinned witness SPKI, the exact expected head values, a fresh challenge, trusted time, and a valid signature; altered payloads, wrong challenges, unknown signers, and expired receipts fail closed.

The PostgreSQL adapter now exposes `advance_and_sign_receipt`. It calls the monotonic state machine, waits for the CAS transaction to commit, reads the committed head back, confirms the exact candidate generation and snapshot digest, and only then signs the receipt. A concurrent head change causes a fail-closed error instead of a receipt. The signing key is injected by the service and must live in an HSM or managed secret boundary, never in the database. The low-level receipt signer is a primitive; production request handlers should use the post-commit adapter method rather than signing arbitrary caller-supplied heads.

Local verification after these additions: `cargo fmt --all -- --check` passed; `cargo test -p luo_mail_witness_postgres` passed (2 tests); `cargo test -p luo_mail_account_trust` passed (12 tests, including valid challenge verification, wrong-challenge rejection, expiry rejection, and payload-tamper rejection). These are local Rust tests; live PostgreSQL migration/concurrency testing, CI, HTTP service deployment, and independent witness quorum remain outstanding.


### Server-issued, account-bound, single-use witness challenges

The PostgreSQL adapter now separates challenge issuance from consumption. The service must generate a 32-byte challenge using an operating-system cryptographically secure random number generator, persist it with `issue_challenge()` for the authenticated account, and only then return it to the client. Migration `0004_luo_mail_witness_issue_then_consume.sql` changes `consumed_at` to nullable: NULL means issued but unused; first successful consumption atomically sets the timestamp.

Consumption uses one conditional database UPDATE matching the challenge bytes, account ID, exact issue and expiry timestamps, and the unconsumed state. Thus an unknown challenge, challenge belonging to another account, altered timestamps, or concurrent replay cannot win more than once. Trusted server time rejects expired challenges and issue times more than five minutes in the future; challenge lifetime is capped at ten minutes. A consumed challenge remains burned even if the subsequent witness-head CAS conflicts or the process stops, so clients must request a fresh challenge.

The database adapter does not itself generate randomness or authenticate users. The future HTTP service must authenticate the caller, resolve account/device trust context from server-controlled authenticated state, rate-limit issuance, generate the challenge with a CSPRNG, persist before response, and avoid trusting account IDs, device keys, root keys, or generation floors supplied only by the request. Live PostgreSQL tests are still required for account binding, unique issuance, simultaneous consumption, expired challenges, crash behavior, and no receipt on CAS conflict.
