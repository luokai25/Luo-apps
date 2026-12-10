-- Keep the database-side CAS function consistent with the Rust witness reducer.
-- Device IDs are stored as a canonical concatenation of fixed-width 32-byte values.
CREATE OR REPLACE FUNCTION luo_mail_witness_revoked_set_is_subset(
    p_previous BYTEA,
    p_next BYTEA
)
RETURNS BOOLEAN
LANGUAGE plpgsql
IMMUTABLE
STRICT
AS $$
DECLARE
    previous_offset INTEGER;
    next_offset INTEGER;
    found_device BOOLEAN;
BEGIN
    IF octet_length(p_previous) > 8192 OR octet_length(p_next) > 8192
        OR octet_length(p_previous) % 32 <> 0
        OR octet_length(p_next) % 32 <> 0 THEN
        RETURN FALSE;
    END IF;

    FOR previous_offset IN 33..octet_length(p_previous) BY 32 LOOP
        IF substring(p_previous FROM previous_offset - 32 FOR 32) >=
           substring(p_previous FROM previous_offset FOR 32) THEN
            RETURN FALSE;
        END IF;
    END LOOP;
    FOR next_offset IN 33..octet_length(p_next) BY 32 LOOP
        IF substring(p_next FROM next_offset - 32 FOR 32) >=
           substring(p_next FROM next_offset FOR 32) THEN
            RETURN FALSE;
        END IF;
    END LOOP;

    FOR previous_offset IN 1..octet_length(p_previous) BY 32 LOOP
        found_device := FALSE;
        FOR next_offset IN 1..octet_length(p_next) BY 32 LOOP
            IF substring(p_previous FROM previous_offset FOR 32) =
               substring(p_next FROM next_offset FOR 32) THEN
                found_device := TRUE;
                EXIT;
            END IF;
        END LOOP;
        IF NOT found_device THEN
            RETURN FALSE;
        END IF;
    END LOOP;
    RETURN TRUE;
END;
$$;

CREATE OR REPLACE FUNCTION luo_mail_witness_advance_head(
    p_account_id BYTEA,
    p_expected_generation NUMERIC,
    p_expected_snapshot_sha256 BYTEA,
    p_next luo_mail_witness_heads
)
RETURNS BOOLEAN
LANGUAGE plpgsql
AS $$
BEGIN
    IF p_next.account_id IS DISTINCT FROM p_account_id
       OR p_next.revoked_devices_blob IS NULL
       OR octet_length(p_next.revoked_devices_blob) > 8192
       OR octet_length(p_next.revoked_devices_blob) % 32 <> 0
       OR NOT luo_mail_witness_revoked_set_is_subset(''::BYTEA, p_next.revoked_devices_blob) THEN
        RAISE EXCEPTION 'invalid witness replacement account or revoked-device state';
    END IF;

    IF p_expected_generation IS NULL AND p_expected_snapshot_sha256 IS NULL THEN
        IF p_next.generation <> 1 THEN
            RETURN FALSE;
        END IF;
        INSERT INTO luo_mail_witness_heads (
            account_id, generation, snapshot_sha256,
            checkpoint_sequence, checkpoint_sha256,
            active_root_fingerprint, rotation_sequence,
            revocation_sequence, revoked_devices_sha256, revoked_devices_blob,
            witness_policy_epoch, witness_policy_effective_checkpoint_sequence,
            witness_policy_sha256
        ) VALUES (
            p_next.account_id, p_next.generation, p_next.snapshot_sha256,
            p_next.checkpoint_sequence, p_next.checkpoint_sha256,
            p_next.active_root_fingerprint, p_next.rotation_sequence,
            p_next.revocation_sequence, p_next.revoked_devices_sha256,
            p_next.revoked_devices_blob, p_next.witness_policy_epoch,
            p_next.witness_policy_effective_checkpoint_sequence,
            p_next.witness_policy_sha256
        ) ON CONFLICT (account_id) DO NOTHING;
        RETURN FOUND;
    END IF;

    IF p_expected_generation IS NULL OR p_expected_snapshot_sha256 IS NULL
       OR octet_length(p_expected_snapshot_sha256) <> 32 THEN
        RETURN FALSE;
    END IF;

    UPDATE luo_mail_witness_heads AS current_head
    SET generation = p_next.generation,
        snapshot_sha256 = p_next.snapshot_sha256,
        checkpoint_sequence = p_next.checkpoint_sequence,
        checkpoint_sha256 = p_next.checkpoint_sha256,
        active_root_fingerprint = p_next.active_root_fingerprint,
        rotation_sequence = p_next.rotation_sequence,
        revocation_sequence = p_next.revocation_sequence,
        revoked_devices_sha256 = p_next.revoked_devices_sha256,
        revoked_devices_blob = p_next.revoked_devices_blob,
        witness_policy_epoch = p_next.witness_policy_epoch,
        witness_policy_effective_checkpoint_sequence =
            p_next.witness_policy_effective_checkpoint_sequence,
        witness_policy_sha256 = p_next.witness_policy_sha256,
        updated_at = CURRENT_TIMESTAMP
    WHERE current_head.account_id = p_account_id
      AND current_head.generation = p_expected_generation
      AND current_head.snapshot_sha256 = p_expected_snapshot_sha256
      AND current_head.revoked_devices_blob IS NOT NULL
      AND p_next.generation = p_expected_generation + 1
      AND p_next.checkpoint_sequence >= current_head.checkpoint_sequence
      AND (p_next.checkpoint_sequence > current_head.checkpoint_sequence
           OR p_next.checkpoint_sha256 = current_head.checkpoint_sha256)
      AND p_next.rotation_sequence >= current_head.rotation_sequence
      AND (p_next.rotation_sequence > current_head.rotation_sequence
           OR p_next.active_root_fingerprint = current_head.active_root_fingerprint)
      AND p_next.revocation_sequence >= current_head.revocation_sequence
      AND luo_mail_witness_revoked_set_is_subset(
          current_head.revoked_devices_blob, p_next.revoked_devices_blob)
      AND (p_next.revocation_sequence > current_head.revocation_sequence
           OR p_next.revoked_devices_sha256 = current_head.revoked_devices_sha256)
      AND p_next.witness_policy_epoch >= current_head.witness_policy_epoch
      AND ((p_next.witness_policy_epoch > current_head.witness_policy_epoch
            AND p_next.witness_policy_effective_checkpoint_sequence >
                current_head.witness_policy_effective_checkpoint_sequence)
           OR (p_next.witness_policy_epoch = current_head.witness_policy_epoch
               AND p_next.witness_policy_sha256 = current_head.witness_policy_sha256
               AND p_next.witness_policy_effective_checkpoint_sequence =
                   current_head.witness_policy_effective_checkpoint_sequence));
    RETURN FOUND;
END;
$$;
