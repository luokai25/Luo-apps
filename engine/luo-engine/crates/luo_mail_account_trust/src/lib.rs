//! Production-scope Luo Mail account trust snapshot verifier.
//!
//! This crate intentionally contains only strict snapshot decoding, canonical
//! P-256 key/signature validation, and dual device/account-root authorization.
//! A typed monotonic witness-head CAS contract is also exposed, but durable
//! storage adapters, witness-policy parsing, root-history persistence, and
//! external anti-rollback checkpoints remain separate authenticated layers.

use cbor2::{de::Deserializer, Value};
use p256::ecdsa::signature::Verifier;
use p256::{
    ecdsa::{Signature, VerifyingKey},
    pkcs8::{DecodePublicKey, EncodePublicKey},
};
use sha2::{Digest, Sha256};

const MAX_INPUT_BYTES: usize = 16 * 1024;
const MAX_NESTING_DEPTH: usize = 16;
const MAX_DEVICE_AUTH_SPKI_BYTES: usize = 512;
const ZERO_CHECKPOINT_HASH: [u8; 32] = [0u8; 32];

pub fn decode_profile_value(input: &[u8]) -> Result<Value, String> {
    if input.is_empty() {
        return Err("empty CBOR input".into());
    }
    if input.len() > MAX_INPUT_BYTES {
        return Err("CBOR input exceeds the profile byte limit".into());
    }

    cbor2::validate_slice(input).map_err(|_| "malformed CBOR or trailing data".to_string())?;

    let mut deserializer = Deserializer::from_slice_with_recursion_limit(input, MAX_NESTING_DEPTH);
    let mut value = <Value as serde::Deserialize>::deserialize(&mut deserializer)
        .map_err(|_| "CBOR decoding failed or nesting limit exceeded".to_string())?;

    validate_profile_shape(&value, 0)?;

    value
        .canonicalize()
        .map_err(|_| "duplicate or non-canonicalizable CBOR map key".to_string())?;

    let canonical = cbor2::to_canonical_vec(&value)
        .map_err(|_| "canonical CBOR encoding failed".to_string())?;
    if canonical.as_slice() != input {
        return Err("CBOR is valid but not RFC 8949 core deterministic encoding".into());
    }

    Ok(value)
}

fn validate_profile_shape(value: &Value, depth: usize) -> Result<(), String> {
    if depth > MAX_NESTING_DEPTH {
        return Err("CBOR nesting exceeds the profile limit".into());
    }

    match value {
        Value::Map(entries) => {
            for (key, child) in entries {
                if !matches!(key, Value::Integer(_)) {
                    return Err("profile maps require integer keys".into());
                }
                validate_profile_shape(child, depth + 1)?;
            }
        }
        Value::Array(items) => {
            for child in items {
                validate_profile_shape(child, depth + 1)?;
            }
        }
        Value::Tag(_, _) => return Err("CBOR tags are not allowed in this profile".into()),
        Value::Float(_) | Value::Simple(_) => {
            return Err("CBOR floats and simple values are not allowed in this profile".into())
        }
        Value::Integer(_) | Value::Bytes(_) | Value::Text(_) | Value::Bool(_) | Value::Null => {}
        #[allow(unreachable_patterns)]
        _ => return Err("unsupported CBOR value".into()),
    }

    Ok(())
}

pub fn validate_p256_spki_der(spki_der: &[u8]) -> Result<[u8; 32], String> {
    if spki_der.is_empty() || spki_der.len() > MAX_DEVICE_AUTH_SPKI_BYTES {
        return Err("P-256 SPKI length is outside profile bounds".into());
    }
    let key = VerifyingKey::from_public_key_der(spki_der)
        .map_err(|_| "SPKI is not a valid P-256 SubjectPublicKeyInfo".to_string())?;
    let canonical = key
        .to_public_key_der()
        .map_err(|_| "P-256 SPKI canonical re-encoding failed".to_string())?;
    if canonical.as_bytes() != spki_der {
        return Err("P-256 SPKI is valid but not canonical DER".into());
    }
    Ok(Sha256::digest(spki_der).into())
}

/// Derives the immutable account ID from the canonical genesis-root SPKI.
pub fn derive_account_id_from_genesis_spki(
    genesis_root_spki_der: &[u8],
) -> Result<[u8; 32], String> {
    validate_p256_spki_der(genesis_root_spki_der)?;
    let mut hasher = Sha256::new();
    hasher.update(b"LUO-ACCOUNT-ROOT-v1");
    hasher.update(genesis_root_spki_der);
    Ok(hasher.finalize().into())
}

pub fn format_account_id(account_digest: &[u8; 32]) -> String {
    let hex = account_digest
        .iter()
        .map(|byte| format!("{byte:02x}"))
        .collect::<String>();
    format!("luo-account:v1:{hex}")
}

fn decode_fixed_profile_map<const N: usize>(
    exact_bytes: &[u8],
    expected_fields: u64,
    domain_name: &str,
) -> Result<std::collections::BTreeMap<u64, Value>, String> {
    let value = decode_profile_value(exact_bytes)?;
    let entries = value
        .into_map()
        .map_err(|_| format!("{domain_name} must be a CBOR map"))?;
    if entries.len() != N {
        return Err(format!("{domain_name} must contain exactly {N} fields"));
    }
    let mut fields = std::collections::BTreeMap::new();
    for (key, value) in entries {
        let key = u64::try_from(key).map_err(|_| format!("{domain_name} keys must be unsigned"))?;
        if !(1..=expected_fields).contains(&key) {
            return Err(format!("unknown {domain_name} field"));
        }
        if fields.insert(key, value).is_some() {
            return Err(format!("duplicate {domain_name} field"));
        }
    }
    Ok(fields)
}

fn canonical_signed_profile_message(
    domain: &[u8],
    account_digest: &[u8; 32],
    exact_payload: &[u8],
) -> Result<Vec<u8>, String> {
    if exact_payload.is_empty() || exact_payload.len() > MAX_INPUT_BYTES {
        return Err("signed payload length outside profile bounds".into());
    }
    let account_id = format_account_id(account_digest);
    let account = account_id.as_bytes();
    let account_len =
        u32::try_from(account.len()).map_err(|_| "account ID too long".to_string())?;
    let payload_len =
        u32::try_from(exact_payload.len()).map_err(|_| "signed payload too long".to_string())?;
    let mut out =
        Vec::with_capacity(domain.len() + 1 + 4 + account.len() + 4 + exact_payload.len());
    out.extend_from_slice(domain);
    out.push(0);
    out.extend_from_slice(&account_len.to_be_bytes());
    out.extend_from_slice(account);
    out.extend_from_slice(&payload_len.to_be_bytes());
    out.extend_from_slice(exact_payload);
    Ok(out)
}

fn verify_canonical_low_s_signature(
    spki_der: &[u8],
    signature_der: &[u8],
    message: &[u8],
    purpose: &str,
) -> Result<(), String> {
    if signature_der.is_empty() || signature_der.len() > 72 {
        return Err(format!(
            "{purpose} signature DER length outside P-256 bounds"
        ));
    }
    let key = VerifyingKey::from_public_key_der(spki_der)
        .map_err(|_| format!("{purpose} SPKI is not valid P-256"))?;
    let signature = Signature::from_der(signature_der)
        .map_err(|_| format!("{purpose} signature is not DER ECDSA P-256"))?;
    if signature.to_der().as_bytes() != signature_der || signature.normalize_s().is_some() {
        return Err(format!("{purpose} signature is noncanonical or high-S"));
    }
    key.verify(message, &signature)
        .map_err(|_| format!("{purpose} signature verification failed"))
}

fn take_unsigned(
    fields: &mut std::collections::BTreeMap<u64, Value>,
    key: u64,
    name: &str,
) -> Result<u64, String> {
    let value = fields
        .remove(&key)
        .ok_or_else(|| format!("missing {name}"))?;
    u64::try_from(value).map_err(|_| format!("{name} must be an unsigned integer"))
}

fn take_bytes(
    fields: &mut std::collections::BTreeMap<u64, Value>,
    key: u64,
    name: &str,
) -> Result<Vec<u8>, String> {
    fields
        .remove(&key)
        .ok_or_else(|| format!("missing {name}"))?
        .into_bytes()
        .map_err(|_| format!("{name} must be a CBOR byte string"))
}

fn take_fixed_bytes<const N: usize>(
    fields: &mut std::collections::BTreeMap<u64, Value>,
    key: u64,
    name: &str,
) -> Result<[u8; N], String> {
    take_bytes(fields, key, name)?
        .try_into()
        .map_err(|_| format!("{name} must contain exactly {N} bytes"))
}

/// Exact fields authenticated by a version-1 account-root rotation.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RootRotationStatement {
    pub account_id: [u8; 32],
    pub rotation_sequence: u64,
    pub issued_at_unix_seconds: u64,
    pub previous_root_fingerprint: [u8; 32],
    pub new_root_fingerprint: [u8; 32],
}

/// Independently authenticated inputs required to validate one root transition.
pub struct RootRotationTrustContext<'a> {
    pub genesis_root_spki_der: &'a [u8],
    pub current_active_root_spki_der: &'a [u8],
    pub new_root_spki_der: &'a [u8],
    pub trusted_rotation_sequence: u64,
    pub trusted_now_unix_seconds: u64,
}

pub fn decode_root_rotation_statement(exact_bytes: &[u8]) -> Result<RootRotationStatement, String> {
    let mut fields = decode_fixed_profile_map::<6>(exact_bytes, 6, "root rotation")?;
    if take_unsigned(&mut fields, 1, "rotation version")? != 1 {
        return Err("unsupported root rotation version".into());
    }
    let account_id = take_fixed_bytes(&mut fields, 2, "rotation account ID")?;
    let rotation_sequence = take_unsigned(&mut fields, 3, "rotation sequence")?;
    if rotation_sequence == 0 {
        return Err("rotation sequence zero is reserved".into());
    }
    let issued_at_unix_seconds = take_unsigned(&mut fields, 4, "rotation issue time")?;
    if issued_at_unix_seconds == 0 {
        return Err("rotation issue time must be nonzero".into());
    }
    let previous_root_fingerprint = take_fixed_bytes(&mut fields, 5, "previous root fingerprint")?;
    let new_root_fingerprint = take_fixed_bytes(&mut fields, 6, "new root fingerprint")?;
    if previous_root_fingerprint == new_root_fingerprint {
        return Err("root rotation must install a different root key".into());
    }
    Ok(RootRotationStatement {
        account_id,
        rotation_sequence,
        issued_at_unix_seconds,
        previous_root_fingerprint,
        new_root_fingerprint,
    })
}

/// Verifies old-root authorization and new-root proof of possession over the
/// exact same deterministic-CBOR bytes.
pub fn verify_root_rotation(
    exact_payload: &[u8],
    old_root_signature_der: &[u8],
    new_root_signature_der: &[u8],
    trust: &RootRotationTrustContext<'_>,
) -> Result<RootRotationStatement, String> {
    let statement = decode_root_rotation_statement(exact_payload)?;
    let account_digest = derive_account_id_from_genesis_spki(trust.genesis_root_spki_der)?;
    if statement.account_id != account_digest {
        return Err("rotation Account ID does not match immutable genesis root".into());
    }
    let old_fingerprint = validate_p256_spki_der(trust.current_active_root_spki_der)?;
    if statement.previous_root_fingerprint != old_fingerprint {
        return Err("rotation does not name the currently trusted active root".into());
    }
    let new_fingerprint = validate_p256_spki_der(trust.new_root_spki_der)?;
    if statement.new_root_fingerprint != new_fingerprint {
        return Err("rotation new-root fingerprint mismatch".into());
    }
    if statement.rotation_sequence
        != trust
            .trusted_rotation_sequence
            .checked_add(1)
            .ok_or_else(|| "rotation sequence overflow".to_string())?
    {
        return Err("rotation sequence is not the exact next value".into());
    }
    if trust.trusted_now_unix_seconds == 0
        || statement.issued_at_unix_seconds > trust.trusted_now_unix_seconds.saturating_add(300)
    {
        return Err("rotation issue time is missing or too far in the future".into());
    }
    let message =
        canonical_signed_profile_message(b"LUO-ROOT-ROTATION-v1", &account_digest, exact_payload)?;
    verify_canonical_low_s_signature(
        trust.current_active_root_spki_der,
        old_root_signature_der,
        &message,
        "old-root authorization",
    )?;
    verify_canonical_low_s_signature(
        trust.new_root_spki_der,
        new_root_signature_der,
        &message,
        "new-root proof-of-possession",
    )?;
    Ok(statement)
}

/// A serialized, detached dual-signature root transition in a replayable history.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RootRotationRecord {
    pub exact_payload: Vec<u8>,
    pub old_root_signature_der: Vec<u8>,
    pub new_root_signature_der: Vec<u8>,
    pub new_root_spki_der: Vec<u8>,
}

/// Maximum number of root rotations accepted in one replay operation.
pub const MAX_ROOT_ROTATION_HISTORY: usize = 256;

/// Opaque, replayable root history anchored to the immutable genesis SPKI.
/// Each transition returns a new value only after both root signatures verify.
#[derive(Debug, Clone)]
pub struct AuthenticatedAccountRoot {
    genesis_root_spki_der: Vec<u8>,
    account_id: [u8; 32],
    active_root_spki_der: Vec<u8>,
    rotation_sequence: u64,
}

/// Replays a bounded root-transition history from the immutable genesis anchor.
pub fn verify_root_rotation_chain(
    genesis_root_spki_der: &[u8],
    records: &[RootRotationRecord],
    trusted_now_unix_seconds: u64,
) -> Result<AuthenticatedAccountRoot, String> {
    if records.len() > MAX_ROOT_ROTATION_HISTORY {
        return Err("root rotation history exceeds the configured limit".into());
    }
    let mut history = AuthenticatedAccountRoot::from_genesis(genesis_root_spki_der)?;
    for record in records {
        history = history.apply_rotation(
            &record.exact_payload,
            &record.old_root_signature_der,
            &record.new_root_signature_der,
            &record.new_root_spki_der,
            trusted_now_unix_seconds,
        )?;
    }
    Ok(history)
}

impl AuthenticatedAccountRoot {
    pub fn from_genesis(genesis_root_spki_der: &[u8]) -> Result<Self, String> {
        validate_p256_spki_der(genesis_root_spki_der)?;
        let account_id = derive_account_id_from_genesis_spki(genesis_root_spki_der)?;
        Ok(Self {
            genesis_root_spki_der: genesis_root_spki_der.to_vec(),
            account_id,
            active_root_spki_der: genesis_root_spki_der.to_vec(),
            rotation_sequence: 0,
        })
    }

    pub fn apply_rotation(
        &self,
        exact_payload: &[u8],
        old_root_signature_der: &[u8],
        new_root_signature_der: &[u8],
        new_root_spki_der: &[u8],
        trusted_now_unix_seconds: u64,
    ) -> Result<Self, String> {
        let trust = RootRotationTrustContext {
            genesis_root_spki_der: &self.genesis_root_spki_der,
            current_active_root_spki_der: &self.active_root_spki_der,
            new_root_spki_der,
            trusted_rotation_sequence: self.rotation_sequence,
            trusted_now_unix_seconds,
        };
        let statement = verify_root_rotation(
            exact_payload,
            old_root_signature_der,
            new_root_signature_der,
            &trust,
        )?;
        Ok(Self {
            genesis_root_spki_der: self.genesis_root_spki_der.clone(),
            account_id: self.account_id,
            active_root_spki_der: new_root_spki_der.to_vec(),
            rotation_sequence: statement.rotation_sequence,
        })
    }

    pub fn account_id(&self) -> &[u8; 32] {
        &self.account_id
    }

    pub fn active_root_spki_der(&self) -> &[u8] {
        &self.active_root_spki_der
    }

    pub fn active_root_fingerprint(&self) -> Result<[u8; 32], String> {
        validate_p256_spki_der(&self.active_root_spki_der)
    }

    pub fn rotation_sequence(&self) -> u64 {
        self.rotation_sequence
    }
}

const MAX_SNAPSHOT_REVOKED_DEVICES: usize = 256;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AccountTrustSnapshot {
    pub account_id: [u8; 32],
    pub active_root_fingerprint: [u8; 32],
    pub rotation_sequence: u64,
    pub revocation_sequence: u64,
    pub generation: u64,
    pub checkpoint_sequence: u64,
    pub checkpoint_sha256: [u8; 32],
    pub witness_policy_epoch: u64,
    pub witness_policy_effective_checkpoint_sequence: u64,
    pub witness_policy_sha256: [u8; 32],
    pub revoked_devices: std::collections::BTreeSet<[u8; 32]>,
}

/// Decodes and authenticates a snapshot signed by the device-local storage
/// identity. `minimum_generation` MUST come from outside the snapshot (for
/// example, hardware monotonic storage or a witnessed remote checkpoint).
pub fn verify_trust_state_snapshot(
    exact_snapshot: &[u8],
    signature_der: &[u8],
    storage_signer_spki_der: &[u8],
    expected_storage_signer_fingerprint: &[u8; 32],
    expected_account_id: &[u8; 32],
    minimum_generation: u64,
) -> Result<AccountTrustSnapshot, String> {
    let signer_fingerprint = validate_p256_spki_der(storage_signer_spki_der)?;
    if &signer_fingerprint != expected_storage_signer_fingerprint {
        return Err("snapshot signer does not match the authenticated device identity".into());
    }
    let field_count = decode_profile_value(exact_snapshot)?
        .into_map()
        .map_err(|_| "trust snapshot must be a CBOR map".to_string())?
        .len();
    let mut fields = match field_count {
        9 => decode_fixed_profile_map::<9>(exact_snapshot, 9, "trust snapshot")?,
        12 => decode_fixed_profile_map::<12>(exact_snapshot, 12, "trust snapshot")?,
        _ => return Err("trust snapshot must contain exactly nine or twelve fields".into()),
    };
    let version = take_unsigned(&mut fields, 1, "snapshot version")?;
    if !matches!((version, field_count), (1, 9) | (2, 12)) {
        return Err("unsupported or inconsistent trust snapshot version".into());
    }
    let account_id = take_fixed_bytes(&mut fields, 2, "snapshot account ID")?;
    if &account_id != expected_account_id {
        return Err("snapshot belongs to a different account".into());
    }
    let active_root_fingerprint =
        take_fixed_bytes(&mut fields, 3, "snapshot active-root fingerprint")?;
    if active_root_fingerprint == [0u8; 32] {
        return Err("snapshot active-root fingerprint cannot be zero".into());
    }
    let rotation_sequence = take_unsigned(&mut fields, 4, "snapshot rotation sequence")?;
    let revocation_sequence = take_unsigned(&mut fields, 5, "snapshot revocation sequence")?;
    let generation = take_unsigned(&mut fields, 6, "snapshot generation")?;
    let checkpoint_sequence = take_unsigned(&mut fields, 7, "snapshot checkpoint sequence")?;
    let checkpoint_sha256 = take_fixed_bytes(&mut fields, 8, "snapshot checkpoint hash")?;
    if (checkpoint_sequence == 0) != (checkpoint_sha256 == ZERO_CHECKPOINT_HASH) {
        return Err("snapshot checkpoint sequence and hash are inconsistent".into());
    }
    let (
        witness_policy_epoch,
        witness_policy_effective_checkpoint_sequence,
        witness_policy_sha256,
        revoked_key,
    ) = if version == 1 {
        (0, 0, [0u8; 32], 9)
    } else {
        (
            take_unsigned(&mut fields, 9, "snapshot witness policy epoch")?,
            take_unsigned(
                &mut fields,
                10,
                "snapshot witness policy effective sequence",
            )?,
            take_fixed_bytes(&mut fields, 11, "snapshot witness policy hash")?,
            12,
        )
    };
    let witness_policy_uninitialized = witness_policy_epoch == 0
        && witness_policy_effective_checkpoint_sequence == 0
        && witness_policy_sha256 == [0u8; 32];
    let witness_policy_initialized = witness_policy_epoch > 0
        && witness_policy_effective_checkpoint_sequence > 0
        && witness_policy_sha256 != [0u8; 32];
    if !witness_policy_uninitialized && !witness_policy_initialized {
        return Err(
            "snapshot witness policy epoch, effective sequence and hash are inconsistent".into(),
        );
    }
    let minimum_consistent_generation = rotation_sequence
        .checked_add(revocation_sequence)
        .and_then(|value| value.checked_add(checkpoint_sequence))
        .and_then(|value| value.checked_add(witness_policy_epoch))
        .ok_or_else(|| "snapshot sequence counters overflow".to_string())?;
    if generation < minimum_consistent_generation {
        return Err("snapshot generation is inconsistent with trust sequence counters".into());
    }
    if generation < minimum_generation {
        return Err("trust snapshot is older than the externally trusted generation floor".into());
    }
    let values = fields
        .remove(&revoked_key)
        .ok_or_else(|| "snapshot revoked-device list missing".to_string())?;
    let items = match values {
        Value::Array(items) => items,
        _ => return Err("snapshot revoked-device list must be an array".into()),
    };
    if items.len() > MAX_SNAPSHOT_REVOKED_DEVICES {
        return Err("snapshot revoked-device list exceeds limit".into());
    }
    let mut revoked_devices = std::collections::BTreeSet::new();
    let mut previous: Option<[u8; 32]> = None;
    for item in items {
        let id: [u8; 32] = match item {
            Value::Bytes(bytes) => bytes
                .try_into()
                .map_err(|_| "snapshot device ID must contain exactly 32 bytes".to_string())?,
            _ => return Err("snapshot device IDs must be byte strings".into()),
        };
        if previous.is_some_and(|last| last >= id) {
            return Err("snapshot revoked-device IDs must be strictly sorted and unique".into());
        }
        previous = Some(id);
        revoked_devices.insert(id);
    }
    let message =
        canonical_signed_profile_message(b"LUO-TRUST-SNAPSHOT-v1", &account_id, exact_snapshot)?;
    verify_canonical_low_s_signature(
        storage_signer_spki_der,
        signature_der,
        &message,
        "trust-snapshot",
    )?;
    Ok(AccountTrustSnapshot {
        account_id,
        active_root_fingerprint,
        rotation_sequence,
        revocation_sequence,
        generation,
        checkpoint_sequence,
        checkpoint_sha256,
        witness_policy_epoch,
        witness_policy_effective_checkpoint_sequence,
        witness_policy_sha256,
        revoked_devices,
    })
}

/// A trust snapshot whose exact bytes and Android/device signature were verified.
/// This does not by itself validate the account-root transition history; witness
/// operators must validate those signed transitions before accepting progress.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DeviceSignedTrustSnapshot {
    snapshot: AccountTrustSnapshot,
    exact_snapshot_sha256: [u8; 32],
}

impl DeviceSignedTrustSnapshot {
    pub fn as_snapshot(&self) -> &AccountTrustSnapshot {
        &self.snapshot
    }

    pub fn exact_snapshot_sha256(&self) -> &[u8; 32] {
        &self.exact_snapshot_sha256
    }
}

pub fn verify_device_signed_trust_snapshot(
    exact_snapshot: &[u8],
    signature_der: &[u8],
    device_signer_spki_der: &[u8],
    expected_device_fingerprint: &[u8; 32],
    expected_account_id: &[u8; 32],
    minimum_generation: u64,
) -> Result<DeviceSignedTrustSnapshot, String> {
    let snapshot = verify_trust_state_snapshot(
        exact_snapshot,
        signature_der,
        device_signer_spki_der,
        expected_device_fingerprint,
        expected_account_id,
        minimum_generation,
    )?;
    Ok(DeviceSignedTrustSnapshot {
        snapshot,
        exact_snapshot_sha256: Sha256::digest(exact_snapshot).into(),
    })
}

/// A trust snapshot authenticated by both the local device identity and the
/// currently trusted account root. The account-root signature authorizes the
/// exact snapshot bytes, including the complete revoked-device set and all
/// monotonic counters; a device signature alone is insufficient for witness
/// bootstrap or witness-head advancement.
///
/// The evidence is retained separately so a witness can archive and later
/// re-verify the exact signed envelope.
#[derive(Debug, Clone)]
pub struct RootAuthorizedTrustSnapshot {
    device_snapshot: DeviceSignedTrustSnapshot,
    evidence: RootAuthorizedTrustSnapshotEvidence,
}

/// Exact public verification material retained for independent witness
/// archival and later re-verification. These fields contain public data only.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RootAuthorizedTrustSnapshotEvidence {
    pub exact_snapshot_cbor: Vec<u8>,
    pub device_signature_der: Vec<u8>,
    pub account_root_signature_der: Vec<u8>,
    pub device_signer_spki_der: Vec<u8>,
    pub active_root_spki_der: Vec<u8>,
}

impl RootAuthorizedTrustSnapshot {
    pub fn as_snapshot(&self) -> &AccountTrustSnapshot {
        self.device_snapshot.as_snapshot()
    }

    pub fn exact_snapshot_sha256(&self) -> &[u8; 32] {
        self.device_snapshot.exact_snapshot_sha256()
    }

    /// Original deterministic CBOR and both authorizing signatures, together
    /// with the public keys used during verification.
    pub fn evidence(&self) -> &RootAuthorizedTrustSnapshotEvidence {
        &self.evidence
    }
}

/// Monotonic state retained by one independently operated witness.
/// This is a value contract; a production store must persist it transactionally.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct WitnessHead {
    pub account_id: [u8; 32],
    pub generation: u64,
    pub snapshot_sha256: [u8; 32],
    pub checkpoint_sequence: u64,
    pub checkpoint_sha256: [u8; 32],
    pub active_root_fingerprint: [u8; 32],
    pub rotation_sequence: u64,
    pub revocation_sequence: u64,
    pub revoked_devices_sha256: [u8; 32],
    /// Complete, sorted revoked-device set; witnesses must enforce set inclusion.
    pub revoked_devices: std::collections::BTreeSet<[u8; 32]>,
    pub witness_policy_epoch: u64,
    pub witness_policy_effective_checkpoint_sequence: u64,
    pub witness_policy_sha256: [u8; 32],
}

impl WitnessHead {
    fn from_verified(snapshot: &RootAuthorizedTrustSnapshot) -> Self {
        let value = snapshot.as_snapshot();
        let mut revoked_devices_hasher = Sha256::new();
        revoked_devices_hasher.update(b"LUO-WITNESS-REVOKED-DEVICES-v1");
        for device_id in &value.revoked_devices {
            revoked_devices_hasher.update(device_id);
        }
        Self {
            account_id: value.account_id,
            generation: value.generation,
            snapshot_sha256: *snapshot.exact_snapshot_sha256(),
            checkpoint_sequence: value.checkpoint_sequence,
            checkpoint_sha256: value.checkpoint_sha256,
            active_root_fingerprint: value.active_root_fingerprint,
            rotation_sequence: value.rotation_sequence,
            revocation_sequence: value.revocation_sequence,
            revoked_devices_sha256: revoked_devices_hasher.finalize().into(),
            revoked_devices: value.revoked_devices.clone(),
            witness_policy_epoch: value.witness_policy_epoch,
            witness_policy_effective_checkpoint_sequence: value
                .witness_policy_effective_checkpoint_sequence,
            witness_policy_sha256: value.witness_policy_sha256,
        }
    }
}

/// Storage contract for an independent witness operator.
/// Implementations MUST perform compare-and-swap atomically and durably for
/// each account ID. A process-local mutex or cache is not sufficient.
pub trait WitnessHeadStore {
    fn load_head(&self, account_id: &[u8; 32]) -> Result<Option<WitnessHead>, String>;

    /// Atomically replace the expected head iff the stored head still matches.
    /// None means the account has no head yet.
    fn compare_and_swap(
        &self,
        account_id: &[u8; 32],
        expected: Option<&WitnessHead>,
        replacement: WitnessHead,
    ) -> Result<bool, String>;
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum WitnessAdvanceResult {
    Advanced,
    AlreadyCurrent,
    Conflict,
}

/// Advances one witness head using a root-authorized, already-verified snapshot.
/// Signature verification and root-history/checkpoint authentication must be
/// completed before this function is called.
pub fn advance_witness_head(
    store: &impl WitnessHeadStore,
    candidate: &RootAuthorizedTrustSnapshot,
) -> Result<WitnessAdvanceResult, String> {
    let next = WitnessHead::from_verified(candidate);
    let current = store.load_head(&next.account_id)?;

    if let Some(previous) = current.as_ref() {
        if previous.account_id != next.account_id {
            return Err("witness head account binding mismatch".into());
        }
        if next.generation == previous.generation {
            return if next.snapshot_sha256 == previous.snapshot_sha256 {
                Ok(WitnessAdvanceResult::AlreadyCurrent)
            } else {
                Err("same-generation snapshot equivocation".into())
            };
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
            return Err("active account root changed without a newer rotation".into());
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
            return Err("revoked-device set changed without a new revocation sequence".into());
        }
        if next.witness_policy_epoch < previous.witness_policy_epoch {
            return Err("witness policy epoch rollback".into());
        }
        if next.witness_policy_epoch == previous.witness_policy_epoch
            && (next.witness_policy_sha256 != previous.witness_policy_sha256
                || next.witness_policy_effective_checkpoint_sequence
                    != previous.witness_policy_effective_checkpoint_sequence)
        {
            return Err("witness policy changed without a new policy epoch".into());
        }
        if next.witness_policy_epoch > previous.witness_policy_epoch
            && next.witness_policy_effective_checkpoint_sequence
                <= previous.witness_policy_effective_checkpoint_sequence
        {
            return Err("new witness policy must take effect at a later checkpoint".into());
        }
    }

    let account_id = next.account_id;
    if !store.compare_and_swap(&account_id, current.as_ref(), next)? {
        return Ok(WitnessAdvanceResult::Conflict);
    }
    Ok(WitnessAdvanceResult::Advanced)
}

/// Maximum accepted lifetime for a signed witness-head receipt.
pub const MAX_WITNESS_HEAD_RECEIPT_LIFETIME_SECONDS: u64 = 10 * 60;

/// Claims authenticated by an independent witness after durable head advancement.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct WitnessHeadReceipt {
    pub account_id: [u8; 32],
    pub generation: u64,
    pub snapshot_sha256: [u8; 32],
    pub checkpoint_sequence: u64,
    pub checkpoint_sha256: [u8; 32],
    pub witness_fingerprint: [u8; 32],
    pub issued_at_unix_seconds: u64,
    pub expires_at_unix_seconds: u64,
    pub challenge: [u8; 32],
}

/// Client-pinned claims that a witness receipt must match exactly.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct WitnessHeadReceiptExpectation {
    pub account_id: [u8; 32],
    pub generation: u64,
    pub snapshot_sha256: [u8; 32],
    pub checkpoint_sequence: u64,
    pub checkpoint_sha256: [u8; 32],
    pub challenge: [u8; 32],
    pub trusted_now_unix_seconds: u64,
}

/// Exact deterministic-CBOR receipt bytes and the witness's DER ECDSA signature.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SignedWitnessHeadReceipt {
    pub exact_payload: Vec<u8>,
    pub signature_der: Vec<u8>,
}

/// Signs a receipt for a head that the caller has already committed durably.
///
/// Call this only after `advance_witness_head` returns `Advanced` or
/// `AlreadyCurrent` and the database transaction has committed. Keep the
/// witness private key in a dedicated secret manager or HSM, never in PostgreSQL.
/// Signing boundary for an independently operated witness.
///
/// Implement this with a managed HSM/KMS adapter in production. The private
/// key must never be exported into the HTTP service or stored in PostgreSQL.
/// `sign_message_sha256_ecdsa` signs the exact message bytes using P-256
/// ECDSA with SHA-256 and returns an ASN.1 DER signature.
pub trait WitnessReceiptSigner: Send + Sync {
    fn public_key_spki_der(&self) -> Result<Vec<u8>, String>;
    fn sign_message_sha256_ecdsa(&self, message: &[u8]) -> Result<Vec<u8>, String>;
}

impl WitnessReceiptSigner for p256::ecdsa::SigningKey {
    fn public_key_spki_der(&self) -> Result<Vec<u8>, String> {
        use p256::pkcs8::EncodePublicKey;
        self.verifying_key()
            .to_public_key_der()
            .map(|document| document.as_bytes().to_vec())
            .map_err(|_| "witness public-key encoding failed".to_string())
    }

    fn sign_message_sha256_ecdsa(&self, message: &[u8]) -> Result<Vec<u8>, String> {
        use p256::ecdsa::signature::Signer;
        let mut signature: p256::ecdsa::Signature = self.sign(message);
        if let Some(normalized) = signature.normalize_s() {
            signature = normalized;
        }
        Ok(signature.to_der().as_bytes().to_vec())
    }
}

/// Signs a receipt for a head that the caller has already committed durably.
///
/// Call this only after `advance_witness_head` returns `Advanced` or
/// `AlreadyCurrent` and the database transaction has committed.
pub fn sign_witness_head_receipt(
    head: &WitnessHead,
    challenge: [u8; 32],
    issued_at_unix_seconds: u64,
    expires_at_unix_seconds: u64,
    witness_signing_key: &p256::ecdsa::SigningKey,
) -> Result<SignedWitnessHeadReceipt, String> {
    sign_witness_head_receipt_with_signer(
        head,
        challenge,
        issued_at_unix_seconds,
        expires_at_unix_seconds,
        witness_signing_key,
    )
}

/// Signs a receipt through an abstract signer, allowing the private key to
/// remain inside an HSM/KMS boundary.
pub fn sign_witness_head_receipt_with_signer(
    head: &WitnessHead,
    challenge: [u8; 32],
    issued_at_unix_seconds: u64,
    expires_at_unix_seconds: u64,
    signer: &dyn WitnessReceiptSigner,
) -> Result<SignedWitnessHeadReceipt, String> {
    if head.generation == 0
        || head.checkpoint_sequence == 0
        || head.checkpoint_sha256 == [0; 32]
        || head.snapshot_sha256 == [0; 32]
        || challenge == [0; 32]
        || issued_at_unix_seconds == 0
        || expires_at_unix_seconds <= issued_at_unix_seconds
        || expires_at_unix_seconds - issued_at_unix_seconds
            > MAX_WITNESS_HEAD_RECEIPT_LIFETIME_SECONDS
    {
        return Err("witness receipt claims are outside protocol bounds".into());
    }

    let witness_spki_der = signer.public_key_spki_der()?;
    let witness_fingerprint = validate_p256_spki_der(&witness_spki_der)?;
    let value = Value::Map(vec![
        (Value::from(1u64), Value::from(1u64)),
        (Value::from(2u64), Value::Bytes(head.account_id.to_vec())),
        (Value::from(3u64), Value::from(head.generation)),
        (
            Value::from(4u64),
            Value::Bytes(head.snapshot_sha256.to_vec()),
        ),
        (Value::from(5u64), Value::from(head.checkpoint_sequence)),
        (
            Value::from(6u64),
            Value::Bytes(head.checkpoint_sha256.to_vec()),
        ),
        (
            Value::from(7u64),
            Value::Bytes(witness_fingerprint.to_vec()),
        ),
        (Value::from(8u64), Value::from(issued_at_unix_seconds)),
        (Value::from(9u64), Value::from(expires_at_unix_seconds)),
        (Value::from(10u64), Value::Bytes(challenge.to_vec())),
    ]);
    let exact_payload = cbor2::to_canonical_vec(&value)
        .map_err(|_| "witness receipt canonical encoding failed".to_string())?;
    let message = canonical_signed_profile_message(
        b"LUO-WITNESS-HEAD-RECEIPT-v1",
        &head.account_id,
        &exact_payload,
    )?;
    let raw_signature_der = signer.sign_message_sha256_ecdsa(&message)?;
    let mut signature = p256::ecdsa::Signature::from_der(&raw_signature_der)
        .map_err(|_| "witness signer returned malformed DER ECDSA signature".to_string())?;
    if let Some(normalized) = signature.normalize_s() {
        signature = normalized;
    }
    let signature_der = signature.to_der().as_bytes().to_vec();
    verify_canonical_low_s_signature(
        &witness_spki_der,
        &signature_der,
        &message,
        "witness-head receipt",
    )?;
    Ok(SignedWitnessHeadReceipt {
        exact_payload,
        signature_der,
    })
}

/// Strictly decodes the ten-field version-1 witness-head receipt.
pub fn decode_witness_head_receipt(exact_payload: &[u8]) -> Result<WitnessHeadReceipt, String> {
    let mut fields = decode_fixed_profile_map::<10>(exact_payload, 10, "witness-head receipt")?;
    if take_unsigned(&mut fields, 1, "witness receipt version")? != 1 {
        return Err("unsupported witness-head receipt version".into());
    }
    let account_id = take_fixed_bytes(&mut fields, 2, "witness receipt account ID")?;
    let generation = take_unsigned(&mut fields, 3, "witness receipt generation")?;
    let snapshot_sha256 = take_fixed_bytes(&mut fields, 4, "witness receipt snapshot hash")?;
    let checkpoint_sequence = take_unsigned(&mut fields, 5, "witness receipt checkpoint sequence")?;
    let checkpoint_sha256 = take_fixed_bytes(&mut fields, 6, "witness receipt checkpoint hash")?;
    let witness_fingerprint =
        take_fixed_bytes(&mut fields, 7, "witness receipt witness fingerprint")?;
    let issued_at_unix_seconds = take_unsigned(&mut fields, 8, "witness receipt issue time")?;
    let expires_at_unix_seconds = take_unsigned(&mut fields, 9, "witness receipt expiry")?;
    let challenge = take_fixed_bytes(&mut fields, 10, "witness receipt challenge")?;

    if generation == 0
        || checkpoint_sequence == 0
        || snapshot_sha256 == [0; 32]
        || checkpoint_sha256 == [0; 32]
        || witness_fingerprint == [0; 32]
        || challenge == [0; 32]
        || issued_at_unix_seconds == 0
        || expires_at_unix_seconds <= issued_at_unix_seconds
        || expires_at_unix_seconds - issued_at_unix_seconds
            > MAX_WITNESS_HEAD_RECEIPT_LIFETIME_SECONDS
        || !fields.is_empty()
    {
        return Err("witness-head receipt claims are invalid".into());
    }

    Ok(WitnessHeadReceipt {
        account_id,
        generation,
        snapshot_sha256,
        checkpoint_sequence,
        checkpoint_sha256,
        witness_fingerprint,
        issued_at_unix_seconds,
        expires_at_unix_seconds,
        challenge,
    })
}

/// Verifies a receipt against a client-pinned witness key and a fresh challenge.
pub fn verify_witness_head_receipt(
    exact_payload: &[u8],
    signature_der: &[u8],
    witness_spki_der: &[u8],
    expected: &WitnessHeadReceiptExpectation,
) -> Result<WitnessHeadReceipt, String> {
    let receipt = decode_witness_head_receipt(exact_payload)?;
    if receipt.account_id != expected.account_id
        || receipt.generation != expected.generation
        || receipt.snapshot_sha256 != expected.snapshot_sha256
        || receipt.checkpoint_sequence != expected.checkpoint_sequence
        || receipt.checkpoint_sha256 != expected.checkpoint_sha256
        || receipt.challenge != expected.challenge
    {
        return Err("witness receipt does not match the requested checkpoint challenge".into());
    }
    if expected.trusted_now_unix_seconds == 0
        || receipt.issued_at_unix_seconds > expected.trusted_now_unix_seconds.saturating_add(300)
        || expected.trusted_now_unix_seconds >= receipt.expires_at_unix_seconds
    {
        return Err("witness receipt is expired or has an untrusted issue time".into());
    }
    let fingerprint = validate_p256_spki_der(witness_spki_der)?;
    if receipt.witness_fingerprint != fingerprint {
        return Err("witness receipt signer does not match the pinned witness key".into());
    }
    let message = canonical_signed_profile_message(
        b"LUO-WITNESS-HEAD-RECEIPT-v1",
        &expected.account_id,
        exact_payload,
    )?;
    verify_canonical_low_s_signature(
        witness_spki_der,
        signature_der,
        &message,
        "witness-head receipt",
    )?;
    Ok(receipt)
}

/// Authenticated inputs for dual-signature trust snapshot verification.
pub struct RootAuthorizedTrustSnapshotVerificationContext<'a> {
    pub device_signer_spki_der: &'a [u8],
    pub active_root_spki_der: &'a [u8],
    pub expected_device_fingerprint: &'a [u8; 32],
    pub expected_account_id: &'a [u8; 32],
    pub minimum_generation: u64,
}

/// Verifies the device's local-storage signature and a separate account-root
/// authorization over the exact same snapshot bytes. Both public keys and the
/// generation floor must come from authenticated sources outside the snapshot.
pub fn verify_root_authorized_trust_snapshot(
    exact_snapshot: &[u8],
    device_signature_der: &[u8],
    account_root_signature_der: &[u8],
    trust: &RootAuthorizedTrustSnapshotVerificationContext<'_>,
) -> Result<RootAuthorizedTrustSnapshot, String> {
    let device_snapshot = verify_device_signed_trust_snapshot(
        exact_snapshot,
        device_signature_der,
        trust.device_signer_spki_der,
        trust.expected_device_fingerprint,
        trust.expected_account_id,
        trust.minimum_generation,
    )?;
    let active_root_fingerprint = validate_p256_spki_der(trust.active_root_spki_der)?;
    if device_snapshot.as_snapshot().active_root_fingerprint != active_root_fingerprint {
        return Err(
            "snapshot active-root fingerprint does not match authenticated account root".into(),
        );
    }
    let message = canonical_signed_profile_message(
        b"LUO-TRUST-SNAPSHOT-ROOT-AUTH-v1",
        trust.expected_account_id,
        exact_snapshot,
    )?;
    verify_canonical_low_s_signature(
        trust.active_root_spki_der,
        account_root_signature_der,
        &message,
        "account-root-trust-snapshot-authorization",
    )?;
    Ok(RootAuthorizedTrustSnapshot {
        device_snapshot,
        evidence: RootAuthorizedTrustSnapshotEvidence {
            exact_snapshot_cbor: exact_snapshot.to_vec(),
            device_signature_der: device_signature_der.to_vec(),
            account_root_signature_der: account_root_signature_der.to_vec(),
            device_signer_spki_der: trust.device_signer_spki_der.to_vec(),
            active_root_spki_der: trust.active_root_spki_der.to_vec(),
        },
    })
}

/// A detached receipt plus the public key claimed by its sender.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct WitnessQuorumReceipt {
    pub exact_payload: Vec<u8>,
    pub signature_der: Vec<u8>,
    pub witness_spki_der: Vec<u8>,
}

/// Opaque proof that a root-authorized snapshot is current at a threshold of
/// distinct, independently pinned witness identities.
#[derive(Debug, Clone)]
pub struct WitnessQuorumFreshnessAnchor {
    snapshot: RootAuthorizedTrustSnapshot,
    witness_fingerprints: std::collections::BTreeSet<[u8; 32]>,
    challenge: [u8; 32],
}

impl WitnessQuorumFreshnessAnchor {
    pub fn snapshot(&self) -> &RootAuthorizedTrustSnapshot {
        &self.snapshot
    }
    pub fn witness_fingerprints(&self) -> &std::collections::BTreeSet<[u8; 32]> {
        &self.witness_fingerprints
    }
    /// Challenge whose exact value was signed by every accepted witness receipt.
    pub fn challenge(&self) -> [u8; 32] {
        self.challenge
    }
}

/// Verify fresh receipts for the exact root-authorized snapshot. Its digest
/// binds the complete revoked-device set. Network discovery and operator
/// independence remain caller/deployment responsibilities.
pub fn verify_witness_quorum_freshness_anchor(
    snapshot: &RootAuthorizedTrustSnapshot,
    receipts: &[WitnessQuorumReceipt],
    pinned_witness_spki_der: &[Vec<u8>],
    threshold: usize,
    challenge: [u8; 32],
    trusted_now_unix_seconds: u64,
) -> Result<WitnessQuorumFreshnessAnchor, String> {
    if threshold == 0
        || threshold > pinned_witness_spki_der.len()
        || pinned_witness_spki_der.len() > 64
        || receipts.len() > pinned_witness_spki_der.len()
        || challenge == [0; 32]
    {
        return Err("witness quorum size, threshold, or challenge is invalid".into());
    }
    let mut pinned = std::collections::BTreeSet::new();
    for spki in pinned_witness_spki_der {
        if !pinned.insert(validate_p256_spki_der(spki)?) {
            return Err("witness pin set contains duplicate identities".into());
        }
    }
    let claims = snapshot.as_snapshot();
    let expected = WitnessHeadReceiptExpectation {
        account_id: claims.account_id,
        generation: claims.generation,
        snapshot_sha256: *snapshot.exact_snapshot_sha256(),
        checkpoint_sequence: claims.checkpoint_sequence,
        checkpoint_sha256: claims.checkpoint_sha256,
        challenge,
        trusted_now_unix_seconds,
    };
    let mut accepted = std::collections::BTreeSet::new();
    for item in receipts {
        let receipt = verify_witness_head_receipt(
            &item.exact_payload,
            &item.signature_der,
            &item.witness_spki_der,
            &expected,
        )?;
        if !pinned.contains(&receipt.witness_fingerprint) {
            return Err("receipt signer is not independently pinned".into());
        }
        if !accepted.insert(receipt.witness_fingerprint) {
            return Err("duplicate witness identity cannot count twice".into());
        }
    }
    if accepted.len() < threshold {
        return Err("fresh witness receipt threshold was not met".into());
    }
    Ok(WitnessQuorumFreshnessAnchor {
        snapshot: snapshot.clone(),
        witness_fingerprints: accepted,
        challenge,
    })
}

/// Advance a local witness only from a quorum-certified baseline.
///
/// An empty database is seeded with the exact snapshot carried by the anchor.
/// A non-empty database must already equal that exact anchor; otherwise the
/// operator must refresh/reconcile its quorum proof before signing anything.
/// The candidate is then processed by the ordinary monotonic successor rules.
pub fn advance_witness_head_from_quorum_anchor(
    store: &impl WitnessHeadStore,
    candidate: &RootAuthorizedTrustSnapshot,
    anchor: &WitnessQuorumFreshnessAnchor,
) -> Result<WitnessAdvanceResult, String> {
    let anchor_head = WitnessHead::from_verified(&anchor.snapshot);
    let candidate_account = candidate.as_snapshot().account_id;
    if candidate_account != anchor_head.account_id {
        return Err("quorum freshness anchor belongs to another account".into());
    }

    match store.load_head(&anchor_head.account_id)? {
        None => {
            if !store.compare_and_swap(&anchor_head.account_id, None, anchor_head.clone())? {
                return Ok(WitnessAdvanceResult::Conflict);
            }
        }
        Some(current) if current != anchor_head => {
            return Err("local witness head does not match the fresh quorum anchor".into());
        }
        Some(_) => {}
    }

    advance_witness_head(store, candidate)
}

#[cfg(test)]
mod tests {
    use super::*;
    use p256::ecdsa::{signature::Signer, SigningKey};
    use p256::pkcs8::EncodePublicKey;

    fn receipt_expectation(
        head: &WitnessHead,
        challenge: [u8; 32],
        trusted_now_unix_seconds: u64,
    ) -> WitnessHeadReceiptExpectation {
        WitnessHeadReceiptExpectation {
            account_id: head.account_id,
            generation: head.generation,
            snapshot_sha256: head.snapshot_sha256,
            checkpoint_sequence: head.checkpoint_sequence,
            checkpoint_sha256: head.checkpoint_sha256,
            challenge,
            trusted_now_unix_seconds,
        }
    }

    fn key(byte: u8) -> SigningKey {
        SigningKey::from_slice(&[byte; 32]).expect("valid deterministic P-256 test key")
    }

    fn low_s_signature(key: &SigningKey, message: &[u8]) -> Vec<u8> {
        let mut signature: Signature = key.sign(message);
        if let Some(normalized) = signature.normalize_s() {
            signature = normalized;
        }
        signature.to_der().as_bytes().to_vec()
    }

    fn snapshot(
        account: [u8; 32],
        root_fingerprint: [u8; 32],
        generation: u64,
        checkpoint_sequence: u64,
        checkpoint_hash: [u8; 32],
        revoked_devices: &[[u8; 32]],
    ) -> Vec<u8> {
        snapshot_with_revocation_sequence(
            account,
            root_fingerprint,
            generation,
            checkpoint_sequence,
            checkpoint_hash,
            0,
            revoked_devices,
        )
    }

    fn snapshot_with_revocation_sequence(
        account: [u8; 32],
        root_fingerprint: [u8; 32],
        generation: u64,
        checkpoint_sequence: u64,
        checkpoint_hash: [u8; 32],
        revocation_sequence: u64,
        revoked_devices: &[[u8; 32]],
    ) -> Vec<u8> {
        let value = Value::Map(vec![
            (Value::from(1u64), Value::from(2u64)),
            (Value::from(2u64), Value::Bytes(account.to_vec())),
            (Value::from(3u64), Value::Bytes(root_fingerprint.to_vec())),
            (Value::from(4u64), Value::from(0u64)),
            (Value::from(5u64), Value::from(revocation_sequence)),
            (Value::from(6u64), Value::from(generation)),
            (Value::from(7u64), Value::from(checkpoint_sequence)),
            (Value::from(8u64), Value::Bytes(checkpoint_hash.to_vec())),
            (Value::from(9u64), Value::from(0u64)),
            (Value::from(10u64), Value::from(0u64)),
            (Value::from(11u64), Value::Bytes(vec![0u8; 32])),
            (
                Value::from(12u64),
                Value::Array(
                    revoked_devices
                        .iter()
                        .map(|device_id| Value::Bytes(device_id.to_vec()))
                        .collect(),
                ),
            ),
        ]);
        cbor2::to_canonical_vec(&value).expect("canonical snapshot")
    }

    fn verified_candidate(
        generation: u64,
        checkpoint_sequence: u64,
        checkpoint_hash: [u8; 32],
        revoked_devices: &[[u8; 32]],
    ) -> RootAuthorizedTrustSnapshot {
        verified_candidate_with_revocation_sequence(
            generation,
            checkpoint_sequence,
            checkpoint_hash,
            0,
            revoked_devices,
        )
    }

    fn verified_candidate_with_revocation_sequence(
        generation: u64,
        checkpoint_sequence: u64,
        checkpoint_hash: [u8; 32],
        revocation_sequence: u64,
        revoked_devices: &[[u8; 32]],
    ) -> RootAuthorizedTrustSnapshot {
        let device = key(1);
        let root = key(2);
        let device_spki = device.verifying_key().to_public_key_der().unwrap();
        let root_spki = root.verifying_key().to_public_key_der().unwrap();
        let account = [0x44; 32];
        let root_fingerprint: [u8; 32] = Sha256::digest(root_spki.as_bytes()).into();
        let bytes = snapshot_with_revocation_sequence(
            account,
            root_fingerprint,
            generation,
            checkpoint_sequence,
            checkpoint_hash,
            revocation_sequence,
            revoked_devices,
        );
        let device_message =
            canonical_signed_profile_message(b"LUO-TRUST-SNAPSHOT-v1", &account, &bytes).unwrap();
        let root_message =
            canonical_signed_profile_message(b"LUO-TRUST-SNAPSHOT-ROOT-AUTH-v1", &account, &bytes)
                .unwrap();
        let device_signature = low_s_signature(&device, &device_message);
        let root_signature = low_s_signature(&root, &root_message);
        let device_fingerprint: [u8; 32] = Sha256::digest(device_spki.as_bytes()).into();
        let context = RootAuthorizedTrustSnapshotVerificationContext {
            device_signer_spki_der: device_spki.as_bytes(),
            active_root_spki_der: root_spki.as_bytes(),
            expected_device_fingerprint: &device_fingerprint,
            expected_account_id: &account,
            minimum_generation: generation,
        };
        verify_root_authorized_trust_snapshot(&bytes, &device_signature, &root_signature, &context)
            .unwrap()
    }

    #[derive(Default)]
    struct MemoryWitnessStore(std::cell::RefCell<Option<WitnessHead>>);

    impl WitnessHeadStore for MemoryWitnessStore {
        fn load_head(&self, account_id: &[u8; 32]) -> Result<Option<WitnessHead>, String> {
            let head = self.0.borrow().clone();
            if head
                .as_ref()
                .is_some_and(|value| &value.account_id != account_id)
            {
                return Err("test store account mismatch".into());
            }
            Ok(head)
        }

        fn compare_and_swap(
            &self,
            account_id: &[u8; 32],
            expected: Option<&WitnessHead>,
            replacement: WitnessHead,
        ) -> Result<bool, String> {
            let mut current = self.0.borrow_mut();
            if current.as_ref() != expected {
                return Ok(false);
            }
            if &replacement.account_id != account_id {
                return Err("test store replacement account mismatch".into());
            }
            *current = Some(replacement);
            Ok(true)
        }
    }

    #[test]
    fn witness_head_advances_once_and_identical_retry_is_idempotent() {
        let store = MemoryWitnessStore::default();
        let first = verified_candidate(1, 0, [0; 32], &[]);
        assert_eq!(
            advance_witness_head(&store, &first).unwrap(),
            WitnessAdvanceResult::Advanced
        );
        assert_eq!(
            advance_witness_head(&store, &first).unwrap(),
            WitnessAdvanceResult::AlreadyCurrent
        );
        let second = verified_candidate(2, 0, [0; 32], &[]);
        assert_eq!(
            advance_witness_head(&store, &second).unwrap(),
            WitnessAdvanceResult::Advanced
        );
        assert_eq!(store.0.borrow().as_ref().unwrap().generation, 2);
    }

    #[test]
    fn witness_head_rejects_skipped_generations() {
        let store = MemoryWitnessStore::default();
        let first = verified_candidate(1, 0, [0; 32], &[]);
        advance_witness_head(&store, &first).unwrap();
        let skipped = verified_candidate(3, 0, [0; 32], &[]);
        assert!(advance_witness_head(&store, &skipped).is_err());
        assert_eq!(store.0.borrow().as_ref().unwrap().generation, 1);
    }

    #[test]
    fn witness_head_rejects_same_generation_checkpoint_equivocation() {
        let store = MemoryWitnessStore::default();
        let first = verified_candidate(1, 1, [0x11; 32], &[]);
        advance_witness_head(&store, &first).unwrap();
        let conflicting = verified_candidate(1, 1, [0x22; 32], &[]);
        assert!(advance_witness_head(&store, &conflicting).is_err());
        let checkpoint_conflict = verified_candidate(2, 1, [0x22; 32], &[]);
        assert!(advance_witness_head(&store, &checkpoint_conflict).is_err());
        assert_eq!(
            store.0.borrow().as_ref().unwrap().checkpoint_sha256,
            [0x11; 32]
        );
    }

    #[test]
    fn witness_head_never_allows_revoked_device_resurrection() {
        let store = MemoryWitnessStore::default();
        let checkpoint_hash = [0u8; 32];
        let initial = verified_candidate_with_revocation_sequence(1, 0, checkpoint_hash, 0, &[]);
        advance_witness_head(&store, &initial).unwrap();
        let revoked =
            verified_candidate_with_revocation_sequence(2, 0, checkpoint_hash, 1, &[[0x55; 32]]);
        advance_witness_head(&store, &revoked).unwrap();
        let resurrection =
            verified_candidate_with_revocation_sequence(3, 0, checkpoint_hash, 2, &[]);
        assert!(advance_witness_head(&store, &resurrection).is_err());
        assert_eq!(store.0.borrow().as_ref().unwrap().generation, 2);
        assert!(store
            .0
            .borrow()
            .as_ref()
            .unwrap()
            .revoked_devices
            .contains(&[0x55; 32]));
    }

    #[test]
    fn witness_head_rejects_revoked_device_change_without_sequence_advance() {
        let store = MemoryWitnessStore::default();
        let first = verified_candidate(1, 0, [0; 32], &[]);
        advance_witness_head(&store, &first).unwrap();
        let changed = verified_candidate(2, 0, [0; 32], &[[0x55; 32]]);
        assert!(advance_witness_head(&store, &changed).is_err());
        assert_eq!(store.0.borrow().as_ref().unwrap().generation, 1);
    }

    #[test]
    fn witness_receipt_signs_exact_head_and_fresh_challenge() {
        let witness = key(9);
        let witness_spki = witness.verifying_key().to_public_key_der().unwrap();
        let head = WitnessHead {
            account_id: [1; 32],
            generation: 7,
            snapshot_sha256: [2; 32],
            checkpoint_sequence: 5,
            checkpoint_sha256: [3; 32],
            active_root_fingerprint: [4; 32],
            rotation_sequence: 2,
            revocation_sequence: 1,
            revoked_devices_sha256: [5; 32],
            revoked_devices: std::collections::BTreeSet::new(),
            witness_policy_epoch: 3,
            witness_policy_effective_checkpoint_sequence: 4,
            witness_policy_sha256: [6; 32],
        };
        let challenge = [7; 32];
        let signed = sign_witness_head_receipt(&head, challenge, 1_000, 1_300, &witness).unwrap();
        let verified = verify_witness_head_receipt(
            &signed.exact_payload,
            &signed.signature_der,
            witness_spki.as_bytes(),
            &receipt_expectation(&head, challenge, 1_100),
        )
        .unwrap();
        let expected_fingerprint: [u8; 32] = Sha256::digest(witness_spki.as_bytes()).into();
        assert_eq!(verified.witness_fingerprint, expected_fingerprint);
        let wrong_challenge = [8; 32];
        assert!(verify_witness_head_receipt(
            &signed.exact_payload,
            &signed.signature_der,
            witness_spki.as_bytes(),
            &receipt_expectation(&head, wrong_challenge, 1_100),
        )
        .is_err());
    }

    struct TestHsmSigner(SigningKey);

    impl WitnessReceiptSigner for TestHsmSigner {
        fn public_key_spki_der(&self) -> Result<Vec<u8>, String> {
            use p256::pkcs8::EncodePublicKey;
            self.0
                .verifying_key()
                .to_public_key_der()
                .map(|document| document.as_bytes().to_vec())
                .map_err(|_| "test HSM public-key encoding failed".to_string())
        }

        fn sign_message_sha256_ecdsa(&self, message: &[u8]) -> Result<Vec<u8>, String> {
            use p256::ecdsa::signature::Signer;
            let signature: p256::ecdsa::Signature = self.0.sign(message);
            Ok(signature.to_der().as_bytes().to_vec())
        }
    }

    #[test]
    fn witness_receipt_supports_external_hsm_signer() {
        let hsm = TestHsmSigner(key(18));
        let witness_spki = hsm.public_key_spki_der().unwrap();
        let head = WitnessHead {
            account_id: [19; 32],
            generation: 2,
            snapshot_sha256: [20; 32],
            checkpoint_sequence: 3,
            checkpoint_sha256: [21; 32],
            active_root_fingerprint: [22; 32],
            rotation_sequence: 0,
            revocation_sequence: 0,
            revoked_devices_sha256: [23; 32],
            revoked_devices: std::collections::BTreeSet::new(),
            witness_policy_epoch: 1,
            witness_policy_effective_checkpoint_sequence: 1,
            witness_policy_sha256: [24; 32],
        };
        let challenge = [25; 32];
        let signed =
            sign_witness_head_receipt_with_signer(&head, challenge, 3_000, 3_300, &hsm).unwrap();
        let verified = verify_witness_head_receipt(
            &signed.exact_payload,
            &signed.signature_der,
            &witness_spki,
            &receipt_expectation(&head, challenge, 3_100),
        )
        .unwrap();
        assert_eq!(verified.account_id, head.account_id);
        assert_eq!(verified.challenge, challenge);
    }

    #[test]
    fn witness_receipt_rejects_expiry_and_payload_tampering() {
        let witness = key(10);
        let witness_spki = witness.verifying_key().to_public_key_der().unwrap();
        let head = WitnessHead {
            account_id: [11; 32],
            generation: 1,
            snapshot_sha256: [12; 32],
            checkpoint_sequence: 1,
            checkpoint_sha256: [13; 32],
            active_root_fingerprint: [14; 32],
            rotation_sequence: 0,
            revocation_sequence: 0,
            revoked_devices_sha256: [15; 32],
            revoked_devices: std::collections::BTreeSet::new(),
            witness_policy_epoch: 1,
            witness_policy_effective_checkpoint_sequence: 1,
            witness_policy_sha256: [16; 32],
        };
        let challenge = [17; 32];
        let signed = sign_witness_head_receipt(&head, challenge, 2_000, 2_300, &witness).unwrap();
        assert!(verify_witness_head_receipt(
            &signed.exact_payload,
            &signed.signature_der,
            witness_spki.as_bytes(),
            &receipt_expectation(&head, challenge, 2_300),
        )
        .is_err());
        assert!(verify_witness_head_receipt(
            &signed.exact_payload,
            &signed.signature_der,
            witness_spki.as_bytes(),
            &receipt_expectation(&head, challenge, 2_301),
        )
        .is_err());
        let mut tampered = signed.exact_payload.clone();
        tampered[0] ^= 1;
        assert!(verify_witness_head_receipt(
            &tampered,
            &signed.signature_der,
            witness_spki.as_bytes(),
            &receipt_expectation(&head, challenge, 2_100),
        )
        .is_err());
    }

    #[test]
    fn requires_device_and_active_root_signatures_over_identical_bytes() {
        let device = key(1);
        let root = key(2);
        let device_spki = device.verifying_key().to_public_key_der().unwrap();
        let root_spki = root.verifying_key().to_public_key_der().unwrap();
        let account = [0x44; 32];
        let root_fingerprint: [u8; 32] = Sha256::digest(root_spki.as_bytes()).into();
        let bytes = snapshot(account, root_fingerprint, 1, 0, [0; 32], &[]);
        let device_message =
            canonical_signed_profile_message(b"LUO-TRUST-SNAPSHOT-v1", &account, &bytes).unwrap();
        let root_message =
            canonical_signed_profile_message(b"LUO-TRUST-SNAPSHOT-ROOT-AUTH-v1", &account, &bytes)
                .unwrap();
        let device_signature = low_s_signature(&device, &device_message);
        let root_signature = low_s_signature(&root, &root_message);
        let device_fingerprint: [u8; 32] = Sha256::digest(device_spki.as_bytes()).into();
        let context = RootAuthorizedTrustSnapshotVerificationContext {
            device_signer_spki_der: device_spki.as_bytes(),
            active_root_spki_der: root_spki.as_bytes(),
            expected_device_fingerprint: &device_fingerprint,
            expected_account_id: &account,
            minimum_generation: 1,
        };
        let verified = verify_root_authorized_trust_snapshot(
            &bytes,
            &device_signature,
            &root_signature,
            &context,
        )
        .expect("both authorized signatures should verify");
        assert_eq!(verified.as_snapshot().generation, 1);
        let expected_snapshot_hash: [u8; 32] = Sha256::digest(&bytes).into();
        assert_eq!(verified.exact_snapshot_sha256(), &expected_snapshot_hash);
        let evidence = verified.evidence();
        assert_eq!(evidence.exact_snapshot_cbor, bytes);
        assert_eq!(evidence.device_signature_der, device_signature);
        assert_eq!(evidence.account_root_signature_der, root_signature);
        assert_eq!(evidence.device_signer_spki_der, device_spki.as_bytes());
        assert_eq!(evidence.active_root_spki_der, root_spki.as_bytes());
    }

    #[test]
    fn rejects_device_key_substitution_for_account_root_authorization() {
        let device = key(1);
        let root = key(2);
        let device_spki = device.verifying_key().to_public_key_der().unwrap();
        let root_spki = root.verifying_key().to_public_key_der().unwrap();
        let account = [0x44; 32];
        let root_fingerprint: [u8; 32] = Sha256::digest(root_spki.as_bytes()).into();
        let bytes = snapshot(account, root_fingerprint, 1, 0, [0; 32], &[]);
        let device_message =
            canonical_signed_profile_message(b"LUO-TRUST-SNAPSHOT-v1", &account, &bytes).unwrap();
        let root_message =
            canonical_signed_profile_message(b"LUO-TRUST-SNAPSHOT-ROOT-AUTH-v1", &account, &bytes)
                .unwrap();
        let device_signature = low_s_signature(&device, &device_message);
        let substituted_root_signature = low_s_signature(&device, &root_message);
        let device_fingerprint: [u8; 32] = Sha256::digest(device_spki.as_bytes()).into();
        let context = RootAuthorizedTrustSnapshotVerificationContext {
            device_signer_spki_der: device_spki.as_bytes(),
            active_root_spki_der: root_spki.as_bytes(),
            expected_device_fingerprint: &device_fingerprint,
            expected_account_id: &account,
            minimum_generation: 1,
        };
        assert!(verify_root_authorized_trust_snapshot(
            &bytes,
            &device_signature,
            &substituted_root_signature,
            &context,
        )
        .is_err());
    }

    fn root_rotation_payload(
        account: [u8; 32],
        previous_fingerprint: [u8; 32],
        new_fingerprint: [u8; 32],
        sequence: u64,
        issued_at: u64,
    ) -> Vec<u8> {
        let value = Value::Map(vec![
            (Value::from(1u64), Value::from(1u64)),
            (Value::from(2u64), Value::Bytes(account.to_vec())),
            (Value::from(3u64), Value::from(sequence)),
            (Value::from(4u64), Value::from(issued_at)),
            (
                Value::from(5u64),
                Value::Bytes(previous_fingerprint.to_vec()),
            ),
            (Value::from(6u64), Value::Bytes(new_fingerprint.to_vec())),
        ]);
        cbor2::to_canonical_vec(&value).expect("canonical rotation payload")
    }

    #[test]
    fn authenticated_root_history_advances_only_after_dual_signed_next_rotation() {
        let genesis = key(3);
        let next_root = key(4);
        let genesis_spki = genesis.verifying_key().to_public_key_der().unwrap();
        let next_spki = next_root.verifying_key().to_public_key_der().unwrap();
        let account = derive_account_id_from_genesis_spki(genesis_spki.as_bytes()).unwrap();
        let old_fingerprint: [u8; 32] = Sha256::digest(genesis_spki.as_bytes()).into();
        let new_fingerprint: [u8; 32] = Sha256::digest(next_spki.as_bytes()).into();
        let payload = root_rotation_payload(account, old_fingerprint, new_fingerprint, 1, 1_000);
        let message =
            canonical_signed_profile_message(b"LUO-ROOT-ROTATION-v1", &account, &payload).unwrap();
        let old_signature = low_s_signature(&genesis, &message);
        let new_signature = low_s_signature(&next_root, &message);

        let initial = AuthenticatedAccountRoot::from_genesis(genesis_spki.as_bytes()).unwrap();
        let advanced = initial
            .apply_rotation(
                &payload,
                &old_signature,
                &new_signature,
                next_spki.as_bytes(),
                1_000,
            )
            .unwrap();
        assert_eq!(advanced.account_id(), &account);
        assert_eq!(advanced.rotation_sequence(), 1);
        assert_eq!(advanced.active_root_spki_der(), next_spki.as_bytes());
        assert_eq!(advanced.active_root_fingerprint().unwrap(), new_fingerprint);

        assert!(advanced
            .apply_rotation(
                &payload,
                &old_signature,
                &new_signature,
                next_spki.as_bytes(),
                1_000,
            )
            .is_err());
    }

    #[test]
    fn root_rotation_history_replays_from_genesis_and_rejects_truncation_or_reordering() {
        let genesis = key(6);
        let first = key(7);
        let second = key(8);
        let genesis_spki = genesis.verifying_key().to_public_key_der().unwrap();
        let first_spki = first.verifying_key().to_public_key_der().unwrap();
        let second_spki = second.verifying_key().to_public_key_der().unwrap();
        let account = derive_account_id_from_genesis_spki(genesis_spki.as_bytes()).unwrap();

        let genesis_fingerprint: [u8; 32] = Sha256::digest(genesis_spki.as_bytes()).into();
        let first_fingerprint: [u8; 32] = Sha256::digest(first_spki.as_bytes()).into();
        let second_fingerprint: [u8; 32] = Sha256::digest(second_spki.as_bytes()).into();

        let first_payload =
            root_rotation_payload(account, genesis_fingerprint, first_fingerprint, 1, 1_000);
        let first_message =
            canonical_signed_profile_message(b"LUO-ROOT-ROTATION-v1", &account, &first_payload)
                .unwrap();
        let first_record = RootRotationRecord {
            exact_payload: first_payload,
            old_root_signature_der: low_s_signature(&genesis, &first_message),
            new_root_signature_der: low_s_signature(&first, &first_message),
            new_root_spki_der: first_spki.as_bytes().to_vec(),
        };

        let second_payload =
            root_rotation_payload(account, first_fingerprint, second_fingerprint, 2, 1_100);
        let second_message =
            canonical_signed_profile_message(b"LUO-ROOT-ROTATION-v1", &account, &second_payload)
                .unwrap();
        let second_record = RootRotationRecord {
            exact_payload: second_payload,
            old_root_signature_der: low_s_signature(&first, &second_message),
            new_root_signature_der: low_s_signature(&second, &second_message),
            new_root_spki_der: second_spki.as_bytes().to_vec(),
        };

        let verified = verify_root_rotation_chain(
            genesis_spki.as_bytes(),
            &[first_record.clone(), second_record.clone()],
            1_100,
        )
        .unwrap();
        assert_eq!(verified.rotation_sequence(), 2);
        assert_eq!(verified.active_root_spki_der(), second_spki.as_bytes());

        assert!(verify_root_rotation_chain(
            genesis_spki.as_bytes(),
            std::slice::from_ref(&second_record),
            1_100,
        )
        .is_err());
        assert!(verify_root_rotation_chain(
            genesis_spki.as_bytes(),
            &[first_record, second_record],
            700,
        )
        .is_err());
    }

    #[test]
    fn rejects_root_rotation_without_new_root_proof_or_exact_sequence() {
        let genesis = key(3);
        let next_root = key(4);
        let impostor = key(5);
        let genesis_spki = genesis.verifying_key().to_public_key_der().unwrap();
        let next_spki = next_root.verifying_key().to_public_key_der().unwrap();
        let impostor_spki = impostor.verifying_key().to_public_key_der().unwrap();
        let account = derive_account_id_from_genesis_spki(genesis_spki.as_bytes()).unwrap();
        let old_fingerprint: [u8; 32] = Sha256::digest(genesis_spki.as_bytes()).into();
        let new_fingerprint: [u8; 32] = Sha256::digest(next_spki.as_bytes()).into();
        let payload = root_rotation_payload(account, old_fingerprint, new_fingerprint, 2, 1_000);
        let message =
            canonical_signed_profile_message(b"LUO-ROOT-ROTATION-v1", &account, &payload).unwrap();
        let old_signature = low_s_signature(&genesis, &message);
        let impostor_signature = low_s_signature(&impostor, &message);
        let initial = AuthenticatedAccountRoot::from_genesis(genesis_spki.as_bytes()).unwrap();

        assert!(initial
            .apply_rotation(
                &payload,
                &old_signature,
                &impostor_signature,
                next_spki.as_bytes(),
                1_000,
            )
            .is_err());
        assert!(initial
            .apply_rotation(
                &payload,
                &old_signature,
                &low_s_signature(&next_root, &message),
                next_spki.as_bytes(),
                1_000,
            )
            .is_err());
        assert!(initial
            .apply_rotation(
                &payload,
                &old_signature,
                &low_s_signature(&next_root, &message),
                impostor_spki.as_bytes(),
                1_000,
            )
            .is_err());
    }

    #[test]
    fn rejects_snapshot_bytes_changed_after_signing() {
        let device = key(1);
        let root = key(2);
        let device_spki = device.verifying_key().to_public_key_der().unwrap();
        let root_spki = root.verifying_key().to_public_key_der().unwrap();
        let account = [0x44; 32];
        let root_fingerprint: [u8; 32] = Sha256::digest(root_spki.as_bytes()).into();
        let mut bytes = snapshot(account, root_fingerprint, 1, 0, [0; 32], &[]);
        let device_message =
            canonical_signed_profile_message(b"LUO-TRUST-SNAPSHOT-v1", &account, &bytes).unwrap();
        let root_message =
            canonical_signed_profile_message(b"LUO-TRUST-SNAPSHOT-ROOT-AUTH-v1", &account, &bytes)
                .unwrap();
        let device_signature = low_s_signature(&device, &device_message);
        let root_signature = low_s_signature(&root, &root_message);
        let last_index = bytes.len() - 1;
        bytes[last_index] ^= 1;
        let device_fingerprint: [u8; 32] = Sha256::digest(device_spki.as_bytes()).into();
        let context = RootAuthorizedTrustSnapshotVerificationContext {
            device_signer_spki_der: device_spki.as_bytes(),
            active_root_spki_der: root_spki.as_bytes(),
            expected_device_fingerprint: &device_fingerprint,
            expected_account_id: &account,
            minimum_generation: 1,
        };
        assert!(verify_root_authorized_trust_snapshot(
            &bytes,
            &device_signature,
            &root_signature,
            &context,
        )
        .is_err());
    }

    #[derive(Default)]
    struct MemoryWitnessHeadStore(std::sync::Mutex<Option<WitnessHead>>);

    impl WitnessHeadStore for MemoryWitnessHeadStore {
        fn load_head(&self, account_id: &[u8; 32]) -> Result<Option<WitnessHead>, String> {
            let head = self.0.lock().map_err(|_| "poisoned".to_string())?.clone();
            if head
                .as_ref()
                .is_some_and(|value| &value.account_id != account_id)
            {
                return Err("account mismatch".into());
            }
            Ok(head)
        }

        fn compare_and_swap(
            &self,
            account_id: &[u8; 32],
            expected: Option<&WitnessHead>,
            replacement: WitnessHead,
        ) -> Result<bool, String> {
            let mut current = self.0.lock().map_err(|_| "poisoned".to_string())?;
            if current.as_ref() != expected || replacement.account_id != *account_id {
                return Ok(false);
            }
            *current = Some(replacement);
            Ok(true)
        }
    }

    #[test]
    fn witness_head_bootstrap_and_updates_require_exact_quorum_baseline() {
        let baseline = verified_candidate(1, 1, [0x55; 32], &[[0x77; 32]]);
        let baseline_head = WitnessHead::from_verified(&baseline);
        let witness_a = key(31);
        let witness_b = key(32);
        let challenge = [0x33; 32];
        let pins = vec![
            witness_a
                .verifying_key()
                .to_public_key_der()
                .unwrap()
                .as_bytes()
                .to_vec(),
            witness_b
                .verifying_key()
                .to_public_key_der()
                .unwrap()
                .as_bytes()
                .to_vec(),
        ];
        let receipts = [&witness_a, &witness_b].map(|signer| {
            let receipt =
                sign_witness_head_receipt(&baseline_head, challenge, 1_000, 1_300, signer).unwrap();
            WitnessQuorumReceipt {
                exact_payload: receipt.exact_payload,
                signature_der: receipt.signature_der,
                witness_spki_der: signer
                    .verifying_key()
                    .to_public_key_der()
                    .unwrap()
                    .as_bytes()
                    .to_vec(),
            }
        });
        let anchor = verify_witness_quorum_freshness_anchor(
            &baseline, &receipts, &pins, 2, challenge, 1_100,
        )
        .unwrap();

        let empty_store = MemoryWitnessHeadStore::default();
        assert_eq!(
            advance_witness_head_from_quorum_anchor(&empty_store, &baseline, &anchor).unwrap(),
            WitnessAdvanceResult::AlreadyCurrent
        );
        assert_eq!(
            empty_store.load_head(&baseline_head.account_id).unwrap(),
            Some(baseline_head.clone())
        );

        let successor = verified_candidate_with_revocation_sequence(
            2,
            1,
            [0x55; 32],
            1,
            &[[0x77; 32], [0x78; 32]],
        );
        assert_eq!(
            advance_witness_head_from_quorum_anchor(&empty_store, &successor, &anchor).unwrap(),
            WitnessAdvanceResult::Advanced
        );

        let stale_or_divergent_store = MemoryWitnessHeadStore::default();
        let mut divergent = baseline_head;
        divergent.snapshot_sha256 = [0x99; 32];
        *stale_or_divergent_store.0.lock().unwrap() = Some(divergent);
        assert!(advance_witness_head_from_quorum_anchor(
            &stale_or_divergent_store,
            &successor,
            &anchor,
        )
        .is_err());
    }

    #[test]
    fn witness_freshness_anchor_requires_distinct_pinned_receipts() {
        let candidate = verified_candidate(1, 1, [0x55; 32], &[[0x77; 32]]);
        let head = WitnessHead::from_verified(&candidate);
        let witness_a = key(21);
        let witness_b = key(22);
        let spki_a = witness_a.verifying_key().to_public_key_der().unwrap();
        let spki_b = witness_b.verifying_key().to_public_key_der().unwrap();
        let challenge = [0x33; 32];
        let signed = |signer: &SigningKey| {
            let receipt =
                sign_witness_head_receipt(&head, challenge, 1_000, 1_300, signer).unwrap();
            WitnessQuorumReceipt {
                exact_payload: receipt.exact_payload,
                signature_der: receipt.signature_der,
                witness_spki_der: signer
                    .verifying_key()
                    .to_public_key_der()
                    .unwrap()
                    .as_bytes()
                    .to_vec(),
            }
        };
        let a = signed(&witness_a);
        let b = signed(&witness_b);
        let pins = vec![spki_a.as_bytes().to_vec(), spki_b.as_bytes().to_vec()];
        let anchor = verify_witness_quorum_freshness_anchor(
            &candidate,
            &[a.clone(), b.clone()],
            &pins,
            2,
            challenge,
            1_100,
        )
        .unwrap();
        assert_eq!(anchor.challenge(), challenge);
        assert_eq!(anchor.witness_fingerprints().len(), 2);
        assert!(verify_witness_quorum_freshness_anchor(
            &candidate,
            &[a.clone(), b.clone()],
            &pins,
            2,
            [0x34; 32],
            1_100,
        )
        .is_err());
        assert!(verify_witness_quorum_freshness_anchor(
            &candidate,
            std::slice::from_ref(&a),
            &pins,
            2,
            challenge,
            1_100,
        )
        .is_err());
        assert!(verify_witness_quorum_freshness_anchor(
            &candidate,
            &[a.clone(), a.clone()],
            &pins,
            2,
            challenge,
            1_100,
        )
        .is_err());
        let impostor = key(23);
        let receipt = sign_witness_head_receipt(&head, challenge, 1_000, 1_300, &impostor).unwrap();
        let unpinned = WitnessQuorumReceipt {
            exact_payload: receipt.exact_payload,
            signature_der: receipt.signature_der,
            witness_spki_der: impostor
                .verifying_key()
                .to_public_key_der()
                .unwrap()
                .as_bytes()
                .to_vec(),
        };
        assert!(verify_witness_quorum_freshness_anchor(
            &candidate,
            &[a, unpinned],
            &pins,
            2,
            challenge,
            1_100,
        )
        .is_err());
    }
}
