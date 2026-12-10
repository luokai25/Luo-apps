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

## Host integration

Construct `WitnessServiceState` with:

1. `PrincipalAuthenticator` backed by the production session/identity system.
2. `TrustContextProvider` backed by authenticated account/device records.
3. `WitnessPolicyAuthorizer` backed by this operator's own pinned policy
   authority and accepted policy epochs.
4. `PostgresWitnessHeadStore` connected with
   `sslmode=require` with native TLS certificate-chain and hostname verification.
5. `WitnessReceiptSigner` backed by a managed HSM/KMS key.

Then bind a Tokio listener and call `serve(listener, state)`. TLS termination,
mTLS between internal services, trusted proxy handling, deployment secrets,
and readiness/monitoring belong to the host/deployment layer. Do not expose
the listener directly to the public internet without that edge.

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
