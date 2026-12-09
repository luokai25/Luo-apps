-- Luo Mail independent witness monotonic-head schema (PostgreSQL).
-- This migration creates storage only; it does not itself implement the
-- transactional CAS API or issue signed witness receipts.

CREATE TABLE IF NOT EXISTS luo_mail_witness_heads (
    account_id BYTEA PRIMARY KEY CHECK (octet_length(account_id) = 32),
    generation NUMERIC(20, 0) NOT NULL CHECK (
        generation BETWEEN 1 AND 18446744073709551615
    ),
    snapshot_sha256 BYTEA NOT NULL CHECK (octet_length(snapshot_sha256) = 32),
    checkpoint_sequence NUMERIC(20, 0) NOT NULL CHECK (
        checkpoint_sequence BETWEEN 0 AND 18446744073709551615
    ),
    checkpoint_sha256 BYTEA NOT NULL CHECK (octet_length(checkpoint_sha256) = 32),
    active_root_fingerprint BYTEA NOT NULL CHECK (
        octet_length(active_root_fingerprint) = 32
    ),
    rotation_sequence NUMERIC(20, 0) NOT NULL CHECK (
        rotation_sequence BETWEEN 0 AND 18446744073709551615
    ),
    revocation_sequence NUMERIC(20, 0) NOT NULL CHECK (
        revocation_sequence BETWEEN 0 AND 18446744073709551615
    ),
    revoked_devices_sha256 BYTEA NOT NULL CHECK (
        octet_length(revoked_devices_sha256) = 32
    ),
    witness_policy_epoch NUMERIC(20, 0) NOT NULL CHECK (
        witness_policy_epoch BETWEEN 0 AND 18446744073709551615
    ),
    witness_policy_effective_checkpoint_sequence NUMERIC(20, 0) NOT NULL CHECK (
        witness_policy_effective_checkpoint_sequence BETWEEN 0 AND 18446744073709551615
    ),
    witness_policy_sha256 BYTEA NOT NULL CHECK (
        octet_length(witness_policy_sha256) = 32
    ),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS luo_mail_witness_heads_updated_at_idx
    ON luo_mail_witness_heads (updated_at);
