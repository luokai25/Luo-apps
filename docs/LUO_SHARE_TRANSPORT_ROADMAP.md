# Luo Share — Bluetooth and worldwide transfer roadmap

This document extends the local-network-only v1 design in `LUO_SHARE_PROTOCOL_V1.md`. It does not silently change or weaken that protocol.

## Product target

Luo Share should move arbitrary file bytes between supported phones without an arbitrary product-imposed file-size ceiling. The practical maximum is determined by free storage, filesystem/provider behavior, Android background-execution rules, battery, transport throughput and any explicitly disclosed service quota.

The first supported device pair is Android-to-Android. iOS and desktop support require separate clients; remote browser-based receive can be evaluated independently, but browser permissions and file-system APIs differ.

## Transport selection

### Nearby: QR + local network

- QR is the invitation bootstrap and carries only short-lived session metadata.
- Keep the v1 security invariants: ephemeral TLS 1.3, certificate fingerprint pinning, pairing proof, matching short authentication string, explicit approval on both devices.
- Prefer direct local Wi-Fi/LAN for bulk data because it is substantially faster and more suitable for large transfers than Bluetooth.
- QR pairing must never bypass receiver approval or create a permanent trust relationship.

### Nearby: Bluetooth fallback

- Provide a dedicated Bluetooth transport adapter behind the same framed chunk-transfer interface.
- Evaluate Bluetooth Classic RFCOMM for bulk byte streams; BLE may be used for discovery/control only if it proves useful. Do not assume BLE GATT is suitable for large-file payload throughput.
- Android 12+ requires runtime handling of nearby-device permissions. Older Android versions have different discovery/location permission behavior; request only what the chosen API requires.
- Use Android's explicit device-selection/pairing UX. Do not depend on reading a stable Bluetooth MAC address or on QR codes containing hardware addresses.
- Authenticate the Bluetooth session with the same short-lived invitation/session identity and user-confirmed code. Pairing at the OS level alone is not Luo identity verification.
- Bluetooth is a slower fallback; display a realistic speed estimate and allow cancellation. No internet is required.

### Anywhere: direct internet P2P — no file relay

- No third-party relay, TURN relay, cloud object storage or hosted file proxy may carry Luo Share payload bytes.
- Prefer globally reachable IPv6 and direct IPv4/IPv6 routes when both network policies permit them.
- Evaluate peer-to-peer NAT traversal only where it can be done without a data relay. Any optional address-discovery helper must never receive file contents and must be separately reviewed; strict serverless mode must work without it when peers exchange reachable endpoints out-of-band.
- If NAT, CGNAT or firewalls prevent a direct route, stop and report that direct connectivity is unavailable. Offer Nearby/Bluetooth or retry on another network; never silently upload the file elsewhere.
- Invitations are single-use and time-limited. The receiver verifies the sender/device identity, file names, item count and sizes, then explicitly accepts.
- Never expose a local/private-network address as a worldwide endpoint or imply that every internet network supports direct P2P.
- General-purpose discovery across arbitrary NATs cannot be guaranteed with zero rendezvous/address-discovery infrastructure. This is a network limitation, not permission to introduce a relay.

## Common transfer engine

- One protocol-level stream abstraction for Wi-Fi, Bluetooth, direct internet and relay.
- Bounded chunks, sequential offsets, per-chunk acknowledgement and incremental SHA-256.
- Resume only after re-authentication and validation of the receiver's staged bytes and transfer metadata.
- SAF-backed source and destination streams; no filesystem-path assumptions.
- Receiver-owned filenames and conflict handling. Never overwrite silently.
- Cancellation and process-death cleanup are scoped to Luo Share's own temporary data.
- A configurable service-side quota may exist for abuse/cost management, but the Android app must not impose a hidden fixed maximum on local transfers.

## Delivery order and gates

1. Standalone launcher app and generic file picker/streaming foundation (current milestone).
2. Complete same-LAN QR invitation and secure two-device transfer according to protocol v1.
3. Add resumable transfers and durable transfer history.
4. Add Bluetooth Classic transport and test it on multiple Android vendors/versions.
5. Deploy and operate the internet control plane, direct-connect path and encrypted relay; publish privacy, retention and quota behavior.
6. Add Windows/Linux clients and evaluate iOS/browser interoperability.

Do not label a transport as available until it passes two-device integration tests. Do not call internet sharing complete until the relay is deployed, monitored and tested from unrelated networks.
