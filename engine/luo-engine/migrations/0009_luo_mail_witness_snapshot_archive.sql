-- Immutable archive of the exact public evidence used to authorize a witness head.
CREATE TABLE IF NOT EXISTS luo_mail_witness_snapshot_archive (
    account_id BYTEA NOT NULL CHECK (octet_length(account_id) = 32),
    snapshot_sha256 BYTEA NOT NULL CHECK (octet_length(snapshot_sha256) = 32),
    exact_snapshot_cbor BYTEA NOT NULL
        CHECK (octet_length(exact_snapshot_cbor) BETWEEN 1 AND 16384),
    device_signature_der BYTEA NOT NULL
        CHECK (octet_length(device_signature_der) BETWEEN 8 AND 72),
    account_root_signature_der BYTEA NOT NULL
        CHECK (octet_length(account_root_signature_der) BETWEEN 8 AND 72),
    device_signer_spki_der BYTEA NOT NULL
        CHECK (octet_length(device_signer_spki_der) BETWEEN 1 AND 512),
    active_root_spki_der BYTEA NOT NULL
        CHECK (octet_length(active_root_spki_der) BETWEEN 1 AND 512),
    archived_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (account_id, snapshot_sha256)
);

CREATE OR REPLACE FUNCTION luo_mail_witness_snapshot_archive_immutable()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'witness snapshot archive rows are immutable';
END;
$$;

DROP TRIGGER IF EXISTS luo_mail_witness_snapshot_archive_no_mutation
    ON luo_mail_witness_snapshot_archive;
CREATE TRIGGER luo_mail_witness_snapshot_archive_no_mutation
BEFORE UPDATE OR DELETE ON luo_mail_witness_snapshot_archive
FOR EACH ROW EXECUTE FUNCTION luo_mail_witness_snapshot_archive_immutable();

COMMENT ON TABLE luo_mail_witness_snapshot_archive IS
    'Append-only exact public evidence envelopes. Conflicting duplicate digests are rejected by the Rust adapter.';
