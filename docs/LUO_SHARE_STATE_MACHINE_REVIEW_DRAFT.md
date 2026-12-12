# Luo Share — Pairing and Transfer State-Machine Review

**Status: REVIEW ARTIFACT ONLY — NON-NORMATIVE, NOT APPROVED FOR IMPLEMENTATION.**  
**Branch:** `fix/luo-share-invitation-encode-validation`  
**Base:** `main`  
**Purpose:** expose the state and transition decisions that must be settled before any network transport is implemented.

This document does not amend the wire protocol, select a cryptographic design, or authorize a listener, socket, Nearby Receive, or release. The protocol overview, message schema, and pairing appendix remain the controlling design sources, and their conflicts remain open.

## 1. Safety invariants carried into the state model

1. No transfer offer is actionable until TLS peer authentication, invitation-secret proof, matching SAS confirmation by both users, and receiver transfer approval have all completed.
2. A transfer authorization is scoped to one authenticated connection, invitation/session, peer proof, and transfer ID.
3. Invitation and pairing state is short-lived and memory-only. Expiry, cancellation, app lock/background policy, network change, connection close, and process death must revoke authorization.
4. No file is written to a user-visible destination before receiver approval and integrity verification.
5. Any malformed, out-of-order, duplicated, replayed, unknown, or state-inappropriate message is rejected; fatal protocol errors close the session.
6. The current 18-byte codec is not a network protocol. The proposed 34-byte header remains design-only.

## 2. Candidate state inventory

These names are review labels, not wire values or Kotlin enum names.

| State | Meaning | Authorization available? |
|---|---|---|
| IDLE | No active invitation or session | No |
| INVITATION_ACTIVE | Receiver has created a short-lived invitation | No |
| TLS_AUTHENTICATED | TLS 1.3 completed and certificate pin validated | No |
| HELLO_NEGOTIATED | Protocol version/capabilities have been validated | No |
| PAIRING_CHALLENGE | Nonces and pairing proof exchange are in progress | No |
| SERVER_PROOF_VERIFIED | Client has verified server proof (if that proof design is retained) | No |
| SAS_PENDING | Both devices can display the same SAS; user decisions are pending | No |
| PAIRED | Both explicit SAS confirmations have been received and validated | Session-scoped pairing only |
| OFFER_PENDING | Receiver is reviewing one transfer offer | No transfer authorization |
| TRANSFER_AUTHORIZED | Receiver explicitly accepted the exact transfer ID | Exact transfer only |
| TRANSFERRING | Accepted items are being streamed and verified | Exact transfer only |
| COMPLETED | All items verified and safely published | No active authorization |
| ABORTED | Session or transfer was rejected, cancelled, expired, or failed | No |

The existing documents do not yet define the exact transition boundary between TLS, HELLO, PAIR_HELLO, proof exchange, and SAS display. That ordering must be made authoritative before these labels can become implementation states.

## 3. Transition review matrix

| From | Event/message | Required guard | Candidate next state | Current review status |
|---|---|---|---|---|
| IDLE | Receiver explicitly starts Receive | User action; app security policy permits receive | INVITATION_ACTIVE | Supported by protocol overview |
| INVITATION_ACTIVE | Invitation expires / user cancels / app locks / network changes | Always terminal for that invitation | ABORTED | Required; exact lifecycle hooks/tests still needed |
| INVITATION_ACTIVE | Incoming connection | Active invitation; one attempt only; selected LAN interface | TLS_AUTHENTICATED only after TLS 1.3 and pin validation | Listener/connection implementation is not approved |
| TLS_AUTHENTICATED | HELLO | Exact version and bounded capabilities; sequence/state valid | HELLO_NEGOTIATED | Relative order to PAIR_HELLO must be resolved |
| HELLO_NEGOTIATED | PAIR_HELLO | Exactly one canonical encoding; 32-byte nonce rule | PAIRING_CHALLENGE | Schema says nonce only; handshake draft adds version |
| PAIRING_CHALLENGE | PAIR_CHALLENGE | Correct server role; one fresh 32-byte nonce | PAIRING_CHALLENGE | Schema supports message; duplicate/order behavior needs specification |
| PAIRING_CHALLENGE | PAIR_PROOF | Correct role, transcript and exporter; exact 32-byte proof | Server-proof stage | Proof transcript is draft-only |
| Server-proof stage | Server proof | Explicit message type and exact payload; constant-time verification | SERVER_PROOF_VERIFIED | BLOCKED: no server-proof message exists in schema |
| SERVER_PROOF_VERIFIED | SAS shown locally | Same transcript-bound SAS on both peers | SAS_PENDING | Draft requirement; display lifecycle needs tests |
| SAS_PENDING | Local user confirms | Explicit user action after comparison | SAS_PENDING until both sides confirmed | Direction/order and duplicate behavior are unspecified |
| SAS_PENDING | Peer confirmation received | Role-bound positive confirmation; one per peer | PAIRED only after both confirmations | BLOCKED: deterministic confirmation protocol is unspecified |
| SAS_PENDING | Either user rejects / mismatch / timeout | Any negative or timeout is terminal | ABORTED | Required by draft |
| PAIRED | TRANSFER_OFFER | Exact session; fresh non-zero transfer ID; bounded metadata; no prior active transfer | OFFER_PENDING | Schema supports offer; state gate must be normative |
| OFFER_PENDING | Receiver rejects | Decision bound to exact transfer ID | ABORTED for transfer; session handling must be specified | Schema has one-byte decision; session continuation policy unresolved |
| OFFER_PENDING | Receiver accepts | Explicit approval; resource and storage policy pass | TRANSFER_AUTHORIZED | Required by protocol; atomic authorization binding needs tests |
| TRANSFER_AUTHORIZED | CHUNK | Accepted transfer ID; exact item/offset; bounded payload | TRANSFERRING | Schema rules are design-only |
| TRANSFERRING | ITEM_COMPLETE | Size and SHA-256 match; item not previously completed | TRANSFERRING | Schema rules are design-only |
| TRANSFERRING | TRANSFER_COMPLETE | Every offered item has verified ITEM_COMPLETE | COMPLETED after safe publication | Publication result must be authoritative |
| Any active state | CANCEL / ERROR / disconnect / app lock / process death / network change | Revoke connection and all transfer authorization | ABORTED | Terminal/revocation behavior needs exact per-event rules |
| COMPLETED or ABORTED | Any replayed frame or old transfer ID | No active session/authorization | Reject; remain terminal | Required; explicit test coverage needed |

## 4. Decisions that must be made before implementation

### D1 — HELLO placement
The schema defines HELLO with version and capabilities. The handshake appendix begins with PAIR_HELLO. The protocol overview does not state a single exact ordering. Specify whether HELLO is mandatory and its exact position relative to TLS and PAIR_HELLO.

### D2 — PAIR_HELLO payload
Choose one encoding. The least redundant candidate is HELLO carrying the version and PAIR_HELLO carrying only the 32-byte client nonce. This is a proposal for review, not an approved decision.

### D3 — Server proof representation
Either add a dedicated server-proof message with an assigned code, direction, 32-byte payload, ordering and tests, or redesign the proof exchange. Do not overload the one-byte PAIR_RESULT.

### D4 — Dual SAS confirmation
The handshake draft already says each role sends PAIR_CONFIRM only after its own user explicitly confirms the displayed SAS; therefore a sender-first ordering is not inherently required. The normative rule should state that each peer sends exactly one role-bound confirmation after local consent, and enters PAIRED only when its own local confirmation has been sent and one valid positive confirmation from the authenticated peer has been received. A negative confirmation, SAS mismatch, duplicate confirmation, wrong-role confirmation, timeout, or connection change is terminal. Specify whether an early peer confirmation may be buffered while local consent is pending; it must never by itself authorize an offer. Neither side may send or accept an offer until both local and peer confirmation conditions hold.

### D5 — Invitation consumption and concurrency
Specify the atomic consume point, behavior for simultaneous connections, failed proof attempts, process death during consume, and whether any failure permanently invalidates the invitation.

### D6 — Terminal semantics
For each timeout, rejection, cancellation, app lock, backgrounding, network change, disconnect, malformed frame and storage failure, specify whether only the transfer or the whole session terminates. All terminal paths must revoke authorization and remove only session-owned staging files.

### D7 — Session and transfer binding
Define one normative authorization object bound to the exact TLS connection, invitation/session ID, peer proof, and one transfer ID. Specify how stale IDs and messages from a prior connection are rejected.

### D8 — Registry reconciliation
The protocol overview uses PAIR_ACCEPT/PAIR_REJECT and TRANSFER_ACCEPT/TRANSFER_REJECT. The schema uses PAIR_RESULT and TRANSFER_DECISION. Publish one authoritative registry and update all documents together.

## 5. Negative-transition test matrix

Before networking is implemented, tests must prove at least:

- HELLO before TLS, after pairing, duplicated, malformed, unsupported version, or with duplicate/invalid capabilities is rejected.
- PAIR_HELLO with the wrong size, wrong role, wrong state, or a duplicate nonce message is rejected.
- Server proof missing, malformed, repeated, out of order, or invalid never produces PAIRED.
- A valid proof with mismatched SAS or either user's rejection never produces PAIRED.
- One confirmation alone, duplicate confirmation, wrong-role confirmation, or confirmation before local consent never authorizes an offer.
- An offer before PAIRED, an offer with zero/reused transfer ID, or a second concurrent offer is rejected.
- A decision for another transfer ID/session/connection cannot authorize a transfer.
- CHUNK before acceptance, wrong ID, wrong item, wrong offset, zero data, overflow, or size overrun is rejected before writing.
- ITEM_COMPLETE with wrong size/digest, duplicate completion, or completion before all bytes is rejected.
- TRANSFER_COMPLETE before all items verify, repeated completion, or replay after cancellation cannot publish files.
- Invitation expiry, simultaneous attempts, process death, app lock, network switch, timeout, and disconnect revoke all authorization.
- No rejected or aborted path overwrites an existing destination or leaves a user-visible partial file.


## 7. Additional wire-schema consistency findings

A second pass across the exact schema and handshake documents found these issues. They are review findings, not protocol changes.

### D9 — ITEM_COMPLETE integer signedness
Section 1 of `LUO_SHARE_MESSAGE_SCHEMA_V1.md` says sizes and offsets are non-negative signed 64-bit values so they map to Kotlin/Java `Long`. Section 4.6 then describes ITEM_COMPLETE's final item size as an **unsigned** 64-bit integer. Those are not the same wire contract: values above Long.MAX_VALUE cannot map to the declared application type and would undermine the stated overflow rules. Choose one rule and use it consistently in the schema, codec, parser and tests. The natural fit with the existing stated constraints is non-negative signed 64-bit, but that is a recommendation only and requires approval.

### D10 — Confirmation state semantics
The handshake draft already requires each device to send PAIR_CONFIRM only after its local user confirms the matching SAS. This supports a symmetric two-condition transition rather than a sender-first protocol: local user confirmation plus one valid positive peer confirmation. The schema still needs to normatively define duplicate handling, role binding, whether an early peer confirmation is buffered, and the exact transition/timeout behavior. This clarification avoids imposing an unnecessary sender-first ordering while preserving the invariant that neither side can proceed alone.

### D11 — Protocol overview message registry is stale relative to schema
Section 5 of `LUO_SHARE_PROTOCOL_V1.md` still lists `PAIR_ACCEPT`/`PAIR_REJECT` and `TRANSFER_ACCEPT`/`TRANSFER_REJECT`, while the newer schema assigns `PAIR_RESULT`, `PAIR_CONFIRM`, and `TRANSFER_DECISION`. The overview also describes `PAIR_PROOF` without explicitly enumerating the challenge/result/confirmation sequence. The documents need one authoritative registry and consistent references; do not infer that the schema silently supersedes the overview because the schema explicitly declares itself subordinate to the protocol overview.


### D12 — “Canonical UTF-8 JSON” is not a complete wire rule
The message schema labels HELLO and TRANSFER_OFFER as canonical UTF-8 JSON, but it does not define the canonicalization profile. The current invitation parser intentionally accepts semantically equivalent field ordering and whitespace, while its encoder delegates serialization to Android's JSONObject. Before any JSON message is hashed, signed, transcript-bound, compared byte-for-byte, or used for deterministic interoperability, the protocol must specify whether canonicality means a named canonical JSON profile (including key ordering, number formatting, escaping and Unicode handling) or merely strict UTF-8 JSON with duplicate-key rejection and schema validation. If exact wire bytes are transcript-bound, state that explicitly and define whether semantically equivalent re-encodings are valid. Add cross-implementation vectors for accepted and rejected encodings. This is a specification gap, not evidence that the current invitation parser is exploitable.

## 8. Required implementation gate

Do not implement listeners, sockets, TLS pairing, transfer framing, or enable Nearby Receive until:

1. D1–D8 are resolved in one coordinated protocol revision.
2. The message registry and state machine are independently reviewed.
3. The exact TLS exporter artifact passes runtime conformance tests on API 26 and a current Android target.
4. Parser, state-transition, replay, concurrency, and lifecycle negative tests pass.
5. Two-device tests and an independent security review pass.

Until then, keep QR scanning as invitation validation only, keep the 18-byte codec isolated, and keep Nearby Receive unavailable.
