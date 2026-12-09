-- Single-use server-issued challenges for each independent Luo Mail witness.
-- A challenge is globally unique within this witness database. Expired rows may
-- be pruned only after the maximum receipt-verification/replay window has passed.

CREATE TABLE IF NOT EXISTS luo_mail_witness_challenges (
    challenge BYTEA PRIMARY KEY CHECK (octet_length(challenge) = 32),
    account_id BYTEA NOT NULL CHECK (octet_length(account_id) = 32),
    issued_at_unix_seconds NUMERIC(20, 0) NOT NULL CHECK (
        issued_at_unix_seconds BETWEEN 1 AND 18446744073709551615
    ),
    expires_at_unix_seconds NUMERIC(20, 0) NOT NULL CHECK (
        expires_at_unix_seconds BETWEEN 1 AND 18446744073709551615
    ),
    consumed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (expires_at_unix_seconds > issued_at_unix_seconds),
    CHECK (expires_at_unix_seconds - issued_at_unix_seconds <= 600)
);

CREATE INDEX IF NOT EXISTS luo_mail_witness_challenges_expiry_idx
    ON luo_mail_witness_challenges (expires_at_unix_seconds);
