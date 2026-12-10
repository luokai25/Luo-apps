-- The production Rust adapter uses its own transaction and row-lock CAS.
-- Do not expose the legacy database-side helper to arbitrary PUBLIC callers.
REVOKE ALL ON FUNCTION luo_mail_witness_advance_head(
    BYTEA, NUMERIC, BYTEA, luo_mail_witness_heads
) FROM PUBLIC;

REVOKE ALL ON FUNCTION luo_mail_witness_revoked_set_is_subset(
    BYTEA, BYTEA
) FROM PUBLIC;

COMMENT ON FUNCTION luo_mail_witness_advance_head(
    BYTEA, NUMERIC, BYTEA, luo_mail_witness_heads
) IS
    'Privileged internal CAS helper. Production service advances heads through the audited Rust transaction adapter; explicit DBA grants are required to call this function.';
