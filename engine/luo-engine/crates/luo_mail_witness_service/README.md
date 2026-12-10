# Luo Mail Witness HTTP Service

This crate provides the Axum HTTP boundary for one independently operated
Luo Mail witness. It is a service library: the host application supplies its
identity provider, account/device trust registry, operator witness-policy
authorizer, PostgreSQL store, and HSM/KMS signer.

## Endpoints

- `GET /health/live` — process liveness only; does not claim database or HSM
  readiness.
- `POST /v1/challenges` — authenticated, per-principal rate-limited challenge
  issuance. The 32-byte OS-CSPRNG challenge is persisted before it is returned.
- `POST /v1/attestations` — authenticated snapshot verification, operator
  policy authorization, one-time challenge consumption, durable head CAS,
  read-back, and HSM-compatible receipt signing.

Both authenticated endpoints require `Authorization: Bearer <token>`.
The attestation body is strict JSON and contains base64-encoded exact CBOR
snapshot bytes, device and account-root DER signatures, and the previously
issued challenge with its exact timestamps. Unknown fields are rejected;
clients cannot choose the account ID, device SPKI, active root, generation
floor, witness identity, or policy.

## Internal witness evidence retrieval

- `POST /internal/v1/snapshots/current` — returns the exact archived snapshot
  and signature evidence only when the requested digest matches the current
  witness head. This endpoint is registered only by `internal_router(...)`
  and `serve_internal(...)`; it is not present in `router(...)` or
  `serve(...)`, even if an internal authenticator is configured. It returns
  `503 internal_authentication_unavailable` unless the host explicitly
  configures `with_internal_authenticator(...)`.
- The internal authenticator must authorize a workload identity for the
  requested account using server-side grants. The request body is not an
  identity source.
- `TrustedProxyInternalWitnessAuthenticator` is only a proxy adapter: it
  trusts `X-Luo-Verified-Operator` after a dedicated edge has validated the
  client certificate, overwritten the header, and made the backend reachable
  only through that edge. Header validation in this crate is not mTLS and
  does not prove that the proxy boundary is correctly deployed.
- Keep this route disabled until the network boundary, certificate lifecycle,
  revocation behavior, and mandatory deployment tests in
  [the internal mTLS edge profile](../../../docs/deployment/LUO_WITNESS_INTERNAL_MTLS_EDGE.md)
  are implemented and verified. Never expose the Axum listener directly.

## Host integration

Construct `WitnessServiceState` with:

1. `PrincipalAuthenticator` backed by the production session/identity system.
2. `TrustContextProvider` backed by authenticated account/device records.
3. `WitnessPolicyAuthorizer` backed by this operator's own pinned policy
   authority and accepted policy epochs.
4. `PostgresWitnessHeadStore` connected with
   `sslmode=require` with native TLS certificate-chain and hostname verification.
5. `WitnessReceiptSigner` backed by a managed HSM/KMS key.

Bind the public API listener and call `serve(public_listener, state.clone())`.
Only when the private mTLS edge and network isolation are operational, bind a
separate private listener and call `serve_internal(internal_listener, state)`.
Never merge `internal_router(...)` into the public router. TLS termination,
mTLS between internal services, trusted proxy handling, deployment secrets,
and readiness/monitoring belong to the host/deployment layer. Neither listener
configures TLS itself; do not expose either listener directly to the internet.

## Security boundaries and remaining work

The service intentionally does not ship fake authentication, a sample
production trust registry, a permissive policy authorizer, or a software-key
production signer. It cannot be deployed as a production witness until those
interfaces are implemented and independently reviewed.

The default in-process rate limiter is per principal and per process and
is suitable only for local development or single-process testing. Multi-instance
production deployments MUST use
`WitnessServiceState::new_with_rate_limiter` with a shared implementation of
`PrincipalRateLimit` (for example, Redis-backed atomic limits), plus IP-level
controls at the trusted edge. Backend failures fail closed with service
unavailable. Add integration tests against real TLS PostgreSQL for concurrent
challenge replay, CAS races, migration upgrade, transaction aborts, and
read-after-write behavior. Add HSM/KMS conformance and failover tests, backup
restore reconciliation, and independent-operator quorum evidence before
production.
