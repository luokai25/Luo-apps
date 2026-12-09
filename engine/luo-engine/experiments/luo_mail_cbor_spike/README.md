# Luo Mail account trust protocol spike

This crate is an isolated protocol experiment. It is not linked to Luo Mail production account storage or message delivery.

## Safe call order

1. Establish the immutable genesis Account ID from the validated genesis-root SPKI.
2. Load a trust snapshot only after authenticating the snapshot-signing public key through the platform device identity. Verify that the supplied signer SPKI fingerprint matches the authenticated device identity, verify the detached signature over the exact snapshot bytes, and enforce a minimum generation obtained outside the snapshot.
3. Verify every root-rotation or device-revocation statement cryptographically using the current authenticated root and expected sequence before passing the returned statement to `AccountTrustState`.
4. Verify account-state checkpoints with `verify_account_state_checkpoint_at_trusted_time`, supplying the authenticated prior sequence/hash and trusted time. Only then call `apply_verified_checkpoint` with both the returned checkpoint and the exact original payload bytes.
5. Serialize with `encode_snapshot`, sign those exact bytes using a device-local P-256 key held by Android Keystore / the platform secure key store, and atomically persist the bytes plus detached signature. Never export private key material.
6. Advance the external monotonic generation floor only after the durable snapshot write succeeds. For multi-device rollback/equivocation resistance, reconcile against an independently witnessed remote checkpoint before trusting a restored state.

## Snapshot profile v1

The deterministic-CBOR map contains: version, immutable account ID, active-root fingerprint, rotation sequence, revocation sequence, local generation, checkpoint sequence, checkpoint payload SHA-256, and a sorted unique array of revoked device IDs. The current spike caps the revoked-device list at 256 entries and applies the crate's 16 KiB canonical-CBOR input limit.

The snapshot signature uses the domain `LUO-TRUST-SNAPSHOT-v1` and binds the account ID plus the exact original CBOR bytes. The verifier also requires the signer SPKI fingerprint to match the value pinned by authenticated device enrollment. A valid signature prevents undetected edits; it does **not** prevent replay of an older valid snapshot. The external generation floor or witnessed checkpoint is mandatory.

## Explicit non-goals / remaining work

- No Android Keystore adapter, atomic file/database transaction, or secure monotonic counter is implemented here.
- No remote transparency service, gossip/equivocation protocol, or offline-device revocation delivery is implemented here.
- No root-key recovery or un-revocation workflow is implemented here.
- The snapshot signer public key must be pinned to an authenticated device identity by the caller; this crate does not decide that enrollment policy.
- The reducers assume callers pass cryptographically verified statements. The APIs are deliberately named `apply_verified_*`; do not feed them raw network payloads.

Do not use this spike as a production security boundary until the platform adapters, recovery policy, and independent cryptographic review are complete.
