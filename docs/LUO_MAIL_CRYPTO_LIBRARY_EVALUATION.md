# Luo Mail — Cryptographic Protocol and Library Evaluation

**Status:** provisional engineering recommendation; no production cryptographic integration approved
**Date:** 2026-12-08
**Scope:** evaluate a maintainable end-to-end messaging protocol foundation for Android API 26–35 and the Luo Rust workspace

## Executive decision

**Preferred candidate for an integration spike: stable OpenMLS 0.9.2, implementing IETF MLS 1.0 (RFC 9420).**

This is a candidate, not a final production approval. Do not create account-root keys, message keys, or production network handshakes until the exact dependency versions, cryptographic provider, storage provider, Android native build, and application authentication/delivery architecture have been reviewed and tested.

Reasons:
- MLS is an IETF Standards Track protocol designed for asynchronous group key establishment from two participants through large groups, with forward secrecy and post-compromise security when its update/commit rules are followed.
- OpenMLS is a Rust implementation of RFC 9420, licensed MIT, and fits the existing Rust workspace direction.
- Important release status: crates.io currently lists 0.9.2 as the latest stable OpenMLS release. The 0.10.0 line is currently only 0.10.0-rc.1 (a release candidate), despite the 0.10.0 changelog heading dated 2026-11-23. Do not use the release candidate as the initial production baseline. Re-evaluate it only after a stable release and fresh advisory review.
- OpenMLS documents Android Rust targets (including aarch64 and armv7), but explicitly classifies them as **built on CI, not tested/supported platforms**. Luo must add its own Android device/emulator integration tests before production use.

## Candidate comparison

| Candidate | Strengths | Material constraints | Decision |
|---|---|---|---|
| OpenMLS | RFC 9420 MLS implementation in Rust; MIT; supports standard MLS ciphersuites; Android target builds documented | Android targets are not tested/supported by upstream; application must provide crypto provider, storage, Authentication Service and Delivery Service; audit excluded crypto/storage providers and production delivery integration | Preferred spike |
| Signal libsignal | Signal Protocol implementation with Double Ratchet; Java/Android bindings and published Android artifacts | AGPLv3; upstream explicitly says external use is unsupported and APIs/bridge layers may change without notice; JDK 21 is its officially supported Android build JDK | Do not select without legal and maintenance review |
| Matrix vodozemac | Maintained Rust implementation of Olm/Megolm; current Matrix ecosystem use | Different protocol and account/device model; integration would require adapting its lifecycle and transport semantics to Luo's own account trust and delivery system | Keep as a comparative reference, not primary candidate |

## OpenMLS security review — important limitations

OpenMLS underwent an independent SRLabs security assessment, published 2026-05-27. The report identified eight findings: one high, three medium, two low and two informational. The maintainers report that the findings were remediated in OpenMLS 0.8.1 and 0.7.3, with one low-severity item acknowledged / still in progress at the time of the report. The report is not a guarantee that later versions are vulnerability-free.

The audit scope did **not** include the cryptographic providers, storage providers, proof-of-concept messaging client, or a production MLS Delivery Service. Luo remains responsible for these components and their security review.

OpenMLS published additional security advisories during 2026, including findings involving tree membership, ratchet advancement, malformed nested extensions and pre-authentication decoding. Before pinning any release, inspect every advisory's affected and patched version ranges and verify the chosen dependency version is outside all affected ranges. Keep dependency updates and advisory monitoring in CI.

### Security-advisory baseline and application-side defenses

The public advisories reviewed for this evaluation show why a version floor and input/state handling matter:

| Advisory | Impact class | Affected range | Published fix |
|---|---|---|---|
| GHSA-94v4-rg25-x625 | Removed members could reappear after certain external commits | 0.5.0–0.8.2; 0.9.0–0.9.1 | 0.8.3 / 0.9.2 |
| GHSA-p276-g3f3-wwgh | Rejected private messages could advance a sender ratchet and block later messages | before 0.8.3; 0.9.0–0.9.1 | 0.8.3 / 0.9.2 |
| GHSA-gc79-23g3-8g52 | Deeply nested invalid extensions could cause unbounded recursion / process abort | before 0.8.2; 0.9.0 | 0.8.2 / 0.9.1 |
| GHSA-w62v-gv48-63rh | Quadratic pre-authentication extension duplicate detection could enable CPU exhaustion | before 0.9.0 | 0.9.0 |
| GHSA-rrmv-c79f-cf5r | Crafted byte input could trigger an out-of-bounds panic during parsing | releases through 0.8.1 | 0.9.0 |
| GHSA-8x3w-qj7j-gqhf | Truncated/empty authentication tags could be accepted | before 0.7.2 | 0.7.2 / 0.8.0 |

The candidate release must be newer than every applicable patched version and must be rechecked against the complete advisory list immediately before pinning. A version floor is not a substitute for checking the exact release's dependency tree and security notices.

Luo's parser boundary must impose a strict maximum serialized MLS message size, per-account request rate limits, bounded concurrent decode work, and bounded attachment sizes **before** passing untrusted bytes into MLS decoding. Do not enable external commits, custom extensions, or proposal types unless the product requires them and their authorization/state behavior has dedicated tests.

The MLS storage provider is security-critical. Message processing, ratchet advancement, staged commits, merge, and persistence must have a crash-safe transaction model. A storage failure must not be converted into success, and retry logic must not silently re-use or skip a message key.

### Crypto-provider decision is still open

OpenMLS documents two upstream providers:
- **RustCrypto provider:** the documented default/go-to provider, based on established Rust crypto crates including hpke-rs, sha2, p256, x25519-dalek, ed25519-dalek, aes-gcm and chacha20poly1305. This is the first provider to evaluate in the Android integration spike, not a claim that the provider itself has passed the SRLabs OpenMLS audit.
- **Libcrux provider:** backed by the higher-assurance libcrux project and supports a narrower ciphersuite set. However, libcrux currently describes itself as pre-release (crates below 0.1) and asks production users to contact maintainers before adoption. It also has platform/architecture constraints. Do not select it for production until maintainers confirm production suitability and Android ABI coverage.

The SRLabs assessment explicitly excluded both OpenMLS crypto providers. The selected provider therefore needs its own dependency audit, platform tests, side-channel and memory-handling review, and independent assessment. Do not implement a custom OpenMlsCrypto provider in Luo.
### Stable crate family for the initial spike

Use exact, mutually compatible stable crate versions rather than mixing release candidates:
- openmls = 0.9.2
- openmls_basic_credential = 0.6.0
- openmls_rust_crypto = 0.6.0
- openmls_traits = 0.6.0
- openmls_memory_storage = 0.6.0 for host-only tests; it is not a production persistence choice
- openmls_sqlite_storage = 0.3.0 is a candidate to evaluate, not yet approved for Luo's transactional outbox/state requirements

Commit the generated Cargo.lock and use --locked in CI. Recheck compatibility and advisories before updating any member of this crate family.
## Cipher suite policy

1. Begin interoperability and Android performance tests with one RFC 9420 registered ciphersuite supported by the selected OpenMLS release.
2. Do not advertise or silently negotiate an unsupported suite.
3. Do not enable draft post-quantum suites in production merely because the library exposes a feature flag.
4. The MLS post-quantum ciphersuite document is still an Internet-Draft as of 2026-12-08; its IESG evaluation is ongoing and it is not yet a published RFC. OpenMLS marks the relevant suites behind a draft feature flag and its changelog warns that code points and derivations can change.
5. Re-evaluate hybrid ML-KEM suites after the IETF document is published, stable code points are registered, the selected provider is reviewed, and interoperability vectors are available. Prefer a reviewed hybrid suite over a home-grown hybrid composition where a standardized option is available.
6. "Post-quantum confidentiality" with classical signatures is not full post-quantum authentication. The draft explicitly distinguishes these properties. Luo must describe its protection accurately.

## Required architecture around MLS

MLS does not provide Luo's complete messaging product or production delivery infrastructure.

- **Authentication Service (AS):** binds MLS credentials to the already verified Luo account/device trust state. Handles must never be accepted as proof of identity.
- **Delivery Service (DS):** routes MLS messages and Welcome/commit material. Luo should design this as an untrusted, authenticated store-and-forward service. It may store opaque MLS ciphertext and minimal routing/expiry metadata, but must not receive plaintext or message secrets.
- **Offline delivery:** when the recipient is offline, retain ciphertext in a bounded queue and send a non-sensitive wake-up hint when possible. Delivery occurs after reconnection; internet access alone does not prove direct peer reachability. Push delivery is a best-effort wake-up mechanism, not the trust authority.
- **State persistence:** MLS group state and ratchets must be committed atomically with message processing. A crash between advancing protocol state and persisting it can cause message loss, replay or desynchronization. Storage must be encrypted at rest and have explicit rollback/corruption behavior.
- **Multi-device:** model each enrolled device as a separately authenticated MLS client/leaf, with explicit device add/remove, state synchronization and key-update policy. Device enrollment still depends on Luo's separately reviewed account-root trust protocol.
- **One-to-one chats:** represent a direct conversation as an MLS group with two authenticated clients, while retaining the ability to add more participants only through explicit group operations.
- **Transport:** protect network sessions with standard authenticated transport (e.g. TLS 1.3) and bind the MLS application/session context to the authenticated endpoint and message metadata. Transport security is defense in depth, not a replacement for E2EE.
- **Metadata:** E2EE does not automatically hide sender/recipient routing, timing, message size, IP addresses, or push-token metadata. Minimize and document these separately.

## Integration gates

Do not ship an implementation until all gates pass:

1. Pin a reviewed OpenMLS release and every transitive dependency in a committed Cargo.lock; make CI use --locked and inspect all security advisories and licenses.
2. Select one supported RFC 9420 ciphersuite and one audited/maintained crypto provider. Do not enable debug features that expose secrets.
3. Build native libraries for every ABI Luo supports (at minimum arm64-v8a; decide explicitly whether armeabi-v7a is supported) using the pinned Rust toolchain and Android NDK.
4. Add instrumentation tests on Android API 26 and a current Android release, not only host-JVM tests.
5. Implement a narrowly scoped JNI boundary. Never expose raw root or epoch secrets to Kotlin/UI, logs, crash reports or analytics.
6. Design crash-safe encrypted storage for MLS state, including atomic transactions and recovery from interrupted commits.
7. Build a two-client integration harness covering initial key packages, group creation, Welcome, message encrypt/decrypt, offline queue, reconnect, duplicate delivery, out-of-order messages, concurrent sends, restart, clock skew, device addition/removal, revocation, and corrupted/rolled-back storage.
8. Test malformed message parsing, resource limits, fuzzing, dependency scanning, deterministic vectors and cross-version interoperability.
9. Review AS/DS threat models, credential validation, anti-rollback, state consistency, metadata leakage, spam/DoS controls and backup behavior.
10. Obtain independent review of Luo's application integration and operational services before enabling production messaging.

## Explicit non-goals

- Do not invent a proprietary cipher, key exchange, KDF, ratchet, signature scheme or "stronger than all encryption" claim.
- Do not claim MLS itself provides delivery, account identity, push notifications, key recovery or metadata privacy.
- Do not treat a local device challenge or self-signed device record as account authentication.
- Do not promise immediate background delivery while a device is offline or Android prevents background execution.

## Primary references

- MLS 1.0, RFC 9420: https://www.rfc-editor.org/rfc/rfc9420
- OpenMLS repository and platform/feature documentation: https://github.com/openmls/openmls
- OpenMLS changelog (0.10.0 is currently a release-candidate line): https://github.com/openmls/openmls/blob/main/CHANGELOG.md
- OpenMLS independent SRLabs assessment: https://blog.openmls.tech/SRL-OpenMLS_security_assurance_assessment.pdf
- OpenMLS audit summary: https://blog.openmls.tech/posts/2026-05-27-independent-audit/
- OpenMLS security advisories: https://github.com/openmls/openmls/security/advisories
- MLS post-quantum cipher-suite Internet-Draft: https://datatracker.ietf.org/doc/draft-ietf-mls-pq-ciphersuites/
- Signal libsignal repository and license: https://github.com/signalapp/libsignal
- Matrix vodozemac: https://github.com/matrix-org/vodozemac
