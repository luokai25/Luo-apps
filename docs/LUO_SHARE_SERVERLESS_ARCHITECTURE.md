# Luo Share — Serverless Peer-to-Peer Architecture

**Status:** architecture decision for implementation; not a claim that internet P2P or transfers are already operational.
**Scope:** Luo Share and the shared Luo device-identity layer used by Luo Mail.
**Policy:** no third-party file relay, no cloud object storage, and no mandatory central mailbox or transfer server.

## 1. Product decision

Luo Share is a peer-to-peer transfer system. File bytes move directly from the sender device to the receiver device. A third-party service must never be required to store, proxy, or relay file contents.

The same device identity and trust primitives used by Luo Mail should be shared by Luo Share:
- the existing per-installation P-256 signing identity in Android Keystore;
- the device ID and public-key fingerprint derived from the canonical public-key encoding;
- fresh, session-bound proof of possession;
- strict replay prevention and key-change warnings;
- explicit user confirmation before trusting a new peer.

Luo Share must not treat a Luo handle, QR code, IP address, Bluetooth pairing, or discovery result as proof of identity. Discovery finds a candidate; cryptographic verification establishes the peer.

## 2. What is reused from Luo Mail — and what is not

### Reusable implementation primitives

The current Luo Mail code already contains useful local primitives:
- `LuoDeviceIdentityStore`: non-exportable P-256 signing key and stable device fingerprint;
- `LuoDevicePublicKeyBinding`: strict P-256 SPKI validation and device-ID binding;
- `LuoDeviceChallenge`: bounded, expiring proof-of-possession challenges;
- `LuoDeviceChallengeReplayStore`: encrypted, atomic, device-local one-time challenge ledger;
- `LuoAccountIdentity` and `LuoAccountRootKeyStore`: account-root foundations, subject to their documented lifecycle limitations.

Luo Share should consume these through a narrow shared identity API. It must not create a second unrelated device key merely for file sharing.

### Not yet reusable as production networking

The current Luo Mail architecture and code do **not** establish that these systems are production-ready:
- account-root enrollment, recovery, rotation and revocation remain incomplete;
- OpenMLS is an isolated integration probe, not connected to the Mail runtime;
- witness/discovery service designs are not the same thing as a serverless transport;
- signed presence and global peer discovery are not implemented.

Do not copy the witness service or assume MLS is an already-working transfer handshake. Luo Share's transport security requires its own reviewed, session-bound protocol.

## 3. Serverless transport hierarchy

### A. Nearby — fully serverless

Use the best available direct local transport:
1. Existing Wi-Fi/LAN: QR invitation carries a short-lived session and the receiver's private-LAN endpoint; mDNS may advertise a temporary service on the local link.
2. Wi-Fi Direct: use when devices are not on the same Wi-Fi network and supported by both devices.
3. Wi-Fi Aware: optional capability where both Android devices and hardware support it.
4. Bluetooth Classic RFCOMM: fallback for lower-throughput direct transfer; BLE is for discovery/control only unless throughput testing proves otherwise.

No account on a cloud service, relay, object store or internet connection is required for these nearby paths. The UI must report which direct transport was selected and its measured speed.

### B. Anywhere — direct internet P2P, no relay

Try direct routes in this order:
1. Globally reachable IPv6 when both peers and their networks support it.
2. Existing direct IPv4/IPv6 route when one peer is publicly reachable and firewall policy permits it.
3. Peer-to-peer NAT traversal/hole punching when both networks permit it. Candidate exchange may use a signed invitation shared out-of-band or a non-relaying discovery mechanism; any STUN-like address-discovery helper, if later accepted, may reveal mapped addresses but must never carry file data.
4. If a direct route cannot be established, stop and show that the network blocks direct P2P. Offer Nearby/Bluetooth or retry on another network.

**No TURN, no hosted relay, no encrypted object-store fallback, and no silent upload.** If a future implementation cannot connect without a relay, it must fail honestly rather than upload the file elsewhere.

A strict zero-service mode is possible for nearby transfers and for internet peers with a known reachable endpoint exchanged out-of-band. General-purpose discovery across arbitrary NATs cannot be guaranteed without some rendezvous/address-discovery mechanism or an already reachable peer. This is a network constraint, not an application bug.

## 4. Shared trust model with Luo Mail

A peer record should bind:
- protocol version and domain separator;
- stable device ID;
- canonical P-256 SPKI and its SHA-256 fingerprint;
- optional account ID and account-root enrollment evidence when that feature is fully implemented;
- observed peer capabilities and last successful verification time.

The device private key never leaves Android Keystore. The invitation secret is random, short-lived and single-use. Every handshake proof binds both peer identities, both ephemeral session keys/nonces, the invitation/session ID, negotiated transport, protocol version and the TLS 1.3 exporter from the exact connection.

A peer's first-use fingerprint must be shown for verification. A changed key, missing enrollment evidence, expired identity, replay, mismatched SAS or failed proof blocks the transfer. A QR code is only an invitation carrier; scanning never starts a transfer.

Do not persist an unverified peer as trusted. Do not automatically trust every device that shares the same account handle.

## 5. Direct connection security

Keep the current security-review gates:
- TLS 1.3 only; no downgrade and no 0-RTT;
- ephemeral receiver certificate and exact DER leaf-certificate SHA-256 pin;
- prove that the selected TLS provider's exporter is the RFC 8446 TLS 1.3 exporter;
- bind the handshake transcript to both Luo device identities and the exact session;
- role-separated, constant-time verified proofs;
- matching short authentication string displayed on both devices;
- explicit sender and receiver confirmation;
- separate receiver approval for the file offer;
- single-use invitation and bounded attempt count;
- fail closed on timeout, network change, process death or key invalidation.

The existing pairing appendix remains a draft until an independent review and two-device tests pass. Do not implement a home-grown cryptographic construction.

## 6. Transfer protocol

All transports use one shared stream abstraction:
- bounded 64 KiB chunks;
- explicit transfer ID, item index and monotonically increasing offset;
- per-chunk acknowledgement and incremental SHA-256;
- final byte-count and digest verification;
- bounded frame lengths checked before allocation;
- receiver-owned destination and filename conflict policy;
- SAF-backed source and destination streams;
- atomic staging and publish only after integrity verification;
- resume only after a fresh authenticated session and validation of staged bytes;
- cancellation, process-death cleanup and no silent overwrite.

There is no arbitrary application file-size ceiling. Real limits are free storage, provider behavior, filesystem limits, OS execution limits and transport reliability.

## 7. Discovery without a central directory

- Nearby discovery: mDNS/NSD and temporary local advertisements; QR remains the deterministic fallback.
- Out-of-band remote discovery: QR, link or invitation exchanged through a channel the user already controls.
- Optional peer-assisted discovery: a previously verified online Luo device may advertise signed, expiring endpoint hints for another device, but it must not proxy file data and must not be required for direct transfers.
- A DHT or public bootstrap list is not automatically "serverless"; it introduces bootstrap dependencies and metadata exposure. It must be a separate, opt-in design with threat-model review.

Discovery hints are untrusted and short-lived. Every candidate is authenticated by the direct peer handshake.

## 8. Android lifecycle and network changes

- Bind sockets to the selected Android Network when appropriate.
- Re-evaluate routes after Wi-Fi/cellular changes; never continue using stale endpoints.
- Foreground service only while an active user-approved transfer requires it, with correct Android notification behavior.
- WorkManager may retry deferred discovery but is not a real-time delivery guarantee.
- Keep the app usable on API 26 through current Android; permission handling must branch by platform version.
- No background listener is enabled until local-network exposure, battery use and lifecycle behavior have been audited.

## 9. Delivery phases and gates

1. **Shared identity API:** safely expose Mail's existing device ID, SPKI, fingerprint and domain-separated signing operation to Mail and Share without exporting private keys.
2. **Nearby direct transfer:** same-LAN QR pairing, reviewed TLS 1.3 handshake, SAS, receiver approval, framed streaming and two-device tests.
3. **Resilience:** durable transfer state, verified resume, network-switch handling and device-vendor test matrix.
4. **Direct offline alternatives:** Wi-Fi Direct and Bluetooth Classic adapters behind the same transport interface.
5. **Direct internet P2P:** IPv6 and direct IPv4 first; evaluate NAT traversal without TURN or file relays. Publish clear network compatibility results.
6. **Shared Luo trust:** integrate account-root enrollment/revocation evidence only after the Luo Mail trust protocol is implemented and reviewed.

A transport is not marked available until it passes real two-device tests. A release must never describe internet transfer as universal or guaranteed.

## 10. Explicit non-goals

- Third-party file relays, TURN relays or cloud object storage for transfer payloads.
- Mandatory central transfer server or central mailbox.
- Treating public IP addresses, handles, QR codes or discovery records as identity.
- Claiming arbitrary NAT traversal always succeeds.
- Copying experimental MLS or witness-service code into Luo Share.
- Starting transfer merely because a QR code was scanned.
