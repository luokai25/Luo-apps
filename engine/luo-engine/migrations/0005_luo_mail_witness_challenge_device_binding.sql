-- Bind each issued challenge to the authenticated device signing-key fingerprint.
-- NULL rows are legacy challenges and cannot be consumed by the bound API.
ALTER TABLE luo_mail_witness_challenges
    ADD COLUMN device_fingerprint BYTEA;

ALTER TABLE luo_mail_witness_challenges
    ADD CONSTRAINT luo_mail_witness_challenges_device_fingerprint_length
    CHECK (device_fingerprint IS NULL OR octet_length(device_fingerprint) = 32);

COMMENT ON COLUMN luo_mail_witness_challenges.device_fingerprint IS
    'Authenticated device signing-key fingerprint captured when the challenge is issued.';
