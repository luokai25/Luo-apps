# Luo Share — Direct P2P and Bluetooth roadmap

This document extends the local-network-only v1 design in `LUO_SHARE_PROTOCOL_V1.md`. It does not weaken its security requirements.

## Product decision

Luo Share transfers file bytes directly between Luo devices. **No third-party file relay, TURN relay, cloud object storage or hosted file proxy is part of Luo Share.** If a direct connection cannot be established, the transfer must fail clearly and offer a nearby alternative. The app must never silently upload files.

The practical maximum file size is determined by free storage, filesystem/provider behavior, Android execution rules, battery and transport reliability—not an arbitrary app-level byte ceiling.

## Shared Luo identity

Luo Share reuses the same per-device P-256 signing identity stored in Android Keystore and already used by Luo Mail. Device ID is derived from the canonical public-key SPKI fingerprint. The private key never leaves Keystore.

The shared identity API proves possession of a device key; it does not by itself establish account enrollment, recovery, revocation or trust. Mail's account-root lifecycle must be completed and reviewed before account-level trust is treated as production-ready. A QR, IP address, discovery result or account handle is never proof of peer identity.

## Transport selection

### Nearby: QR + local network

- QR is a short-lived invitation carrier; it is not a trust decision and scanning does not start a transfer.
- Keep the v1 security invariants: TLS 1.3 only, certificate fingerprint pinning, reviewed pairing proof, matching short authentication string, explicit confirmation on both devices and receiver approval.
- Prefer direct local Wi-Fi/LAN for bulk data.
- Same-LAN discovery may use mDNS/NSD as an optional convenience. QR remains the deterministic bootstrap.

### Nearby: Wi-Fi Direct / Wi-Fi Aware

- Evaluate Wi-Fi Direct for devices not connected to the same access point.
- Evaluate Wi-Fi Aware only when both devices and Android versions support it.
- Keep each transport behind the same authenticated framed-stream interface.
- Test Android vendor behavior and lifecycle before advertising support.

### Nearby: Bluetooth fallback

- Evaluate Bluetooth Classic RFCOMM for direct bulk streams; BLE is discovery/control only unless real throughput tests prove otherwise.
- Handle Android 12+ nearby-device permissions and older-version permission differences explicitly.
- OS Bluetooth pairing is not Luo identity verification. Bind the session to the same invitation and user-confirmed authentication code.
- Display measured throughput and permit cancellation. No internet is required.

### Anywhere: direct internet P2P, no relay

Try direct connectivity in this order:
1. Globally reachable IPv6 when both peers and their firewalls permit it.
2. A directly reachable IPv4/IPv6 endpoint exchanged out-of-band.
3. Peer-to-peer NAT traversal only if it can be implemented without a file relay and passes security/privacy review.

A helper used solely to discover mapped addresses, if ever accepted, must not carry file data and must be optional. Strict no-service mode must support peers that exchange reachable endpoints directly.

CGNAT, symmetric NAT, carrier firewalls and restrictive routers can make direct connectivity impossible. In that case, stop and explain the network limitation; offer LAN/Wi-Fi Direct/Bluetooth or retry on another network. Do not add TURN or any fallback that proxies file bytes.

**Important:** universal remote discovery and guaranteed connectivity across arbitrary NATs cannot be promised with zero rendezvous infrastructure and no relay. Luo Share will prefer privacy and honest failure over a hidden external dependency.

## Common transfer engine

- One framed stream abstraction for LAN, Wi-Fi Direct/Aware, Bluetooth and direct internet sockets.
- Bounded 64 KiB chunks, sequential offsets, acknowledgements and incremental SHA-256.
- Resume only after fresh peer authentication and validation of staged bytes and metadata.
- SAF-backed source and destination streams; no filesystem-path assumptions.
- Receiver-owned filenames and conflict handling. Never overwrite silently.
- Cancellation and process-death cleanup are scoped to Luo Share temporary data.
- No arbitrary fixed app-level file-size ceiling; enforce overflow-safe counters and actual storage/provider constraints.

## Delivery order and gates

1. Shared Luo Mail/Share device-identity API and instrumented proof tests.
2. Same-LAN QR invitation and reviewed TLS 1.3 pairing.
3. Two-device authenticated transfer with SAS, receiver approval, framed streaming and SHA-256.
4. Interruption handling, verified resume and durable local history.
5. Wi-Fi Direct/Aware and Bluetooth Classic adapters, each tested on multiple Android vendors.
6. Direct internet IPv6/IPv4 and optional no-payload NAT traversal, with a published compatibility matrix.
7. Desktop clients using the same documented identity and transfer protocol.

Do not label a transport available until it passes real two-device tests. Do not claim worldwide transfer is universal. No release may silently use a relay.

## LAN address discovery foundation

The Android implementation now exposes a discovery-only helper for the active default network:

- It accepts only Wi-Fi or Ethernet transports; cellular and VPN default networks are rejected.
- It considers RFC 1918 private IPv4 and IPv6 Unique Local Addresses (ULA) only.
- It rejects IPv4 link-local (169.254/16), IPv6 link-local (until scoped endpoints are supported), loopback, unspecified, multicast and public addresses.
- It returns the selected Android `Network` object and the exact `InetAddress` with each candidate so a future listener/client can use that network's socket factory and bind to the same network explicitly.
- IPv6 link-local addresses are intentionally not advertised yet because the current invitation endpoint format has no interface scope identifier.

This helper does not open a listener, advertise an invitation, connect to peers, or transfer data. The next gate is a reviewed TLS 1.3 pairing implementation before any receiver socket is exposed.
