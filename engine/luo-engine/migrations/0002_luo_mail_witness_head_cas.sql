-- Atomic PostgreSQL compare-and-swap for one independent witness head.
-- The caller must first verify the account-root-authorized snapshot and all
-- external root-history/checkpoint evidence in the Rust trust layer.
-- This function commits as part of the caller's transaction; sign receipts
-- only after the transaction commits successfully.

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
    IF p_next.account_id IS DISTINCT FROM p_account_id THEN
        RAISE EXCEPTION 'witness replacement account mismatch';
    END IF;

    -- First checkpoint for an account: generation one only.
    IF p_expected_generation IS NULL AND p_expected_snapshot_sha256 IS NULL THEN
        IF p_next.generation <> 1 THEN
            RETURN FALSE;
        END IF;

        INSERT INTO luo_mail_witness_heads (
            account_id,
            generation,
            snapshot_sha256,
            checkpoint_sequence,
            checkpoint_sha256,
            active_root_fingerprint,
            rotation_sequence,
            revocation_sequence,
            revoked_devices_sha256,
            witness_policy_epoch,
            witness_policy_effective_checkpoint_sequence,
            witness_policy_sha256
        ) VALUES (
            p_next.account_id,
            p_next.generation,
            p_next.snapshot_sha256,
            p_next.checkpoint_sequence,
            p_next.checkpoint_sha256,
            p_next.active_root_fingerprint,
            p_next.rotation_sequence,
            p_next.revocation_sequence,
            p_next.revoked_devices_sha256,
            p_next.witness_policy_epoch,
            p_next.witness_policy_effective_checkpoint_sequence,
            p_next.witness_policy_sha256
        )
        ON CONFLICT (account_id) DO NOTHING;

        RETURN FOUND;
    END IF;

    -- A partial expected head is never a valid CAS token.
    IF p_expected_generation IS NULL OR p_expected_snapshot_sha256 IS NULL
        OR octet_length(p_expected_snapshot_sha256) <> 32 THEN
        RETURN FALSE;
    END IF;

    UPDATE luo_mail_witness_heads AS current_head
    SET
        generation = p_next.generation,
        snapshot_sha256 = p_next.snapshot_sha256,
        checkpoint_sequence = p_next.checkpoint_sequence,
        checkpoint_sha256 = p_next.checkpoint_sha256,
        active_root_fingerprint = p_next.active_root_fingerprint,
        rotation_sequence = p_next.rotation_sequence,
        revocation_sequence = p_next.revocation_sequence,
        revoked_devices_sha256 = p_next.revoked_devices_sha256,
        witness_policy_epoch = p_next.witness_policy_epoch,
        witness_policy_effective_checkpoint_sequence =
            p_next.witness_policy_effective_checkpoint_sequence,
        witness_policy_sha256 = p_next.witness_policy_sha256,
        updated_at = CURRENT_TIMESTAMP
    WHERE current_head.account_id = p_account_id
      AND current_head.generation = p_expected_generation
      AND current_head.snapshot_sha256 = p_expected_snapshot_sha256
      AND p_next.generation = p_expected_generation + 1
      AND p_next.checkpoint_sequence >= current_head.checkpoint_sequence
      AND (
          p_next.checkpoint_sequence > current_head.checkpoint_sequence
          OR p_next.checkpoint_sha256 = current_head.checkpoint_sha256
      )
      AND p_next.rotation_sequence >= current_head.rotation_sequence
      AND (
          p_next.rotation_sequence > current_head.rotation_sequence
          OR p_next.active_root_fingerprint = current_head.active_root_fingerprint
      )
      AND p_next.revocation_sequence >= current_head.revocation_sequence
      AND (
          p_next.revocation_sequence > current_head.revocation_sequence
          OR p_next.revoked_devices_sha256 = current_head.revoked_devices_sha256
      )
      AND p_next.witness_policy_epoch >= current_head.witness_policy_epoch
      AND (
          (
              p_next.witness_policy_epoch > current_head.witness_policy_epoch
              AND p_next.witness_policy_effective_checkpoint_sequence >
                  current_head.witness_policy_effective_checkpoint_sequence
          )
          OR (
              p_next.witness_policy_epoch = current_head.witness_policy_epoch
              AND p_next.witness_policy_sha256 = current_head.witness_policy_sha256
              AND p_next.witness_policy_effective_checkpoint_sequence =
                  current_head.witness_policy_effective_checkpoint_sequence
          )
      );

    RETURN FOUND;
END;
$$;
