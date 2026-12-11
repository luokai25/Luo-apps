# Luo Share — Architecture Proposal

## Product intent

Luo Share is a native, unified transfer service for Luo Apps. It should share content between Luo applications, Android's standard share targets, nearby Luo devices and (later) supported desktop clients. It is not limited to opening Android's generic share sheet.

## Product requirements

- Accept single files, multiple files, folders where the platform/provider permits, text and links.
- Provide an Android Sharesheet-compatible fallback for applications and devices without Luo Share.
- Support QR-based pairing and same-network discovery.
- Transfer large files in bounded chunks with progress, cancellation, pause/resume and integrity verification.
- Show sender, receiver, item names, sizes and destination before accepting.
- Maintain a local transfer history with user-controlled clearing.
- Keep the receiver in control of destination and final save.
- Support future Windows and Linux clients through a documented transport protocol.

## Proposed architecture

The detailed v1 local pairing and transfer protocol, including its security invariants and release gates, is specified in [Luo Share Protocol v1](LUO_SHARE_PROTOCOL_V1.md). It is a design document only; Nearby transfer is not yet implemented.

### 1. Share API

A small app-internal API accepts content URIs and metadata from Gallery, Camera, Files, Notes, Recorder, Browser and other Luo apps. It validates URI grants and streams content; it must not assume every URI has a filesystem path.

### 2. Session and discovery

- QR pairing is the reliable baseline and must work without Google Play Services.
- Same-LAN discovery may use Android Network Service Discovery (NSD/mDNS) as an optional convenience.
- Additional nearby transports may be plugged in behind a transport interface after device coverage and dependency/licensing review.
- Discovery reveals only a short-lived device/session identity; it must not silently expose files or accept transfers.
- Both devices display a pairing code/fingerprint and require explicit user confirmation.

### 3. Transport and security

- Prefer a vetted TLS 1.3 implementation with authenticated ephemeral session keys; do not invent a cipher or key exchange.
- Bind the encrypted session to the QR/pairing confirmation to prevent an unauthenticated nearby device from impersonating the intended receiver.
- Use short-lived session credentials, replay-resistant transfer IDs and bounded protocol messages.
- Do not expose an unauthenticated listening service to the public internet.
- No cloud relay by default. Any future relay must be opt-in, clearly disclosed and carry end-to-end encrypted payloads only.
- Never trust file names, extensions, MIME types, archive paths or sender-provided sizes.

### 4. Transfer pipeline

- Stream in bounded chunks; never load an entire large file into memory.
- Compute and verify a SHA-256 digest before publishing the received file.
- Resume only when the transfer identity, file metadata, destination staging state and authenticated session match.
- Stage into app-private temporary storage, then atomically publish to the user-selected destination where the storage provider supports it.
- On cancel, corruption or storage failure, clean up only Luo Share's own partial output; never delete pre-existing destination files.
- Enforce configurable limits for item count, total bytes, chunk size, session lifetime and concurrent transfers.

### 5. User experience

- One consistent share surface across Luo apps.
- Nearby devices appear with recognizable names and trust state.
- A clear incoming-transfer approval screen shows what will be received.
- Progress supports background continuation only where Android lifecycle and foreground-service rules allow it.
- Provide explicit pause, resume, cancel and retry actions.
- Keep a normal Android Sharesheet escape hatch.

## Current implementation status

- **Implemented:** shared Android hand-off API for content URIs and text; safe temporary read grants; multi-item ClipData; MIME validation; bounded item count; app integrations in Camera, Gallery, Files, Notes, Recorder, Music, Planner and Browser.
- **Not implemented:** QR pairing, device discovery, authenticated Luo-to-Luo network transport, resumable peer transfers, transfer history UI and desktop receiver.
- The current Android Sharesheet path is a compatibility hand-off, not a claim that Nearby Luo transfer is available.

## Delivery phases

1. Define URI-based share API and secure session protocol.
2. Implement QR pairing between two Luo Android devices.
3. Add authenticated encrypted transfer with bounded streaming and SHA-256 verification.
4. Add same-LAN discovery and resumable transfers.
5. Integrate Gallery, Camera, Files, Notes, Recorder and Browser.
6. Evaluate desktop clients and optional additional transports.

## Release gates

- Protocol and threat-model review before enabling network receive.
- Unit tests for malformed messages, replay, path traversal, oversized metadata and interrupted transfers.
- Integration tests for two-device pairing, identity mismatch, cancellation, resume and hash mismatch.
- API 26–35 permission, background-execution, network and storage-provider testing.
- No claim of end-to-end security until the full protocol and implementation receive independent review.
