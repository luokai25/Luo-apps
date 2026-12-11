# Luo Share — Architecture Proposal

## Product intent

Luo Share is a native transfer service inside Luo Apps. It shares content between Luo applications, Android share targets, nearby Luo devices and eventually supported desktop clients. It is not a wrapper around Android's generic share sheet.

## Product requirements

- Accept single files, multiple files, text and links; support folders where platform/provider APIs permit.
- Keep Android Sharesheet as a compatibility fallback, not the main Luo-to-Luo transport.
- Support short-lived QR pairing and same-network discovery.
- Transfer large files in bounded chunks with progress, cancellation, integrity verification and later verified resume.
- Show sender identity, receiver identity, item names, sizes and destination before accepting.
- Maintain local transfer history with user-controlled clearing.
- Keep the receiver in control of destination and final save.
- Share a documented protocol with future Windows/Linux clients.

## Architecture decision: direct peer-to-peer, no file relay

Luo Share sends file bytes directly from one peer to the other. It must not depend on a third-party relay, TURN relay, cloud object store or hosted file proxy. If direct connectivity fails, the app reports the failure and offers another direct transport. It never silently uploads content.

See [Luo Share Serverless Architecture](LUO_SHARE_SERVERLESS_ARCHITECTURE.md), [Protocol v1](LUO_SHARE_PROTOCOL_V1.md), and [Direct P2P Roadmap](LUO_SHARE_TRANSPORT_ROADMAP.md).

Serverless does not mean every internet route is reachable. Nearby LAN and direct Wi-Fi/Bluetooth paths need no central service. Remote peers can connect when a reachable endpoint or direct NAT-traversal path exists. Some CGNAT/firewall combinations prevent direct P2P; in those cases Luo Share must fail honestly rather than add a relay.

## Shared identity with Luo Mail

- Reuse the existing non-exportable P-256 device signing key in Android Keystore.
- Derive the device ID from the canonical SPKI SHA-256 fingerprint.
- Use domain-separated, session-bound signatures for Luo Share proofs.
- Keep peer discovery separate from identity verification.
- A device-key proof establishes possession only; account enrollment/recovery/revocation remains dependent on Luo Mail's unfinished account trust lifecycle.
- Never trust a peer solely because its QR, IP address, handle or discovery record looks valid.

## 1. Share API

A small app-internal API accepts content URIs and metadata from Gallery, Camera, Files, Notes, Recorder, Browser and other Luo apps. It validates URI grants and streams content; it must not assume every URI has a filesystem path.

## 2. Session and discovery

- QR pairing is the deterministic baseline and must work without Google Play Services.
- Same-LAN discovery may use Android NSD/mDNS as an optional convenience.
- Wi-Fi Direct, Wi-Fi Aware and Bluetooth are separate direct transport adapters.
- Discovery reveals only a short-lived candidate identity; it must not expose files or accept transfers.
- Both devices verify the peer key and display a matching authentication code before transfer approval.

## 3. Transport and security

- Use a vetted TLS 1.3 implementation with authenticated ephemeral session keys; do not invent cryptography or key exchange.
- Bind the session to both Luo device identities, the QR invitation, ephemeral nonces and the exact TLS exporter.
- Enforce one-use invitations, replay prevention, bounded messages and explicit consent.
- Never expose an unauthenticated listener to the public internet.
- No file relay, TURN or cloud payload storage.
- Treat file names, extensions, MIME types, archive paths and sender-provided sizes as untrusted.

## 4. Transfer pipeline

- Stream in bounded chunks; never load an entire large file into memory.
- Compute and verify SHA-256 before publishing a received file.
- Resume only after fresh authentication and verification of transfer identity, metadata, destination staging state and byte offset.
- Stage into app-private temporary storage, then publish safely to the user-selected destination.
- On cancellation, corruption or storage failure, clean up only Luo Share's own partial output.
- Apply overflow-safe metadata/resource bounds without an arbitrary product-level file-size cap.

## 5. User experience

- One consistent share surface across Luo apps.
- Nearby peers show recognizable names and verified/unverified state.
- Incoming-transfer approval shows sender/device identity, item count, names, sizes and destination.
- Background continuation is allowed only where Android lifecycle and foreground-service rules permit it.
- Provide explicit pause, resume, cancel and retry actions.
- Keep Android Sharesheet as a compatibility escape hatch.

## Current implementation status

- **Implemented:** shared Android hand-off API for content URIs and text; safe temporary read grants; multi-item ClipData; MIME validation; bounded item count; app integrations in Camera, Gallery, Files, Notes, Recorder, Music, Planner and Browser.
- **Implemented foundation:** Luo Mail/Share shared device-identity adapter and Android instrumented proof tests.
- **Not implemented:** active peer discovery, sender invitation creation, network listener, authenticated Luo-to-Luo network transport, resumable peer transfers, transfer history UI and desktop receiver.
- The Android Sharesheet path is a compatibility hand-off, not a claim that Nearby Luo transfer is available.

## Delivery phases

1. Harden the shared identity API and tests.
2. Complete QR invitation and local endpoint selection.
3. Pass TLS 1.3 exporter conformance and independent pairing review.
4. Implement dual-device SAS confirmation and receiver approval.
5. Implement direct authenticated transfer, streaming, staging and SHA-256 verification.
6. Add resume and direct nearby transports.
7. Evaluate direct internet P2P and desktop clients without file relays.

## Release gates

- Protocol and threat-model review before enabling network receive.
- Tests for malformed messages, replay, identity mismatch, path traversal, oversized metadata and interrupted transfers.
- Two-device tests for pairing, cancellation, resume and hash mismatch.
- API 26–35 permission, background-execution, network and storage-provider testing.
- No end-to-end security claim until the full protocol and implementation receive independent review.
