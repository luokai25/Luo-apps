-- Shared principal request budgets for all replicas of one witness.
CREATE TABLE IF NOT EXISTS luo_mail_witness_principal_rate_limits (
    principal_id TEXT PRIMARY KEY
        CHECK (length(principal_id) BETWEEN 1 AND 256),
    window_started TIMESTAMPTZ NOT NULL,
    request_count BIGINT NOT NULL CHECK (request_count >= 1)
);

CREATE INDEX IF NOT EXISTS luo_mail_witness_principal_rate_limits_window_idx
    ON luo_mail_witness_principal_rate_limits (window_started);

COMMENT ON TABLE luo_mail_witness_principal_rate_limits IS
    'Shared per-principal rate-limit windows. Expired rows are pruned by the service adapter.';
