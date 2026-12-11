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

### Anywhere: direct internet + encrypted relay fallback

- A small control plane creates expiring transfer invitations, authenticates ephemeral device sessions, coordinates rendezvous and enforces abuse controls.
- Attempt a direct peer-to-peer encrypted data channel when network conditions permit (for example, WebRTC with vetted DTLS/SRTP/DataChannel implementations and ICE).
- If NAT/firewalls prevent direct connectivity, use a relay. For very large transfers, prefer resumable encrypted chunk objects over a single long-lived relayed stream.
- Encrypt file content on the sender before upload. The relay/storage service must not receive plaintext or the content-encryption key. Bind the key to the recipient invitation using an established authenticated key-agreement design; do not invent cryptography.
- Store only ciphertext, with short retention, explicit expiry, quota enforcement, integrity checks and deletion after successful receipt/expiry.
- Invitations are single-use, time-limited and revocable. The receiver sees sender/device identity, file names, item count and sizes, then explicitly accepts.
- A recipient may receive via Luo Share QR or a shareable one-time link. Never expose a local/private-network address as a worldwide endpoint.
- Service quotas, bandwidth limits, retention and any costs must be transparent. A cloud relay cannot be promised to have unlimited capacity.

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
