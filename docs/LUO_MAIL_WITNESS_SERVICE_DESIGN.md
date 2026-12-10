# Luo Mail Independent Witness Service

## Scope

This document defines the HTTP boundary around the existing
`luo_mail_account_trust` verifier and `luo_mail_witness_postgres` storage
adapter. It is a service contract, not a claim that a production HTTP service
or deployed witness operator already exists.

Each witness is an independently operated service with its own database,
signing identity, deployment credentials, monitoring, and failure domain.
Three processes sharing one database or one signing key are one trust domain,
not a three-witness quorum.

## Trust boundary

The request body is untrusted. In particular, the service MUST NOT accept an
account ID, device public key, active root public key, device fingerprint,
minimum generation, or witness policy as authoritative merely because the
client supplied it.

An authentication adapter resolves a credential to an authenticated
principal. A separate server-side trust-context provider then loads the
principal's account ID, currently authorized device SPKI and fingerprint,
active account-root SPKI, and minimum accepted snapshot generation from
authenticated server state. The service passes those values into
`RootAuthorizedTrustSnapshotVerificationContext` and calls
`verify_root_authorized_trust_snapshot` on the exact received CBOR bytes.

A root-authorized snapshot proves that the device and active account root
authorized those exact bytes. It does not, by itself, prove that the service's
account/device registry is current or that the client's claimed account is
authentic. Those facts come from the server-side trust-context provider.

The witness head reducer enforces monotonic generation, checkpoint, root
rotation, revocation, and policy-hash progression against this witness's
durable prior head. The durable head stores the complete sorted set of revoked
device signing-key fingerprints as well as its domain-separated digest. Every
new head must preserve the previous set as a subset; sequence advancement
permits additions only, never removals. Migrations 0006 and 0007 add the
bounded canonical encoding and enforce the same rule in the database CAS
function. Legacy rows without the exact set are rejected on load and require
authenticated operator rebootstrap; they are never treated as an empty set.
A quorum is formed only from receipts from separately pinned witness
identities and separately administered failure domains.

## Cross-witness freshness and safe bootstrap

A witness's local monotonic head prevents rollback only relative to history that
this same witness has already accepted. It cannot discover a newer revocation
accepted by a different witness if the two have not exchanged authenticated
state. A newly provisioned witness with an empty database is especially
sensitive: a valid, root-signed old snapshot is still cryptographically valid,
but may omit a device revoked after that snapshot was created.

Therefore, an empty or restored witness MUST NOT bootstrap its first account
head from an ordinary client attestation alone. Before serving receipts for
that account, the operator must obtain a freshness anchor from independently
pinned witnesses that satisfies the account's configured quorum policy. The
bootstrap procedure must verify each witness receipt against its pinned SPKI,
the exact account ID, generation, snapshot digest, checkpoint, challenge and
trusted time; it must reject equivocation and require the configured threshold
of distinct witness identities and independent operators. The candidate
snapshot must be at least as new as that quorum-certified head and must preserve
its complete revoked-device set. If the proof cannot be obtained, the witness
fails closed and does not issue a receipt.

The service now has an explicit `WitnessFreshnessAnchorProvider`
injection point. Its method receives the authenticated account ID, the exact
single-use challenge issued for the current attestation request, and trusted
server time. It must obtain and verify the quorum receipts against that exact
challenge; receipts for a different challenge, even if still within their
nominal expiry window, cannot satisfy this request. The opaque anchor retains
the challenge that its signatures actually covered, and the HTTP handler
independently compares it with the current request challenge before allowing
the PostgreSQL head transition. The PostgreSQL adapter repeats this binding
check at its public quorum-anchor entry point before consuming the challenge,
so bypassing the HTTP handler cannot weaken the invariant. Attestation fails closed
with `freshness_anchor_unavailable` unless this provider is configured and
returns a freshly verified `WitnessQuorumFreshnessAnchor` for the
authenticated account. The PostgreSQL adapter consumes the single-use challenge, seeds an
empty local head only from the exact snapshot carried by that anchor, and
requires a non-empty local head to equal the fresh anchor exactly before
processing the candidate. The candidate is then accepted only as the same
snapshot or as the exact monotonic successor enforced by the normal head
reducer. Divergent local state, stale anchors, skipped generations, and
revocation removal are rejected.

The verifier now retains a public `RootAuthorizedTrustSnapshotEvidence`
envelope containing the exact deterministic CBOR, device signature, account
root signature, and the two public SPKIs used during verification. This is
necessary input for later archival and independent re-verification; it is not
a substitute for authenticated root-history validation.

The current PostgreSQL head schema stores the exact snapshot digest and
monotonic fields, but does not yet persist that complete signed envelope.
Therefore the production provider cannot safely reconstruct a historical
snapshot from a head digest alone. Before a network provider is enabled, add
immutable per-account/per-digest envelope storage and write it before or
atomically with head advancement; verify byte-for-byte equality on duplicate
inserts, bound every stored field, and expose retrieval only through an
authenticated internal witness protocol. The account registry must supply the
historical device/root trust chain needed to re-verify the archived SPKIs.
Never treat a client-supplied envelope or an unauthenticated database export
as authoritative.

This closes the code-level bootstrap bypass, but it does not itself implement
the network provider. The production provider must obtain the archived signed
head envelope, fetch fresh challenge-bound receipts from independently pinned
and independently administered witnesses, verify their signatures and
threshold against the same exact snapshot digest, and return the opaque
anchor. Until immutable envelope persistence, authenticated retrieval, and
the independent network client exist, the service must remain fail-closed. A
provider that returns cached, client-selected, or same-operator replica
evidence violates the contract. Until a real provider and its integration tests
are deployed, cross-witness freshness is fail-closed rather than available.
Do not describe the current service as providing global instantaneous
revocation.

A witness that is offline during a revocation may continue to possess an older
locally accepted head. Clients must enforce a freshness policy over witness
receipts and quorum responses; they must not count a stale witness toward a
fresh quorum merely because its signature is valid. Revocation becomes
globally enforceable only after the required quorum has accepted the newer
head, and clients must fail closed when they cannot establish the configured
freshness threshold.

## HTTP contract

### `POST /v1/challenges`

1. Authenticate the caller and resolve the account from the authenticated
   principal; ignore any account identifier in request JSON.
2. Apply distributed per-account and per-IP limits at the trusted edge; the
   service-local per-principal limiter is an additional defense, not a
   multi-instance rate-limit system.
3. Generate 32 bytes using the operating system CSPRNG.
4. Choose issue and expiry times from the trusted service clock; lifetime is
   at most ten minutes and future skew at most five minutes.
5. Persist the challenge with `issue_challenge()` before returning it, bound
   to the authenticated device signing-key fingerprint resolved by the server.
6. Return the opaque challenge and exact issue/expiry timestamps.

A failed persistence operation MUST NOT return the challenge to the client.
Challenge collisions cause a fresh random value to be generated.

### `POST /v1/attestations`

The request contains only:
- exact deterministic-CBOR snapshot bytes;
- device signature over those exact bytes;
- active account-root signature over those exact bytes;
- previously issued challenge and its exact issue/expiry timestamps.

The request MUST NOT choose the account, active root, device identity,
generation floor, witness key, or policy. The service authenticates the
principal again, reloads current server-side trust context, verifies both
signatures, and rejects the attestation if the authenticated submitter's
device signing-key fingerprint appears in the snapshot's revoked-device set.
It then calls `advance_and_sign_receipt_with_signer()`. Challenge consumption
atomically checks the same device fingerprint captured at issuance, so a
challenge cannot be transferred to another device in the same account. The
witness head's monotonic subset rule also prevents a later snapshot from
silently removing any previously accepted revocation.

The adapter consumes the challenge once, advances the witness head with
transactional compare-and-swap, commits, reads back the exact committed head,
and only then asks the signer to sign. A conflict or process failure burns the
challenge; clients request a new one. The signer is an HSM/KMS implementation
of `WitnessReceiptSigner`; private key material never enters PostgreSQL or
the HTTP handler.

The response returns the exact receipt payload and DER signature. Clients
verify both against a separately pinned witness SPKI and their expected
account, generation, snapshot hash, checkpoint, challenge, and trusted time.

## Authenticated internal snapshot retrieval

The service registers `POST /internal/v1/snapshots/current` only on the
separate `internal_router(...)` served by `serve_internal(...)`. The public
`router(...)` served by `serve(...)` does not register this path, regardless
of authenticator configuration. On the internal listener, the handler fails
closed with `503 internal_authentication_unavailable` unless an
`InternalWitnessAuthenticator` is explicitly installed. The host must bind
the public and internal listeners to distinct sockets and keep the internal
listener private behind the mTLS edge.
The request contains a 32-byte account ID and the expected 32-byte snapshot
digest, both base64 encoded. These are selectors, not authorization claims.

The authenticator must validate a workload identity from a mutually
authenticated transport (prefer mTLS with certificate-to-operator mapping) and
authorize that operator for the requested account. It must not trust a
caller-provided operator name or an arbitrary forwarded identity header.

The resulting operator identifier is an audit label, not proof of identity.
The service accepts only a non-empty canonical ASCII identifier of at most 256
bytes using letters, digits, colon, slash, period, underscore, and hyphen.
The authenticator must derive this value from its validated certificate or
workload-identity registry mapping; it must never copy it from an untrusted
request header. Distinct identifiers alone do not establish independent
operators: quorum configuration must pin independently controlled operator
keys and deployment identities, and must reject multiple replicas of one
operator as separate witnesses.
TLS termination must occur at a trusted edge that strips inbound identity
headers and injects authenticated identity metadata over a protected
service-to-service channel. The internal Axum listener must be reachable only
from that edge; never merge the internal router into the public router.
Deployments that cannot guarantee this boundary must not enable the internal
listener.

After authorization, the handler reads the durable local witness head and
requires its exact snapshot digest to equal the requested digest. It then
loads the immutable evidence envelope by account and digest. Missing head,
digest mismatch, or missing archive evidence returns a conflict and no
partial evidence. The response contains only public verification material:
exact snapshot CBOR, both signatures, and the device/root public SPKIs. It
never returns private signing material, bearer credentials, or a receipt.
All responses use `Cache-Control: no-store`; request bodies remain bounded
by the service limit, and database operations run off the async executor.

This endpoint is a retrieval primitive, not a quorum proof. The caller must
independently verify the envelope against authenticated historical account
root/device state and obtain fresh, challenge-bound receipts from separately
pinned witness operators. A retrieved envelope alone MUST NOT be counted as
freshness evidence or authorize a head transition. The internal route currently has no
built-in mTLS implementation. The code now includes a
`TrustedProxyInternalWitnessAuthenticator` adapter that accepts only a
canonical operator identity injected by a trusted local TLS-terminating proxy
and enforces an explicit operator-to-account allowlist. It does not validate
certificates itself and is safe only when the Axum listener is private and
unreachable except through the configured proxy. The production authenticator,
certificate revocation handling, and trusted transport edge remain deployment
responsibilities and must be integration tested before exposure. A hardened Nginx edge reference, including
certificate issuer/serial mapping, header replacement, loopback-only upstream
requirements, certificate lifecycle, and negative deployment tests, is
provided in `docs/deployment/LUO_WITNESS_INTERNAL_MTLS_EDGE.md`. This remains a
deployment profile, not a deployed or application-native mTLS implementation.

## Operational controls

- TLS 1.3 at the public edge; authenticated service-to-service transport for
  registry and HSM/KMS calls.
- PostgreSQL connections use `sslmode=require`; the configured native-TLS
  connector performs certificate-chain and hostname verification.
- Separate migration credentials from runtime database credentials.
- Runtime role receives only required table/function privileges; it cannot
  alter schema or read secret material.
- Request body size limits, strict base64 decoding, bounded CBOR parsing,
  distributed per-account/IP rate limits, and request timeouts. The built-in
  per-principal limiter is process-local and is defense-in-depth only; it must
  not be treated as a shared limiter across multiple witness instances.
- No snapshot bytes, signatures, bearer credentials, or private key material
  in ordinary logs. Log stable request IDs and redacted failure categories.
- Challenge rows are bound to the authenticated device fingerprint captured
  at issuance; consumption atomically checks that fingerprint with account,
  exact timestamps, expiry, and single-use state. Rows are retained beyond the
  maximum replay window and pruned only by a controlled retention job.
- Monitor database failover, clock skew, signing failures, head conflicts,
  challenge abuse, and witness availability.
- Backups are encrypted, access-controlled, and restore-tested. A restored
  witness must not silently roll back its monotonic head; restoration requires
  reconciliation with independently pinned witnesses before serving receipts.

## Required verification before production

1. PostgreSQL integration tests for migrations, initial head, CAS success,
   conflicting generations, simultaneous updates, challenge account binding,
   altered timestamps, expiry, simultaneous replay, and crash/retry behavior.
2. Prove no receipt is returned when the transaction aborts or the read-back
   head differs from the candidate.
3. HSM/KMS conformance tests for SPKI pinning, P-256 SHA-256 signatures,
   canonical low-S DER, key rotation, timeout, and unavailable signer.
4. Authentication and trust-context tests for revoked devices, changed roots,
   stale generation floors, account substitution, and registry outage.
5. Independent deployment and operational evidence for each witness in the
   configured quorum. Do not count replicas under one operator as independent
   witnesses.
6. Backup/restore and disaster-recovery exercises demonstrating that rollback
   cannot cause a witness to sign an older head.

## Current implementation status

The Rust trust verifier, PostgreSQL monotonic-head adapter, versioned
migrations, server-issued single-use challenge persistence, abstract HSM/KMS
signing interface, and Axum HTTP service/router are implemented in the
repository. The HTTP service still requires production authentication and
trust-context provider implementations, a concrete `WitnessFreshnessAnchorProvider`
backed by independently pinned operators, a concrete shared rate limiter,
concrete HSM/KMS integration, independent witness deployments, and the
complete production verification matrix. The default in-process limiter is
development-only and is not safe as the sole limiter across multiple instances.
