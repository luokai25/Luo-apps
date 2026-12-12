# Luo Share — Protocol v1 Review Findings

**Review status: BLOCKED — DESIGN REVIEW ONLY.**  
**Reviewed against main commit:** `2046c617e56bf27a9b367f654140d6504113bca7`  
**Scope:** `LUO_SHARE_PROTOCOL_V1.md`, `LUO_SHARE_MESSAGE_SCHEMA_V1.md`, and `LUO_SHARE_PAIRING_HANDSHAKE_DRAFT.md`.

This document records cross-document consistency findings. It does not approve the protocol, choose cryptographic primitives, or authorize implementation, listeners, sockets, Nearby Receive, or release.

## 1. Blocking inconsistencies

### 1.1 PAIR_HELLO payload length and version placement

- Message Schema v1 defines `PAIR_HELLO` as exactly 32 bytes containing only the client nonce.
- The handshake appendix says `PAIR_HELLO` contains protocol version 1 and the 32-byte client nonce.
- The schema's `HELLO` message already carries the protocol version in its `v` field.

**Required resolution:** choose one canonical encoding. The least redundant candidate is for `HELLO` to negotiate/bind version 1 and for `PAIR_HELLO` to contain only the 32-byte nonce. This is a review suggestion, not an approved change.

### 1.2 Server proof has no message type

- The handshake appendix requires the server to send a 32-byte `server_proof` after validating the client's proof.
- Message Schema v1 defines only one 32-byte `PAIR_PROOF` message and does not define a server-proof message.
- `PAIR_RESULT` is exactly one byte and is defined only as accept/reject; it cannot carry the 32-byte server proof.

**Required resolution:** define an explicit server-proof message and its direction, payload size, ordering, failure behavior, and tests, or redesign the proof exchange and submit it for review. Do not overload `PAIR_RESULT` or silently change its length.

### 1.3 Pairing confirmation direction and state transitions

The handshake appendix requires both peers to send a role-bound `PAIR_CONFIRM` only after local user confirmation. The schema defines a one-byte `PAIR_CONFIRM`, but does not specify which side sends first, whether both confirmations are mandatory before either side can proceed, how duplicate confirmations are handled, or the exact state transition that authorizes the receiver to show/accept an offer.

**Required resolution:** specify a deterministic client/server message order and explicit state machine. Prove that neither peer can send or accept a transfer offer before both confirmations have been received and validated. Include timeout, rejection, app-lock, disconnect, and network-change transitions.

## 2. Required consistency pass before implementation

1. Publish one authoritative message registry with exact type codes, sender role, receiver role, transfer-ID rule, payload size, and allowed state.
2. Make the protocol overview, schema, and handshake appendix use identical message names and ordering.
3. Specify whether `HELLO` is mandatory, when it occurs relative to TLS and pairing, and how negotiated capabilities are transcript-bound.
4. Specify duplicate-frame behavior for every pairing message and whether any failure consumes the one-use invitation.
5. Define the exact point at which the invitation is atomically consumed, including concurrent connection attempts and process death.
6. Define a single authoritative session/transfer state machine and ensure transfer authorization is bound to the exact TLS connection, invitation/session ID, peer proof, and transfer ID.
7. Keep all parser limits enforced before allocation; preserve strict UTF-8, duplicate-key rejection, canonical decimal parsing, checked arithmetic, and constant-time digest/proof comparisons.
8. Reconcile protocol-v1's earlier illustrative message names (`PAIR_ACCEPT`/`PAIR_REJECT`, `TRANSFER_ACCEPT`/`TRANSFER_REJECT`) with the schema registry (`PAIR_RESULT`, `TRANSFER_DECISION`) so implementers do not infer two different wire protocols.

## 3. Runtime and integration gates remain open

- Conscrypt 2.10.0 remains an upstream candidate only. The current repository does not declare Conscrypt or integrate a TLS exporter.
- The exact Android artifact still needs TLS 1.3 exporter runtime conformance tests against independent vectors or a second vetted implementation, including failure-state tests on API 26 and a current Android target.
- No socket/listener, certificate lifecycle, invitation consumption, pairing, or live transfer implementation is approved by these documents.
- The current 18-byte frame codec remains a non-networked prototype. The proposed 34-byte header is still design-only until review and implementation tests pass.
- Nearby Receive must remain unavailable until the independent review and two-device test matrix pass.

## 4. Suggested next review deliverable

Before code changes, update the three design documents together in a dedicated protocol revision that:
- resolves sections 1.1–1.3;
- includes a message-by-message direction/order table;
- includes a state-transition table with terminal and revocation events;
- specifies negative tests for every forbidden transition;
- records the exact protocol revision used by the codec tests.

Then perform an independent review of that revision. Only after approval should the 34-byte codec and strict per-message parser tests be implemented.

**Decision:** no wire-format code or network transport should be changed based solely on this review note.
