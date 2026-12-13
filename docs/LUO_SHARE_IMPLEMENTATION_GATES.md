# Luo Share — Implementation Gates and Review Exit Criteria

Status: BLOCKED until protocol review is closed. Scope: direct device-to-device sharing only. No file relay, TURN payload relay, cloud object storage or hosted file proxy.

## Current boundary

The app has QR invitation parsing/validation, QR scanning, LAN address discovery, bounded stream copying, staged-file helpers and a non-networked frame-codec prototype. These pieces do not constitute a live transfer system.

The current 18-byte frame codec is not the proposed 34-byte schema. Its provisional type names and global payload ceiling are not wire-protocol approval. Do not connect it to sockets or a listener.

## Protocol review closure

Before implementation, sign off one authoritative registry containing exact frame type/name, sender/receiver role, session/transfer-ID rule, payload schema and maximum length, allowed state/transitions, duplicate/replay behavior, timeout/cancellation behavior and invitation-consumption rules.

Resolve all findings in the dated protocol review:
- PAIR_HELLO version/nonce encoding;
- explicit server-proof message and ordering;
- role-bound two-sided SAS confirmation and authorization state machine;
- authoritative message names and registry;
- canonical JSON/UTF-8 byte representation;
- signedness/range for every size and offset;
- duplicate, early, replayed and out-of-order behavior;
- atomic single-use invitation consumption.

Do not silently choose a resolution in implementation code. Update protocol, schema, handshake appendix and tests together after review.

## Cryptographic and transport gates

Pin the exact TLS implementation/artifact. Prove TLS 1.3 exporter behavior with independent vectors or a second vetted implementation. Test minimum API and current Android target. Verify certificate fingerprint before application frames. Bind proofs and authorization to the exact TLS session, invitation, peer roles and transfer ID. Disable TLS early data and downgrade fallback. Require both users to confirm the same SAS and the receiver to approve the exact offer. No custom cryptography.

## File transfer gates

Receiver-generated safe names; no silent overwrite; bounded streaming; overflow-checked 64-bit accounting; strict per-message allocation limits; incremental SHA-256; private staging; fsync/close; safe publication; cleanup on failure. Cancellation, app lock, network change and process death revoke authorization. Resume remains deferred until fresh authentication and staged-byte verification are proven.

## Transport order

1. Reviewed LAN TLS pairing.
2. Two-device LAN transfer and receiver approval.
3. Interruption/cancellation correctness.
4. Wi-Fi Direct/Aware only after device/API compatibility tests.
5. Bluetooth Classic only after throughput/lifecycle tests.
6. Direct internet IPv6/IPv4 only where reachable without payload relay.

CGNAT, symmetric NAT and carrier firewalls can make direct internet transfer impossible. Fail honestly and offer a nearby alternative. Never introduce hidden file relays.

## Release condition

Continue to label network receive and pairing unavailable until independent protocol review, exporter conformance, two-device tests and Android API/device validation pass. Unit tests alone do not satisfy this gate.
