-- Persist the complete canonical revoked-device set, not only its digest.
-- Existing rows remain NULL and therefore fail closed on decode until an
-- operator rebootsraps them from an authenticated root-authorized snapshot.
ALTER TABLE luo_mail_witness_heads
    ADD COLUMN revoked_devices_blob BYTEA;

ALTER TABLE luo_mail_witness_heads
    ADD CONSTRAINT luo_mail_witness_heads_revoked_devices_blob_shape
    CHECK (
        revoked_devices_blob IS NULL
        OR (
            octet_length(revoked_devices_blob) <= 8192
            AND octet_length(revoked_devices_blob) % 32 = 0
        )
    );

COMMENT ON COLUMN luo_mail_witness_heads.revoked_devices_blob IS
    'Canonical sorted concatenation of all revoked 32-byte device IDs. NULL denotes a legacy head that must be authenticatedly re-bootstrapped before advancement.';
