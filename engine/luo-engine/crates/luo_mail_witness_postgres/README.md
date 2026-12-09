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

The adapter also exposes `PostgresWitnessHeadStore::apply_migrations()` for
controlled setup. Do not run schema migrations automatically on every service
startup. Give the runtime database role only the minimum permissions needed
for head reads and conditional writes.

The connection string must explicitly include `sslmode=verify-full`. The
adapter uses the platform TLS implementation to validate the database
certificate and hostname. Use a trusted CA and rotate database credentials
through the deployment secret manager.

## Minimal integration

```rust
use luo_mail_account_trust::{advance_witness_head, RootAuthorizedTrustSnapshot};
use luo_mail_witness_postgres::PostgresWitnessHeadStore;

fn persist_verified(
    database_url: &str,
    snapshot: &RootAuthorizedTrustSnapshot,
) -> Result<(), String> {
    let store = PostgresWitnessHeadStore::connect(database_url)?;
    match advance_witness_head(&store, snapshot)? {
        luo_mail_account_trust::WitnessAdvanceResult::Advanced
        | luo_mail_account_trust::WitnessAdvanceResult::AlreadyCurrent => Ok(()),
        luo_mail_account_trust::WitnessAdvanceResult::Conflict => {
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
