# Luo Mail PostgreSQL Witness Head Store

This crate implements the durable PostgreSQL adapter for
`luo_mail_account_trust::WitnessHeadStore`.

## Security boundary

The adapter stores monotonic witness state. It does **not**:
- verify device or account-root signatures;
- establish that supplied root history is complete or current;
- authenticate witness policies or calculate quorum;
- sign witness receipts;
- make multiple database instances independent witnesses.

Callers must obtain a `RootAuthorizedTrustSnapshot` from the production
cryptographic verifier and validate the full root-history/checkpoint context
before calling `advance_witness_head`. Never expose the raw storage trait as a
public unauthenticated HTTP endpoint.

## Database setup

Apply the checked-in migrations using a dedicated migration role:

1. `migrations/0001_luo_mail_witness_heads.sql`
2. `migrations/0002_luo_mail_witness_head_cas.sql`
3. `migrations/0003_luo_mail_witness_challenges.sql`
4. `migrations/0004_luo_mail_witness_issue_then_consume.sql`

The adapter also exposes `PostgresWitnessHeadStore::apply_migrations()` for
controlled setup. It serializes migration runners with a PostgreSQL advisory
transaction lock, records applied versions in
`luo_mail_witness_schema_migrations`, and applies each migration in order in
one transaction. Run it with a dedicated migration role before service
startup; do not run schema migrations automatically on every service startup.
Give the runtime database role only the minimum permissions needed for head
reads, conditional writes, and challenge issuance/consumption.

Challenge lifecycle is issue-then-consume. The future HTTP service must
generate a 32-byte challenge with an operating-system CSPRNG, call
`issue_challenge()` to persist it for the authenticated account, and only then
return it to the client. `advance_and_sign_receipt()` atomically consumes that
pre-existing row with a conditional update matching the account, exact issue
and expiry times, and `consumed_at IS NULL`. A concurrent replay has one
winner; an unknown challenge, wrong account, altered timestamps, or reused
challenge cannot produce a receipt. Challenge windows must be nonzero, at most
ten minutes, unexpired at trusted server time, and may be issued no more than
five minutes in the future. A challenge is consumed before head CAS, so a CAS
conflict or process crash burns it and the caller must request a fresh one.
Authentication, CSPRNG generation, rate limiting, and challenge delivery remain
responsibilities of the HTTP service.

The connection string must explicitly include `sslmode=require`. The
`postgres` Rust driver does not accept libpq's `verify-full` spelling; the
adapter instead uses `postgres-native-tls` with the platform TLS connector,
which validates the certificate chain and server hostname. Use a trusted CA
and rotate database credentials through the deployment secret manager.


## Hardware-backed receipt signing

The production integration point is `advance_and_sign_receipt_with_signer()`,
which accepts the `WitnessReceiptSigner` interface. Implement it with a
managed HSM/KMS adapter: return the pinned P-256 SPKI and sign the exact
domain-separated message using P-256 ECDSA with SHA-256. The trust crate
canonicalizes the DER signature to low-S and verifies it against the supplied
SPKI before returning the receipt. The `SigningKey` convenience method is
for local development and tests only; production witness private keys must
never be loaded into the HTTP service or stored in PostgreSQL.

## Minimal integration

```rust
use luo_mail_account_trust::RootAuthorizedTrustSnapshot;
use luo_mail_witness_postgres::{PostgresWitnessHeadStore, WitnessReceiptAdvance};
use p256::ecdsa::SigningKey;

fn persist_and_attest(
    database_url: &str,
    snapshot: &RootAuthorizedTrustSnapshot,
    challenge: [u8; 32],
    witness_key: &SigningKey,
) -> Result<(), String> {
    let store = PostgresWitnessHeadStore::connect(database_url)?;
    let issued_at = 1_800_000_000;
    let expires_at = 1_800_000_300;
    let trusted_now = 1_800_000_100;
    // Generate this 32-byte value with an OS-backed CSPRNG before this call.
    store.issue_challenge(
        &snapshot.as_snapshot().account_id,
        &challenge,
        issued_at,
        expires_at,
        trusted_now,
    )?;
    match store.advance_and_sign_receipt(
        snapshot,
        challenge,
        issued_at,
        expires_at,
        trusted_now,
        witness_key,
    )? {
        WitnessReceiptAdvance::AdvancedWithReceipt(receipt)
        | WitnessReceiptAdvance::AlreadyCurrentWithReceipt(receipt) => {
            // Return the exact payload and DER signature to the authenticated client.
            let _signed_receipt = receipt;
            Ok(())
        }
        WitnessReceiptAdvance::Conflict => {
            Err("witness head changed concurrently; reload and re-verify".into())
        }
    }
}
```

A successful return from the storage operation is not yet a witness receipt.
The future witness service must commit durable state first, then sign a receipt
covering the exact snapshot hash, account ID, generation, challenge, witness
identity, and checkpoint metadata. Receipt issuance and multi-witness quorum
are intentionally not implemented in this crate.
