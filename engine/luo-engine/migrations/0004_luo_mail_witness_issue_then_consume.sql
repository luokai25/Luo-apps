-- Convert challenge rows from consume-on-insert to issue-then-consume.
-- Existing rows remain consumed; new rows are issued with consumed_at = NULL.

ALTER TABLE luo_mail_witness_challenges
    ALTER COLUMN consumed_at DROP DEFAULT,
    ALTER COLUMN consumed_at DROP NOT NULL;

COMMENT ON COLUMN luo_mail_witness_challenges.consumed_at IS
    'NULL while issued and unused; set atomically on first successful consumption.';
