//! Durable PostgreSQL adapter for the Luo Mail witness-head CAS contract.
//!
//! The caller must cryptographically verify a root-authorized snapshot before
//! advancing a head. This crate stores monotonic state; it does not verify
//! account signatures, issue witness receipts, or establish independent
//! witness quorum.

use luo_mail_account_trust::{
    advance_witness_head, advance_witness_head_from_quorum_anchor,
    sign_witness_head_receipt_with_signer, RootAuthorizedTrustSnapshot,
    RootAuthorizedTrustSnapshotEvidence, SignedWitnessHeadReceipt, WitnessAdvanceResult,
    WitnessHead, WitnessHeadStore, WitnessQuorumFreshnessAnchor, WitnessReceiptSigner,
};
use postgres::{Client, Row, Transaction};
use postgres_native_tls::MakeTlsConnector;
use sha2::{Digest, Sha256};
use std::sync::{Mutex, MutexGuard};

/// Result of committing a head and, only afterward, signing its receipt.
pub enum WitnessReceiptAdvance {
    AdvancedWithReceipt(SignedWitnessHeadReceipt),
    AlreadyCurrentWithReceipt(SignedWitnessHeadReceipt),
    Conflict,
}

/// Server-issued challenge metadata bound to one authenticated device identity.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct WitnessChallengeBinding {
    pub device_fingerprint: [u8; 32],
    pub challenge: [u8; 32],
    pub issued_at_unix_seconds: u64,
    pub expires_at_unix_seconds: u64,
    pub trusted_now_unix_seconds: u64,
}

/// A single witness operator's PostgreSQL-backed monotonic head store.
pub struct PostgresWitnessHeadStore {
    client: Mutex<Client>,
}

impl PostgresWitnessHeadStore {
    /// Connects to PostgreSQL using the supplied connection string.
    ///
    /// Configure TLS and database credentials in the deployment environment.
    ///
    /// rust-postgres accepts `sslmode=require` (not libpq's
    /// `verify-full` spelling). Certificate-chain and hostname verification
    /// are enforced by the default native-tls connector; invalid certificates
    /// are never accepted.
    pub fn connect(connection_string: &str) -> Result<Self, String> {
        if !connection_string.contains("sslmode=require") {
            return Err("PostgreSQL witness connections require sslmode=require with native TLS verification".into());
        }
        let native_tls = native_tls::TlsConnector::new()
            .map_err(|error| format!("initialize PostgreSQL TLS: {error}"))?;
        let tls = MakeTlsConnector::new(native_tls);
        let client = Client::connect(connection_string, tls)
            .map_err(|error| format!("connect to witness database with verified TLS: {error}"))?;
        Ok(Self {
            client: Mutex::new(client),
        })
    }

    /// Applies ordered migrations once, under a PostgreSQL transaction-scoped lock.
    ///
    /// Use a dedicated migration-capable role before starting the service.
    /// The runtime role should not have schema mutation privileges.
    pub fn apply_migrations(&self) -> Result<(), String> {
        let mut client = self.lock_client()?;
        let mut transaction = client.transaction().map_err(db_error)?;
        transaction
            .query_one("SELECT pg_advisory_xact_lock(1280268109, 1)", &[])
            .map_err(db_error)?;
        transaction
            .batch_execute(
                "CREATE TABLE IF NOT EXISTS luo_mail_witness_schema_migrations (
                    version INTEGER PRIMARY KEY,
                    applied_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
                )",
            )
            .map_err(db_error)?;

        let migrations: &[(i32, &str)] = &[
            (
                1,
                include_str!("../../../migrations/0001_luo_mail_witness_heads.sql"),
            ),
            (
                2,
                include_str!("../../../migrations/0002_luo_mail_witness_head_cas.sql"),
            ),
            (
                3,
                include_str!("../../../migrations/0003_luo_mail_witness_challenges.sql"),
            ),
            (
                4,
                include_str!("../../../migrations/0004_luo_mail_witness_issue_then_consume.sql"),
            ),
            (
                5,
                include_str!(
                    "../../../migrations/0005_luo_mail_witness_challenge_device_binding.sql"
                ),
            ),
            (
                6,
                include_str!("../../../migrations/0006_luo_mail_witness_revoked_device_set.sql"),
            ),
            (
                7,
                include_str!("../../../migrations/0007_luo_mail_witness_revocation_cas.sql"),
            ),
            (
                8,
                include_str!("../../../migrations/0008_luo_mail_witness_restrict_cas_function.sql"),
            ),
            (
                9,
                include_str!("../../../migrations/0009_luo_mail_witness_snapshot_archive.sql"),
            ),
            (
                10,
                include_str!("../../../migrations/0010_luo_mail_witness_principal_rate_limits.sql"),
            ),
        ];

        for (version, sql) in migrations {
            let already_applied = transaction
                .query_opt(
                    "SELECT version FROM luo_mail_witness_schema_migrations WHERE version = $1",
                    &[version],
                )
                .map_err(db_error)?
                .is_some();
            if !already_applied {
                transaction.batch_execute(sql).map_err(db_error)?;
                transaction
                    .execute(
                        "INSERT INTO luo_mail_witness_schema_migrations (version) VALUES ($1)",
                        &[version],
                    )
                    .map_err(db_error)?;
            }
        }

        transaction.commit().map_err(db_error)
    }

    /// Persists a freshly generated challenge before it is sent to a client.
    ///
    /// Generate `challenge` with an operating-system CSPRNG in the service.
    /// The database uniqueness constraint prevents accidental reuse. The
    /// authenticated device fingerprint is stored with the challenge and is
    /// required again during atomic consumption.
    pub fn issue_challenge(
        &self,
        account_id: &[u8; 32],
        device_fingerprint: &[u8; 32],
        challenge: &[u8; 32],
        issued_at_unix_seconds: u64,
        expires_at_unix_seconds: u64,
        trusted_now_unix_seconds: u64,
    ) -> Result<(), String> {
        if challenge.iter().all(|byte| *byte == 0) {
            return Err("witness challenge must not be all zeroes".into());
        }
        validate_challenge_window(
            issued_at_unix_seconds,
            expires_at_unix_seconds,
            trusted_now_unix_seconds,
        )?;
        let mut client = self.lock_client()?;
        let inserted = client
            .execute(
                "INSERT INTO luo_mail_witness_challenges
                    (challenge, account_id, issued_at_unix_seconds, expires_at_unix_seconds, device_fingerprint)
                 VALUES ($1, $2, $3::text::numeric, $4::text::numeric, $5)
                 ON CONFLICT (challenge) DO NOTHING",
                &[
                    &&challenge[..],
                    &&account_id[..],
                    &issued_at_unix_seconds.to_string(),
                    &expires_at_unix_seconds.to_string(),
                    &&device_fingerprint[..],
                ],
            )
            .map_err(db_error)?;
        if inserted != 1 {
            return Err("witness challenge collision; generate a fresh challenge".into());
        }
        Ok(())
    }

    /// Atomically consumes a challenge that was previously issued and persisted.
    ///
    /// Account binding, exact timestamps, expiry, and the unconsumed state are
    /// checked in the same conditional UPDATE. Concurrent replays can have
    /// only one winner.
    pub fn consume_challenge(
        &self,
        account_id: &[u8; 32],
        device_fingerprint: &[u8; 32],
        challenge: &[u8; 32],
        issued_at_unix_seconds: u64,
        expires_at_unix_seconds: u64,
        trusted_now_unix_seconds: u64,
    ) -> Result<bool, String> {
        if challenge.iter().all(|byte| *byte == 0) {
            return Err("witness challenge must not be all zeroes".into());
        }
        validate_challenge_window(
            issued_at_unix_seconds,
            expires_at_unix_seconds,
            trusted_now_unix_seconds,
        )?;
        let mut client = self.lock_client()?;
        let consumed = client
            .execute(
                "UPDATE luo_mail_witness_challenges
                 SET consumed_at = CURRENT_TIMESTAMP
                 WHERE challenge = $1
                   AND account_id = $2
                   AND device_fingerprint = $5
                   AND issued_at_unix_seconds = $3::text::numeric
                   AND expires_at_unix_seconds = $4::text::numeric
                   AND expires_at_unix_seconds >
                       FLOOR(EXTRACT(EPOCH FROM clock_timestamp()))::numeric
                   AND consumed_at IS NULL",
                &[
                    &&challenge[..],
                    &&account_id[..],
                    &issued_at_unix_seconds.to_string(),
                    &expires_at_unix_seconds.to_string(),
                    &&device_fingerprint[..],
                ],
            )
            .map_err(db_error)?;
        Ok(consumed == 1)
    }

    /// Stores the exact public evidence envelope for a root-authorized snapshot.
    ///
    /// The archive is append-only. An identical retry is idempotent; the same
    /// account/digest paired with any different byte is treated as corruption
    /// or equivocation and fails closed. The digest is recomputed locally.
    fn archive_snapshot_evidence(
        &self,
        account_id: &[u8; 32],
        snapshot_sha256: &[u8; 32],
        evidence: &RootAuthorizedTrustSnapshotEvidence,
    ) -> Result<(), String> {
        validate_archive_evidence(account_id, snapshot_sha256, evidence)?;
        let mut client = self.lock_client()?;
        client
            .execute(
                "INSERT INTO luo_mail_witness_snapshot_archive
                (account_id, snapshot_sha256, exact_snapshot_cbor,
                 device_signature_der, account_root_signature_der,
                 device_signer_spki_der, active_root_spki_der)
             VALUES ($1, $2, $3, $4, $5, $6, $7)
             ON CONFLICT (account_id, snapshot_sha256) DO NOTHING",
                &[
                    &&account_id[..],
                    &&snapshot_sha256[..],
                    &evidence.exact_snapshot_cbor,
                    &evidence.device_signature_der,
                    &evidence.account_root_signature_der,
                    &evidence.device_signer_spki_der,
                    &evidence.active_root_spki_der,
                ],
            )
            .map_err(db_error)?;

        let stored = client
            .query_one(
                "SELECT exact_snapshot_cbor, device_signature_der,
                    account_root_signature_der, device_signer_spki_der,
                    active_root_spki_der
             FROM luo_mail_witness_snapshot_archive
             WHERE account_id = $1 AND snapshot_sha256 = $2",
                &[&&account_id[..], &&snapshot_sha256[..]],
            )
            .map_err(db_error)?;
        let exact_match = stored.get::<_, Vec<u8>>(0) == evidence.exact_snapshot_cbor
            && stored.get::<_, Vec<u8>>(1) == evidence.device_signature_der
            && stored.get::<_, Vec<u8>>(2) == evidence.account_root_signature_der
            && stored.get::<_, Vec<u8>>(3) == evidence.device_signer_spki_der
            && stored.get::<_, Vec<u8>>(4) == evidence.active_root_spki_der;
        if !exact_match {
            return Err(
                "immutable witness archive digest collision or conflicting evidence".into(),
            );
        }
        Ok(())
    }

    /// Retrieves the exact archived public envelope by immutable account and digest.
    pub fn load_archived_snapshot_evidence(
        &self,
        account_id: &[u8; 32],
        snapshot_sha256: &[u8; 32],
    ) -> Result<Option<RootAuthorizedTrustSnapshotEvidence>, String> {
        let mut client = self.lock_client()?;
        let row = client
            .query_opt(
                "SELECT exact_snapshot_cbor, device_signature_der,
                    account_root_signature_der, device_signer_spki_der,
                    active_root_spki_der
             FROM luo_mail_witness_snapshot_archive
             WHERE account_id = $1 AND snapshot_sha256 = $2",
                &[&&account_id[..], &&snapshot_sha256[..]],
            )
            .map_err(db_error)?;
        let Some(row) = row else {
            return Ok(None);
        };
        let evidence = RootAuthorizedTrustSnapshotEvidence {
            exact_snapshot_cbor: row.get(0),
            device_signature_der: row.get(1),
            account_root_signature_der: row.get(2),
            device_signer_spki_der: row.get(3),
            active_root_spki_der: row.get(4),
        };
        validate_archive_evidence(account_id, snapshot_sha256, &evidence)?;
        Ok(Some(evidence))
    }

    /// Commits a verified head transition and signs its receipt only afterward.
    ///
    /// The challenge is durably consumed first. A failed CAS burns it safely;
    /// callers must obtain a new challenge before retrying. The receipt is
    /// created only after the head transaction commits and read-back matches.
    pub fn advance_and_sign_receipt(
        &self,
        candidate: &RootAuthorizedTrustSnapshot,
        challenge: &WitnessChallengeBinding,
        witness_signing_key: &p256::ecdsa::SigningKey,
    ) -> Result<WitnessReceiptAdvance, String> {
        self.advance_and_sign_receipt_with_signer(candidate, challenge, witness_signing_key)
    }

    /// Commits a verified head transition and signs through an abstract signer.
    ///
    /// This is the production integration point for a managed HSM/KMS signer.
    /// The challenge is consumed before CAS; a failed CAS burns it. The
    /// signature is produced only after commit and an exact head read-back.
    pub fn advance_and_sign_receipt_with_signer(
        &self,
        candidate: &RootAuthorizedTrustSnapshot,
        challenge: &WitnessChallengeBinding,
        witness_signer: &dyn WitnessReceiptSigner,
    ) -> Result<WitnessReceiptAdvance, String> {
        let account_id = &candidate.as_snapshot().account_id;
        if !self.consume_challenge(
            account_id,
            &challenge.device_fingerprint,
            &challenge.challenge,
            challenge.issued_at_unix_seconds,
            challenge.expires_at_unix_seconds,
            challenge.trusted_now_unix_seconds,
        )? {
            return Err("witness challenge has already been consumed".into());
        }
        let outcome = advance_witness_head(self, candidate)?;
        let already_current = match outcome {
            WitnessAdvanceResult::Conflict => return Ok(WitnessReceiptAdvance::Conflict),
            WitnessAdvanceResult::Advanced => false,
            WitnessAdvanceResult::AlreadyCurrent => true,
        };
        let expected_snapshot_hash = candidate.exact_snapshot_sha256();
        let committed_head = self
            .load_head(&candidate.as_snapshot().account_id)?
            .ok_or_else(|| "witness head missing after successful CAS".to_string())?;
        if committed_head.generation != candidate.as_snapshot().generation
            || &committed_head.snapshot_sha256 != expected_snapshot_hash
        {
            return Err("witness head changed before receipt signing".into());
        }
        let receipt = sign_witness_head_receipt_with_signer(
            &committed_head,
            challenge.challenge,
            challenge.issued_at_unix_seconds,
            challenge.expires_at_unix_seconds,
            witness_signer,
        )?;
        Ok(if already_current {
            WitnessReceiptAdvance::AlreadyCurrentWithReceipt(receipt)
        } else {
            WitnessReceiptAdvance::AdvancedWithReceipt(receipt)
        })
    }

    /// Consume a challenge, establish the exact quorum-certified baseline,
    /// advance only from that baseline, commit, read back, then sign.
    pub fn advance_and_sign_receipt_with_quorum_anchor(
        &self,
        candidate: &RootAuthorizedTrustSnapshot,
        anchor: &WitnessQuorumFreshnessAnchor,
        challenge: &WitnessChallengeBinding,
        witness_signer: &dyn WitnessReceiptSigner,
    ) -> Result<WitnessReceiptAdvance, String> {
        if anchor.challenge() != challenge.challenge {
            return Err("freshness anchor is not bound to the consumed request challenge".into());
        }
        let account_id = &candidate.as_snapshot().account_id;
        if !self.consume_challenge(
            account_id,
            &challenge.device_fingerprint,
            &challenge.challenge,
            challenge.issued_at_unix_seconds,
            challenge.expires_at_unix_seconds,
            challenge.trusted_now_unix_seconds,
        )? {
            return Err("witness challenge has already been consumed".into());
        }
        // Archive first: a crash may leave a harmless orphan envelope, but
        // an accepted head can never exist without its exact signed evidence.
        self.archive_snapshot_evidence(
            account_id,
            candidate.exact_snapshot_sha256(),
            candidate.evidence(),
        )?;
        let outcome = advance_witness_head_from_quorum_anchor(self, candidate, anchor)?;
        let already_current = match outcome {
            WitnessAdvanceResult::Conflict => return Ok(WitnessReceiptAdvance::Conflict),
            WitnessAdvanceResult::Advanced => false,
            WitnessAdvanceResult::AlreadyCurrent => true,
        };
        let expected_snapshot_hash = candidate.exact_snapshot_sha256();
        let committed_head = self
            .load_head(&candidate.as_snapshot().account_id)?
            .ok_or_else(|| "witness head missing after successful CAS".to_string())?;
        if committed_head.generation != candidate.as_snapshot().generation
            || &committed_head.snapshot_sha256 != expected_snapshot_hash
        {
            return Err("witness head changed before receipt signing".into());
        }
        let receipt = sign_witness_head_receipt_with_signer(
            &committed_head,
            challenge.challenge,
            challenge.issued_at_unix_seconds,
            challenge.expires_at_unix_seconds,
            witness_signer,
        )?;
        Ok(if already_current {
            WitnessReceiptAdvance::AlreadyCurrentWithReceipt(receipt)
        } else {
            WitnessReceiptAdvance::AdvancedWithReceipt(receipt)
        })
    }

    /// Atomically checks and records a principal's rolling-window budget.
    ///
    /// State is shared by every service replica using this database. Expired
    /// rows are pruned opportunistically; deployments should still monitor
    /// table growth and retain a routine vacuum policy.
    pub fn check_principal_rate_limit(
        &self,
        principal: &str,
        max_requests: i64,
        window_seconds: i64,
    ) -> Result<bool, String> {
        if principal.is_empty()
            || principal.len() > 256
            || principal.bytes().any(|byte| byte.is_ascii_control())
            || !(1..=10_000).contains(&max_requests)
            || !(1..=86_400).contains(&window_seconds)
        {
            return Err("invalid shared witness rate-limit parameters".into());
        }

        let mut client = self.lock_client()?;
        let cleanup_after_seconds = window_seconds.saturating_mul(10) as f64;
        client.execute(
            "DELETE FROM luo_mail_witness_principal_rate_limits
             WHERE window_started < clock_timestamp() - make_interval(secs => $1::double precision)",
            &[&cleanup_after_seconds],
        ).map_err(db_error)?;

        let row = client
            .query_one(
                "INSERT INTO luo_mail_witness_principal_rate_limits
                    (principal_id, window_started, request_count)
                 VALUES ($1, clock_timestamp(), 1)
                 ON CONFLICT (principal_id) DO UPDATE SET
                    window_started = CASE
                        WHEN luo_mail_witness_principal_rate_limits.window_started
                             <= clock_timestamp() - make_interval(secs => $3::double precision)
                        THEN clock_timestamp()
                        ELSE luo_mail_witness_principal_rate_limits.window_started
                    END,
                    request_count = CASE
                        WHEN luo_mail_witness_principal_rate_limits.window_started
                             <= clock_timestamp() - make_interval(secs => $3::double precision)
                        THEN 1
                        ELSE LEAST(
                            luo_mail_witness_principal_rate_limits.request_count + 1,
                            $2::bigint + 1::bigint
                        )
                    END
                 RETURNING request_count",
                &[&principal, &max_requests, &(window_seconds as f64)],
            )
            .map_err(db_error)?;
        let count: i64 = row.get(0);
        Ok(count <= max_requests)
    }

    fn lock_client(&self) -> Result<MutexGuard<'_, Client>, String> {
        self.client
            .lock()
            .map_err(|_| "witness database client mutex poisoned".to_string())
    }
}

fn validate_archive_evidence(
    account_id: &[u8; 32],
    snapshot_sha256: &[u8; 32],
    evidence: &RootAuthorizedTrustSnapshotEvidence,
) -> Result<(), String> {
    if evidence.exact_snapshot_cbor.is_empty() || evidence.exact_snapshot_cbor.len() > 16 * 1024 {
        return Err("archived snapshot CBOR exceeds strict profile bounds".into());
    }
    for (name, signature) in [
        ("device", evidence.device_signature_der.as_slice()),
        (
            "account root",
            evidence.account_root_signature_der.as_slice(),
        ),
    ] {
        if !(8..=72).contains(&signature.len()) {
            return Err(format!(
                "archived {name} signature length outside P-256 DER bounds"
            ));
        }
    }
    for (name, spki) in [
        ("device", evidence.device_signer_spki_der.as_slice()),
        ("active root", evidence.active_root_spki_der.as_slice()),
    ] {
        if spki.is_empty() || spki.len() > 512 {
            return Err(format!(
                "archived {name} SPKI length outside profile bounds"
            ));
        }
    }
    let actual: [u8; 32] = Sha256::digest(&evidence.exact_snapshot_cbor).into();
    if &actual != snapshot_sha256 {
        return Err("archived snapshot bytes do not match the supplied digest".into());
    }
    if account_id.iter().all(|byte| *byte == 0) {
        return Err("archived account ID must not be zero".into());
    }
    Ok(())
}

fn validate_challenge_window(
    issued_at: u64,
    expires_at: u64,
    trusted_now: u64,
) -> Result<(), String> {
    if issued_at == 0 || expires_at <= issued_at || trusted_now == 0 {
        return Err("witness challenge timestamps must be nonzero and ordered".into());
    }
    if expires_at - issued_at > 600 {
        return Err("witness challenge lifetime exceeds ten minutes".into());
    }
    if issued_at > trusted_now.saturating_add(300) {
        return Err("witness challenge issue time is too far in the future".into());
    }
    if trusted_now >= expires_at {
        return Err("witness challenge has expired".into());
    }
    Ok(())
}

fn fixed_digest(value: Vec<u8>, field: &str) -> Result<[u8; 32], String> {
    value
        .try_into()
        .map_err(|_| format!("database {field} must be exactly 32 bytes"))
}

fn parse_counter(value: String, field: &str) -> Result<u64, String> {
    value
        .parse::<u64>()
        .map_err(|_| format!("database {field} is not a valid unsigned 64-bit counter"))
}

fn encode_revoked_devices(devices: &std::collections::BTreeSet<[u8; 32]>) -> Vec<u8> {
    devices
        .iter()
        .flat_map(|device| device.iter().copied())
        .collect()
}

fn decode_revoked_devices(
    blob: Option<Vec<u8>>,
) -> Result<std::collections::BTreeSet<[u8; 32]>, String> {
    let blob = blob.ok_or_else(|| {
        "legacy witness head has no durable revoked-device set; authenticated rebootstrap required"
            .to_string()
    })?;
    if blob.len() > 256 * 32 {
        return Err("stored revoked-device set has an invalid encoded length".into());
    }
    let (chunks, remainder) = blob.as_chunks::<32>();
    if !remainder.is_empty() {
        return Err("stored revoked-device set has an invalid encoded length".into());
    }
    let mut devices = std::collections::BTreeSet::new();
    let mut previous: Option<[u8; 32]> = None;
    for device in chunks {
        if previous.is_some_and(|value| value >= *device) {
            return Err("stored revoked-device set is not strictly sorted and unique".into());
        }
        devices.insert(*device);
        previous = Some(*device);
    }
    Ok(devices)
}

fn revoked_devices_digest(devices: &std::collections::BTreeSet<[u8; 32]>) -> [u8; 32] {
    let mut hasher = Sha256::new();
    hasher.update(b"LUO-WITNESS-REVOKED-DEVICES-v1");
    for device in devices {
        hasher.update(device);
    }
    hasher.finalize().into()
}

fn decode_head(row: &Row) -> Result<WitnessHead, String> {
    let revoked_devices =
        decode_revoked_devices(row.try_get("revoked_devices_blob").map_err(db_error)?)?;
    let revoked_devices_sha256 = fixed_digest(
        row.try_get("revoked_devices_sha256").map_err(db_error)?,
        "revoked_devices_sha256",
    )?;
    if revoked_devices_digest(&revoked_devices) != revoked_devices_sha256 {
        return Err("stored revoked-device set does not match its authenticated digest".into());
    }
    Ok(WitnessHead {
        account_id: fixed_digest(row.try_get("account_id").map_err(db_error)?, "account_id")?,
        generation: parse_counter(row.try_get("generation").map_err(db_error)?, "generation")?,
        snapshot_sha256: fixed_digest(
            row.try_get("snapshot_sha256").map_err(db_error)?,
            "snapshot_sha256",
        )?,
        checkpoint_sequence: parse_counter(
            row.try_get("checkpoint_sequence").map_err(db_error)?,
            "checkpoint_sequence",
        )?,
        checkpoint_sha256: fixed_digest(
            row.try_get("checkpoint_sha256").map_err(db_error)?,
            "checkpoint_sha256",
        )?,
        active_root_fingerprint: fixed_digest(
            row.try_get("active_root_fingerprint").map_err(db_error)?,
            "active_root_fingerprint",
        )?,
        rotation_sequence: parse_counter(
            row.try_get("rotation_sequence").map_err(db_error)?,
            "rotation_sequence",
        )?,
        revocation_sequence: parse_counter(
            row.try_get("revocation_sequence").map_err(db_error)?,
            "revocation_sequence",
        )?,
        revoked_devices_sha256,
        revoked_devices,
        witness_policy_epoch: parse_counter(
            row.try_get("witness_policy_epoch").map_err(db_error)?,
            "witness_policy_epoch",
        )?,
        witness_policy_effective_checkpoint_sequence: parse_counter(
            row.try_get("witness_policy_effective_checkpoint_sequence")
                .map_err(db_error)?,
            "witness_policy_effective_checkpoint_sequence",
        )?,
        witness_policy_sha256: fixed_digest(
            row.try_get("witness_policy_sha256").map_err(db_error)?,
            "witness_policy_sha256",
        )?,
    })
}

fn db_error(error: postgres::Error) -> String {
    format!("witness database operation failed: {error}")
}

const SELECT_HEAD: &str = "
    SELECT account_id,
           generation::text AS generation,
           snapshot_sha256,
           checkpoint_sequence::text AS checkpoint_sequence,
           checkpoint_sha256,
           active_root_fingerprint,
           rotation_sequence::text AS rotation_sequence,
           revocation_sequence::text AS revocation_sequence,
           revoked_devices_sha256,
           revoked_devices_blob,
           witness_policy_epoch::text AS witness_policy_epoch,
           witness_policy_effective_checkpoint_sequence::text
               AS witness_policy_effective_checkpoint_sequence,
           witness_policy_sha256
    FROM luo_mail_witness_heads
    WHERE account_id = $1
";

fn validate_transition(previous: &WitnessHead, next: &WitnessHead) -> Result<(), String> {
    if previous.account_id != next.account_id {
        return Err("witness account ID cannot change".into());
    }
    if next.generation
        != previous
            .generation
            .checked_add(1)
            .ok_or_else(|| "witness generation overflow".to_string())?
    {
        return Err("witness generation must advance by exactly one".into());
    }
    if next.checkpoint_sequence < previous.checkpoint_sequence
        || (next.checkpoint_sequence == previous.checkpoint_sequence
            && next.checkpoint_sha256 != previous.checkpoint_sha256)
    {
        return Err("witness checkpoint rollback or equivocation".into());
    }
    if next.rotation_sequence < previous.rotation_sequence
        || (next.rotation_sequence == previous.rotation_sequence
            && next.active_root_fingerprint != previous.active_root_fingerprint)
    {
        return Err("account root changed without a newer rotation".into());
    }
    if next.revocation_sequence < previous.revocation_sequence {
        return Err("revocation sequence rollback".into());
    }
    if !previous.revoked_devices.is_subset(&next.revoked_devices) {
        return Err("a revoked device cannot be removed from witness history".into());
    }
    if next.revocation_sequence == previous.revocation_sequence
        && next.revoked_devices_sha256 != previous.revoked_devices_sha256
    {
        return Err("revoked-device state changed without a newer sequence".into());
    }
    if next.witness_policy_epoch < previous.witness_policy_epoch {
        return Err("witness policy epoch rollback".into());
    }
    if next.witness_policy_epoch == previous.witness_policy_epoch
        && (next.witness_policy_sha256 != previous.witness_policy_sha256
            || next.witness_policy_effective_checkpoint_sequence
                != previous.witness_policy_effective_checkpoint_sequence)
    {
        return Err("witness policy changed without a new epoch".into());
    }
    if next.witness_policy_epoch > previous.witness_policy_epoch
        && next.witness_policy_effective_checkpoint_sequence
            <= previous.witness_policy_effective_checkpoint_sequence
    {
        return Err("new witness policy must take effect at a later checkpoint".into());
    }
    Ok(())
}

fn insert_initial(transaction: &mut Transaction<'_>, head: &WitnessHead) -> Result<bool, String> {
    let generation = head.generation.to_string();
    let checkpoint_sequence = head.checkpoint_sequence.to_string();
    let rotation_sequence = head.rotation_sequence.to_string();
    let revocation_sequence = head.revocation_sequence.to_string();
    let policy_epoch = head.witness_policy_epoch.to_string();
    let policy_effective = head
        .witness_policy_effective_checkpoint_sequence
        .to_string();

    let result = transaction
        .execute(
            "INSERT INTO luo_mail_witness_heads (
                account_id, generation, snapshot_sha256,
                checkpoint_sequence, checkpoint_sha256,
                active_root_fingerprint, rotation_sequence,
                revocation_sequence, revoked_devices_sha256, revoked_devices_blob,
                witness_policy_epoch,
                witness_policy_effective_checkpoint_sequence,
                witness_policy_sha256
             ) VALUES (
                $1, $2::text::numeric, $3,
                $4::text::numeric, $5,
                $6, $7::text::numeric,
                $8::text::numeric, $9, $10,
                $11::text::numeric, $12::text::numeric, $13
             )
             ON CONFLICT (account_id) DO NOTHING",
            &[
                &&head.account_id[..],
                &generation,
                &&head.snapshot_sha256[..],
                &checkpoint_sequence,
                &&head.checkpoint_sha256[..],
                &&head.active_root_fingerprint[..],
                &rotation_sequence,
                &revocation_sequence,
                &&head.revoked_devices_sha256[..],
                &encode_revoked_devices(&head.revoked_devices),
                &policy_epoch,
                &policy_effective,
                &&head.witness_policy_sha256[..],
            ],
        )
        .map_err(db_error)?;
    Ok(result == 1)
}

fn update_existing(
    transaction: &mut Transaction<'_>,
    expected: &WitnessHead,
    next: &WitnessHead,
) -> Result<bool, String> {
    let generation = next.generation.to_string();
    let checkpoint_sequence = next.checkpoint_sequence.to_string();
    let rotation_sequence = next.rotation_sequence.to_string();
    let revocation_sequence = next.revocation_sequence.to_string();
    let policy_epoch = next.witness_policy_epoch.to_string();
    let policy_effective = next
        .witness_policy_effective_checkpoint_sequence
        .to_string();
    let expected_generation = expected.generation.to_string();

    let result = transaction
        .execute(
            "UPDATE luo_mail_witness_heads
             SET generation = $3::text::numeric,
                 snapshot_sha256 = $4,
                 checkpoint_sequence = $5::text::numeric,
                 checkpoint_sha256 = $6,
                 active_root_fingerprint = $7,
                 rotation_sequence = $8::text::numeric,
                 revocation_sequence = $9::text::numeric,
                 revoked_devices_sha256 = $10,
                 revoked_devices_blob = $11,
                 witness_policy_epoch = $12::text::numeric,
                 witness_policy_effective_checkpoint_sequence = $13::text::numeric,
                 witness_policy_sha256 = $14,
                 updated_at = CURRENT_TIMESTAMP
             WHERE account_id = $1
               AND generation = $2::text::numeric
               AND snapshot_sha256 = $15",
            &[
                &&expected.account_id[..],
                &expected_generation,
                &generation,
                &&next.snapshot_sha256[..],
                &checkpoint_sequence,
                &&next.checkpoint_sha256[..],
                &&next.active_root_fingerprint[..],
                &rotation_sequence,
                &revocation_sequence,
                &&next.revoked_devices_sha256[..],
                &encode_revoked_devices(&next.revoked_devices),
                &policy_epoch,
                &policy_effective,
                &&next.witness_policy_sha256[..],
                &&expected.snapshot_sha256[..],
            ],
        )
        .map_err(db_error)?;
    Ok(result == 1)
}

impl WitnessHeadStore for PostgresWitnessHeadStore {
    fn load_head(&self, account_id: &[u8; 32]) -> Result<Option<WitnessHead>, String> {
        let mut client = self.lock_client()?;
        let row = client
            .query_opt(SELECT_HEAD, &[&&account_id[..]])
            .map_err(db_error)?;
        row.as_ref().map(decode_head).transpose()
    }

    fn compare_and_swap(
        &self,
        account_id: &[u8; 32],
        expected: Option<&WitnessHead>,
        replacement: WitnessHead,
    ) -> Result<bool, String> {
        if replacement.account_id != *account_id {
            return Err("replacement account ID does not match CAS key".into());
        }
        if revoked_devices_digest(&replacement.revoked_devices)
            != replacement.revoked_devices_sha256
        {
            return Err("replacement revoked-device set does not match its digest".into());
        }

        let mut client = self.lock_client()?;
        let mut transaction = client.transaction().map_err(db_error)?;
        let stored = transaction
            .query_opt(&format!("{SELECT_HEAD} FOR UPDATE"), &[&&account_id[..]])
            .map_err(db_error)?;
        let current = stored.as_ref().map(decode_head).transpose()?;

        let advanced = match (current.as_ref(), expected) {
            (None, None) => {
                if replacement.generation != 1 {
                    false
                } else {
                    insert_initial(&mut transaction, &replacement)?
                }
            }
            (Some(current), Some(expected)) if current == expected => {
                validate_transition(current, &replacement)?;
                update_existing(&mut transaction, expected, &replacement)?
            }
            _ => false,
        };

        transaction.commit().map_err(db_error)?;
        Ok(advanced)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn archive_evidence_validation_checks_digest_and_field_bounds() {
        let evidence = RootAuthorizedTrustSnapshotEvidence {
            exact_snapshot_cbor: vec![0xA1, 0x01, 0x02],
            device_signature_der: vec![0x30; 8],
            account_root_signature_der: vec![0x31; 8],
            device_signer_spki_der: vec![0x32; 64],
            active_root_spki_der: vec![0x33; 64],
        };
        let digest: [u8; 32] = Sha256::digest(&evidence.exact_snapshot_cbor).into();
        assert!(validate_archive_evidence(&[1; 32], &digest, &evidence).is_ok());
        assert!(validate_archive_evidence(&[1; 32], &[0; 32], &evidence).is_err());

        let mut oversized = evidence.clone();
        oversized.exact_snapshot_cbor = vec![0; 16 * 1024 + 1];
        let oversized_digest: [u8; 32] = Sha256::digest(&oversized.exact_snapshot_cbor).into();
        assert!(validate_archive_evidence(&[1; 32], &oversized_digest, &oversized).is_err());
    }

    #[test]
    fn postgres_snapshot_archive_round_trips_and_rejects_conflicting_duplicates() {
        let Ok(connection_string) = std::env::var("LUO_WITNESS_TEST_DATABASE_URL") else {
            return;
        };
        let store = PostgresWitnessHeadStore::connect(&connection_string).unwrap();
        store.apply_migrations().unwrap();
        let seed = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos()
            .to_be_bytes();
        let mut account_id = [0u8; 32];
        for index in 0..32 {
            account_id[index] = seed[index % seed.len()] ^ (index as u8).wrapping_mul(43);
        }
        let evidence = RootAuthorizedTrustSnapshotEvidence {
            exact_snapshot_cbor: vec![0xA1, 0x01, 0x02, 0x03],
            device_signature_der: vec![0x30; 8],
            account_root_signature_der: vec![0x31; 8],
            device_signer_spki_der: vec![0x32; 64],
            active_root_spki_der: vec![0x33; 64],
        };
        let digest: [u8; 32] = Sha256::digest(&evidence.exact_snapshot_cbor).into();

        store
            .archive_snapshot_evidence(&account_id, &digest, &evidence)
            .unwrap();
        store
            .archive_snapshot_evidence(&account_id, &digest, &evidence)
            .unwrap();
        assert_eq!(
            store
                .load_archived_snapshot_evidence(&account_id, &digest)
                .unwrap(),
            Some(evidence.clone())
        );

        let mut conflict = evidence;
        conflict.device_signature_der[0] ^= 0x55;
        assert!(store
            .archive_snapshot_evidence(&account_id, &digest, &conflict)
            .is_err());
        assert_eq!(
            store
                .load_archived_snapshot_evidence(&account_id, &digest)
                .unwrap(),
            Some(RootAuthorizedTrustSnapshotEvidence {
                exact_snapshot_cbor: vec![0xA1, 0x01, 0x02, 0x03],
                device_signature_der: vec![0x30; 8],
                account_root_signature_der: vec![0x31; 8],
                device_signer_spki_der: vec![0x32; 64],
                active_root_spki_der: vec![0x33; 64],
            })
        );
    }

    #[test]
    fn challenge_window_rejects_expired_and_overlong_challenges() {
        assert!(validate_challenge_window(100, 99, 100).is_err());
        assert!(validate_challenge_window(100, 701, 100).is_err());
        assert!(validate_challenge_window(0, 100, 100).is_err());
        assert!(validate_challenge_window(100, 700, 700).is_err());
        assert!(validate_challenge_window(100, 700, 200).is_ok());
        assert!(validate_challenge_window(500, 700, 100).is_err());
    }

    #[test]
    fn transition_validation_rejects_generation_skip() {
        let previous = WitnessHead {
            account_id: [1; 32],
            generation: 1,
            snapshot_sha256: [2; 32],
            checkpoint_sequence: 1,
            checkpoint_sha256: [3; 32],
            active_root_fingerprint: [4; 32],
            rotation_sequence: 0,
            revocation_sequence: 0,
            revoked_devices_sha256: [5; 32],
            revoked_devices: std::collections::BTreeSet::new(),
            witness_policy_epoch: 1,
            witness_policy_effective_checkpoint_sequence: 1,
            witness_policy_sha256: [6; 32],
        };
        let mut next = previous.clone();
        next.generation = 3;
        next.snapshot_sha256 = [7; 32];
        assert!(validate_transition(&previous, &next).is_err());
    }

    #[test]
    fn postgres_challenge_is_single_use_across_independent_connections() {
        let Ok(connection_string) = std::env::var("LUO_WITNESS_TEST_DATABASE_URL") else {
            // Local unit-test runs need not have PostgreSQL; CI supplies a
            // dedicated TLS-enabled test database and exercises this path.
            return;
        };

        let first =
            std::sync::Arc::new(PostgresWitnessHeadStore::connect(&connection_string).unwrap());
        let second =
            std::sync::Arc::new(PostgresWitnessHeadStore::connect(&connection_string).unwrap());
        first.apply_migrations().unwrap();

        let seed = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos()
            .to_be_bytes();
        let mut account_id = [0u8; 32];
        let mut challenge = [0u8; 32];
        for index in 0..32 {
            account_id[index] = seed[index % seed.len()] ^ (index as u8).wrapping_mul(17);
            challenge[index] = account_id[index] ^ 0xA5;
        }
        let issued = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_secs();
        let expires = issued + 600;
        let device_fingerprint = [0xD7; 32];
        first
            .issue_challenge(
                &account_id,
                &device_fingerprint,
                &challenge,
                issued,
                expires,
                issued,
            )
            .unwrap();

        let wrong_device_fingerprint = [0xE8; 32];
        assert!(
            !first
                .consume_challenge(
                    &account_id,
                    &wrong_device_fingerprint,
                    &challenge,
                    issued,
                    expires,
                    issued + 1,
                )
                .unwrap(),
            "a challenge must not be consumable by another device in the same account"
        );

        let barrier = std::sync::Arc::new(std::sync::Barrier::new(3));
        let first_barrier = std::sync::Arc::clone(&barrier);
        let first_store = std::sync::Arc::clone(&first);
        let first_thread = std::thread::spawn(move || {
            first_barrier.wait();
            first_store
                .consume_challenge(
                    &account_id,
                    &device_fingerprint,
                    &challenge,
                    issued,
                    expires,
                    issued + 1,
                )
                .unwrap()
        });

        let second_barrier = std::sync::Arc::clone(&barrier);
        let second_store = std::sync::Arc::clone(&second);
        let second_thread = std::thread::spawn(move || {
            second_barrier.wait();
            second_store
                .consume_challenge(
                    &account_id,
                    &device_fingerprint,
                    &challenge,
                    issued,
                    expires,
                    issued + 1,
                )
                .unwrap()
        });

        barrier.wait();
        let winners =
            first_thread.join().unwrap() as usize + second_thread.join().unwrap() as usize;
        assert_eq!(winners, 1, "exactly one concurrent consumer must win");

        // Simulate a service whose wall clock was sampled before a slow
        // verification step: stale caller time must not authorize a challenge
        // after the database's own clock has passed its expiry.
        let mut expiring_challenge = challenge;
        expiring_challenge[0] ^= 0x3C;
        let short_expiry = issued + 2;
        first
            .issue_challenge(
                &account_id,
                &device_fingerprint,
                &expiring_challenge,
                issued,
                short_expiry,
                issued,
            )
            .unwrap();
        std::thread::sleep(std::time::Duration::from_secs(3));
        assert!(
            !first
                .consume_challenge(
                    &account_id,
                    &device_fingerprint,
                    &expiring_challenge,
                    issued,
                    short_expiry,
                    issued + 1,
                )
                .unwrap(),
            "database time must reject a challenge after expiry even with stale caller time"
        );
    }

    #[test]
    fn revoked_device_blob_requires_canonical_sorted_ids_and_fails_closed_on_legacy() {
        let mut devices = std::collections::BTreeSet::new();
        devices.insert([1; 32]);
        devices.insert([2; 32]);
        let encoded = encode_revoked_devices(&devices);
        assert_eq!(decode_revoked_devices(Some(encoded)).unwrap(), devices);

        let mut unsorted = vec![2; 32];
        unsorted.extend_from_slice(&[1; 32]);
        assert!(decode_revoked_devices(Some(unsorted)).is_err());
        assert!(decode_revoked_devices(Some(vec![1; 31])).is_err());
        assert!(decode_revoked_devices(None).is_err());
    }

    #[test]
    fn transition_validation_rejects_revoked_set_change_without_sequence() {
        let previous = WitnessHead {
            account_id: [1; 32],
            generation: 1,
            snapshot_sha256: [2; 32],
            checkpoint_sequence: 1,
            checkpoint_sha256: [3; 32],
            active_root_fingerprint: [4; 32],
            rotation_sequence: 0,
            revocation_sequence: 0,
            revoked_devices_sha256: [5; 32],
            revoked_devices: std::collections::BTreeSet::new(),
            witness_policy_epoch: 1,
            witness_policy_effective_checkpoint_sequence: 1,
            witness_policy_sha256: [6; 32],
        };
        let mut next = previous.clone();
        next.generation = 2;
        next.snapshot_sha256 = [7; 32];
        next.revoked_devices_sha256 = [8; 32];
        assert!(validate_transition(&previous, &next).is_err());
    }
    #[test]
    fn transition_validation_never_allows_revoked_device_resurrection() {
        let previous = WitnessHead {
            account_id: [1; 32],
            generation: 7,
            snapshot_sha256: [2; 32],
            checkpoint_sequence: 1,
            checkpoint_sha256: [3; 32],
            active_root_fingerprint: [4; 32],
            rotation_sequence: 0,
            revocation_sequence: 4,
            revoked_devices_sha256: [5; 32],
            revoked_devices: [[9; 32]].into_iter().collect(),
            witness_policy_epoch: 1,
            witness_policy_effective_checkpoint_sequence: 1,
            witness_policy_sha256: [6; 32],
        };
        let mut resurrection = previous.clone();
        resurrection.generation += 1;
        resurrection.snapshot_sha256 = [7; 32];
        resurrection.revocation_sequence += 1;
        resurrection.revoked_devices.clear();
        resurrection.revoked_devices_sha256 = [8; 32];
        assert!(validate_transition(&previous, &resurrection).is_err());

        let mut valid_addition = previous.clone();
        valid_addition.generation += 1;
        valid_addition.snapshot_sha256 = [10; 32];
        valid_addition.revocation_sequence += 1;
        valid_addition.revoked_devices.insert([10; 32]);
        valid_addition.revoked_devices_sha256 = [11; 32];
        assert!(validate_transition(&previous, &valid_addition).is_ok());
    }
    #[test]
    fn postgres_witness_head_persists_revocations_and_rejects_resurrection() {
        let Ok(connection_string) = std::env::var("LUO_WITNESS_TEST_DATABASE_URL") else {
            return;
        };
        let store = PostgresWitnessHeadStore::connect(&connection_string).unwrap();
        store.apply_migrations().unwrap();

        let seed = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos()
            .to_be_bytes();
        let mut account_id = [0u8; 32];
        for index in 0..32 {
            account_id[index] = seed[index % seed.len()] ^ (index as u8).wrapping_mul(29);
        }
        let revoked_devices = std::collections::BTreeSet::new();
        let initial = WitnessHead {
            account_id,
            generation: 1,
            snapshot_sha256: [0x31; 32],
            checkpoint_sequence: 0,
            checkpoint_sha256: [0; 32],
            active_root_fingerprint: [0x41; 32],
            rotation_sequence: 0,
            revocation_sequence: 0,
            revoked_devices_sha256: revoked_devices_digest(&revoked_devices),
            revoked_devices,
            witness_policy_epoch: 1,
            witness_policy_effective_checkpoint_sequence: 0,
            witness_policy_sha256: [0x51; 32],
        };
        assert!(store.compare_and_swap(&account_id, None, initial).unwrap());

        let previous = store.load_head(&account_id).unwrap().unwrap();
        assert!(previous.revoked_devices.is_empty());
        let mut revoked = previous.clone();
        revoked.generation += 1;
        revoked.snapshot_sha256 = [0x32; 32];
        revoked.revocation_sequence += 1;
        revoked.revoked_devices.insert([0xAA; 32]);
        revoked.revoked_devices_sha256 = revoked_devices_digest(&revoked.revoked_devices);
        assert!(store
            .compare_and_swap(&account_id, Some(&previous), revoked)
            .unwrap());

        let stored = store.load_head(&account_id).unwrap().unwrap();
        assert!(stored.revoked_devices.contains(&[0xAA; 32]));
        let mut resurrection = stored.clone();
        resurrection.generation += 1;
        resurrection.snapshot_sha256 = [0x33; 32];
        resurrection.revocation_sequence += 1;
        resurrection.revoked_devices.clear();
        resurrection.revoked_devices_sha256 = revoked_devices_digest(&resurrection.revoked_devices);
        assert!(store
            .compare_and_swap(&account_id, Some(&stored), resurrection)
            .is_err());
        assert!(store
            .load_head(&account_id)
            .unwrap()
            .unwrap()
            .revoked_devices
            .contains(&[0xAA; 32]));
    }
    #[test]
    fn postgres_principal_rate_limit_is_shared_across_store_instances() {
        let Ok(connection_string) = std::env::var("LUO_WITNESS_TEST_DATABASE_URL") else {
            return;
        };
        let first = PostgresWitnessHeadStore::connect(&connection_string).unwrap();
        let second = PostgresWitnessHeadStore::connect(&connection_string).unwrap();
        first.apply_migrations().unwrap();

        let principal = format!(
            "rate-limit-test-{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        );
        for _ in 0..12 {
            assert!(first
                .check_principal_rate_limit(&principal, 12, 60)
                .unwrap());
        }
        assert!(
            !second
                .check_principal_rate_limit(&principal, 12, 60)
                .unwrap(),
            "a second store instance must observe the same principal budget"
        );
    }

    #[test]
    fn postgres_principal_rate_limit_is_atomic_under_concurrent_requests() {
        let Ok(connection_string) = std::env::var("LUO_WITNESS_TEST_DATABASE_URL") else {
            return;
        };
        let first = std::sync::Arc::new(
            PostgresWitnessHeadStore::connect(&connection_string).unwrap(),
        );
        let second = std::sync::Arc::new(
            PostgresWitnessHeadStore::connect(&connection_string).unwrap(),
        );
        first.apply_migrations().unwrap();

        let principal = format!(
            "rate-limit-concurrent-{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        );
        let request_count = 24;
        let barrier = std::sync::Arc::new(std::sync::Barrier::new(request_count));
        let handles = (0..request_count)
            .map(|index| {
                let store = if index % 2 == 0 {
                    std::sync::Arc::clone(&first)
                } else {
                    std::sync::Arc::clone(&second)
                };
                let principal = principal.clone();
                let barrier = std::sync::Arc::clone(&barrier);
                std::thread::spawn(move || {
                    barrier.wait();
                    store
                        .check_principal_rate_limit(&principal, 12, 60)
                        .unwrap()
                })
            })
            .collect::<Vec<_>>();

        let allowed = handles
            .into_iter()
            .map(|handle| handle.join().expect("rate-limit request thread panicked"))
            .filter(|allowed| *allowed)
            .count();
        assert_eq!(
            allowed, 12,
            "exactly the configured budget must pass across concurrent store instances"
        );
    }

    #[test]
    fn postgres_principal_rate_limit_resets_after_window_expiry() {
        let Ok(connection_string) = std::env::var("LUO_WITNESS_TEST_DATABASE_URL") else {
            return;
        };
        let store = PostgresWitnessHeadStore::connect(&connection_string).unwrap();
        store.apply_migrations().unwrap();

        let principal = format!(
            "rate-limit-expiry-{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        );
        assert!(store.check_principal_rate_limit(&principal, 1, 1).unwrap());
        assert!(!store.check_principal_rate_limit(&principal, 1, 1).unwrap());

        std::thread::sleep(std::time::Duration::from_millis(1_100));
        assert!(
            store.check_principal_rate_limit(&principal, 1, 1).unwrap(),
            "the principal budget must reset after its configured window expires"
        );
    }
}
