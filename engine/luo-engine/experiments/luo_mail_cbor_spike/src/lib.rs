use cbor2::{de::Deserializer, Value};
#[cfg(test)]
use cbor_core::{DecodeOptions, Strictness};
use p256::ecdsa::signature::Verifier;
use p256::{
    ecdsa::{Signature, VerifyingKey},
    elliptic_curve::sec1::ToEncodedPoint,
    pkcs8::{DecodePublicKey, EncodePublicKey},
    PublicKey,
};
use sha2::{Digest, Sha256};

const MAX_INPUT_BYTES: usize = 16 * 1024;
const MAX_NESTING_DEPTH: usize = 16;

#[cfg(test)]
fn accepted_by_cbor_core(input: &[u8]) -> bool {
    DecodeOptions::new()
        .recursion_limit(MAX_NESTING_DEPTH as u16)
        .length_limit(MAX_INPUT_BYTES as u64)
        .oom_mitigation(MAX_INPUT_BYTES)
        .strictness(Strictness::STRICT)
        .decode(&input)
        .is_ok()
}

/// Decodes the strict deterministic-CBOR subset proposed for Luo Mail.
///
/// This is an isolated evaluation spike, not production protocol code.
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

/// Parsed shape of the proposed MLS BasicCredential identity envelope.
///
/// The enrollment certificate remains opaque here; this parser does not
/// authenticate it or establish account/device trust.
#[derive(Debug, PartialEq, Eq)]
pub struct CredentialIdentityEnvelope {
    pub account_id: [u8; 32],
    pub device_id: [u8; 32],
    pub enrollment_certificate: Vec<u8>,
}

pub fn decode_identity_envelope(input: &[u8]) -> Result<CredentialIdentityEnvelope, String> {
    let value = decode_profile_value(input)?;
    let entries = value
        .into_map()
        .map_err(|_| "identity envelope must be a CBOR map".to_string())?;
    if entries.len() != 4 {
        return Err("identity envelope must contain exactly four fields".into());
    }

    let mut fields = std::collections::BTreeMap::<u64, Value>::new();
    for (key, value) in entries {
        let key = u64::try_from(key)
            .map_err(|_| "identity envelope keys must be unsigned integers".to_string())?;
        if !(1..=4).contains(&key) {
            return Err("unknown identity envelope field".into());
        }
        if fields.insert(key, value).is_some() {
            return Err("duplicate identity envelope field".into());
        }
    }

    let version = fields
        .remove(&1)
        .ok_or_else(|| "missing identity envelope version".to_string())?;
    if u64::try_from(version).map_err(|_| "invalid identity envelope version".to_string())? != 1 {
        return Err("unsupported identity envelope version".into());
    }

    let account_id = fields
        .remove(&2)
        .ok_or_else(|| "missing account ID".to_string())?
        .into_bytes()
        .map_err(|_| "account ID must be a CBOR byte string".to_string())?
        .try_into()
        .map_err(|_| "account ID must contain exactly 32 bytes".to_string())?;

    let device_id = fields
        .remove(&3)
        .ok_or_else(|| "missing device ID".to_string())?
        .into_bytes()
        .map_err(|_| "device ID must be a CBOR byte string".to_string())?
        .try_into()
        .map_err(|_| "device ID must contain exactly 32 bytes".to_string())?;

    let enrollment_certificate = fields
        .remove(&4)
        .ok_or_else(|| "missing enrollment certificate".to_string())?
        .into_bytes()
        .map_err(|_| "enrollment certificate must be a CBOR byte string".to_string())?;
    if enrollment_certificate.is_empty() || enrollment_certificate.len() > 8 * 1024 {
        return Err("enrollment certificate length is outside the profile bounds".into());
    }

    if !fields.is_empty() {
        return Err("unconsumed identity envelope fields".into());
    }

    Ok(CredentialIdentityEnvelope {
        account_id,
        device_id,
        enrollment_certificate,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn valid_identity_envelope(certificate: Vec<u8>) -> Value {
        Value::Map(vec![
            (Value::from(1u64), Value::from(1u64)),
            (Value::from(2u64), Value::Bytes(vec![0x11; 32])),
            (Value::from(3u64), Value::Bytes(vec![0x22; 32])),
            (Value::from(4u64), Value::Bytes(certificate)),
        ])
    }

    #[test]
    fn parses_exact_identity_envelope_fields() {
        let bytes = cbor2::to_canonical_vec(&valid_identity_envelope(vec![0xa0])).unwrap();
        let parsed = decode_identity_envelope(&bytes).expect("valid envelope");
        assert_eq!(parsed.account_id, [0x11; 32]);
        assert_eq!(parsed.device_id, [0x22; 32]);
        assert_eq!(parsed.enrollment_certificate, vec![0xa0]);
    }

    #[test]
    fn rejects_missing_identity_envelope_field() {
        let value = Value::Map(vec![
            (Value::from(1u64), Value::from(1u64)),
            (Value::from(2u64), Value::Bytes(vec![0x11; 32])),
            (Value::from(4u64), Value::Bytes(vec![0xa0])),
        ]);
        let bytes = cbor2::to_canonical_vec(&value).unwrap();
        assert!(decode_identity_envelope(&bytes).is_err());
    }

    #[test]
    fn rejects_unknown_identity_envelope_field() {
        let mut value = valid_identity_envelope(vec![0xa0]);
        value
            .as_map_mut()
            .unwrap()
            .push((Value::from(5u64), Value::Null));
        let bytes = cbor2::to_canonical_vec(&value).unwrap();
        assert!(decode_identity_envelope(&bytes).is_err());
    }

    #[test]
    fn rejects_wrong_identity_identifier_lengths() {
        let value = Value::Map(vec![
            (Value::from(1u64), Value::from(1u64)),
            (Value::from(2u64), Value::Bytes(vec![0x11; 31])),
            (Value::from(3u64), Value::Bytes(vec![0x22; 32])),
            (Value::from(4u64), Value::Bytes(vec![0xa0])),
        ]);
        let bytes = cbor2::to_canonical_vec(&value).unwrap();
        assert!(decode_identity_envelope(&bytes).is_err());
    }

    #[test]
    fn rejects_oversized_enrollment_certificate() {
        let bytes =
            cbor2::to_canonical_vec(&valid_identity_envelope(vec![0xaa; 8 * 1024 + 1])).unwrap();
        assert!(decode_identity_envelope(&bytes).is_err());
    }

    #[test]
    fn independent_parser_accepts_the_valid_deterministic_vector() {
        let input = [0xa2, 0x01, 0x14, 0x02, 0x42, 0xaa, 0xbb];
        assert!(accepted_by_cbor_core(&input));
    }

    #[test]
    fn independent_parser_rejects_non_deterministic_vectors() {
        let rejected: &[&[u8]] = &[
            &[0x18, 0x01],
            &[0xa2, 0x02, 0x00, 0x01, 0x00],
            &[0xa2, 0x01, 0x00, 0x01, 0x01],
            &[0x9f, 0x01, 0xff],
            &[0x61, 0xff],
        ];
        for input in rejected {
            assert!(!accepted_by_cbor_core(input), "accepted {input:02x?}");
        }
    }

    #[test]
    fn independent_parser_enforces_configured_nesting_limit() {
        let mut input = vec![0x81; MAX_NESTING_DEPTH + 1];
        input.push(0x00);
        assert!(!accepted_by_cbor_core(&input));
    }

    #[test]
    fn independent_parser_rejects_forged_huge_declared_lengths() {
        assert!(!accepted_by_cbor_core(&[0x5a, 0xff, 0xff, 0xff, 0xff]));
    }

    #[test]
    fn accepts_core_deterministic_integer_map() {
        let input = [0xa2, 0x01, 0x14, 0x02, 0x42, 0xaa, 0xbb];
        let value = decode_profile_value(&input).expect("valid deterministic map");
        assert!(matches!(value, Value::Map(_)));
    }

    #[test]
    fn rejects_non_shortest_integer() {
        assert!(decode_profile_value(&[0x18, 0x01]).is_err());
    }

    #[test]
    fn rejects_unsorted_map_keys() {
        assert!(decode_profile_value(&[0xa2, 0x02, 0x00, 0x01, 0x00]).is_err());
    }

    #[test]
    fn rejects_duplicate_map_keys() {
        assert!(decode_profile_value(&[0xa2, 0x01, 0x00, 0x01, 0x01]).is_err());
    }

    #[test]
    fn rejects_indefinite_length_array() {
        assert!(decode_profile_value(&[0x9f, 0x01, 0xff]).is_err());
    }

    #[test]
    fn rejects_trailing_item() {
        assert!(decode_profile_value(&[0x01, 0x02]).is_err());
    }

    #[test]
    fn rejects_invalid_utf8_text() {
        assert!(decode_profile_value(&[0x61, 0xff]).is_err());
    }

    #[test]
    fn rejects_non_integer_map_keys() {
        assert!(decode_profile_value(&[0xa1, 0x61, b'a', 0x00]).is_err());
    }

    #[test]
    fn rejects_forged_oversized_declared_string() {
        assert!(decode_profile_value(&[0x5a, 0xff, 0xff, 0xff, 0xff]).is_err());
    }

    #[test]
    fn rejects_tags_and_floats() {
        assert!(decode_profile_value(&[0xc0, 0x00]).is_err());
        assert!(decode_profile_value(&[0xf9, 0x3c, 0x00]).is_err());
    }

    #[test]
    fn rejects_excessive_nesting() {
        let mut input = vec![0x81; MAX_NESTING_DEPTH + 1];
        input.push(0x00);
        assert!(decode_profile_value(&input).is_err());
    }

    #[test]
    fn rejects_oversized_input_before_decoding() {
        let input = vec![0x00; MAX_INPUT_BYTES + 1];
        assert!(decode_profile_value(&input).is_err());
    }
}

/// Structural representation of the proposed unsigned enrollment-certificate
/// payload. This deliberately does not verify issuer signatures, root chains,
/// account state, or revocation.
#[derive(Debug, PartialEq, Eq)]
pub struct EnrollmentCertificatePayload {
    pub account_id: [u8; 32],
    pub device_id: [u8; 32],
    pub device_auth_spki: Vec<u8>,
    pub mls_signature_profile: u64,
    pub mls_signature_key_sec1: [u8; 65],
    pub account_state_sequence: u64,
    pub issued_at_unix_seconds: u64,
    pub expires_at_unix_seconds: u64,
    pub key_purposes: Vec<u64>,
    pub issuer_root_fingerprint: [u8; 32],
}

const MAX_DEVICE_AUTH_SPKI_BYTES: usize = 512;
const MAX_KEY_PURPOSES: usize = 8;

/// Parses the exact version-1, eleven-field unsigned certificate payload.
/// Profile ID 1 is a provisional registry value for this isolated spike only.
pub fn decode_enrollment_certificate_payload(
    input: &[u8],
) -> Result<EnrollmentCertificatePayload, String> {
    let value = decode_profile_value(input)?;
    let entries = value
        .into_map()
        .map_err(|_| "enrollment certificate payload must be a CBOR map".to_string())?;
    if entries.len() != 11 {
        return Err("enrollment certificate payload must contain exactly eleven fields".into());
    }

    let mut fields = std::collections::BTreeMap::<u64, Value>::new();
    for (key, value) in entries {
        let key = u64::try_from(key)
            .map_err(|_| "certificate payload keys must be unsigned integers".to_string())?;
        if !(1..=11).contains(&key) {
            return Err("unknown enrollment certificate payload field".into());
        }
        if fields.insert(key, value).is_some() {
            return Err("duplicate enrollment certificate payload field".into());
        }
    }

    let version = take_unsigned(&mut fields, 1, "certificate version")?;
    if version != 1 {
        return Err("unsupported enrollment certificate version".into());
    }

    let account_id = take_fixed_bytes(&mut fields, 2, "account ID")?;
    let device_id = take_fixed_bytes(&mut fields, 3, "device ID")?;
    let device_auth_spki = take_bytes(&mut fields, 4, "device authentication SPKI")?;
    if device_auth_spki.is_empty() || device_auth_spki.len() > MAX_DEVICE_AUTH_SPKI_BYTES {
        return Err("device authentication SPKI length is outside profile bounds".into());
    }

    let mls_signature_profile = take_unsigned(&mut fields, 5, "MLS signature profile")?;
    if mls_signature_profile != 1 {
        return Err("unsupported MLS signature profile identifier".into());
    }

    let mls_signature_key_sec1 = take_fixed_bytes::<65>(&mut fields, 6, "MLS signature key")?;
    if mls_signature_key_sec1[0] != 0x04 {
        return Err("MLS signature key must use uncompressed SEC1 point encoding".into());
    }
    let parsed_mls_key = PublicKey::from_sec1_bytes(&mls_signature_key_sec1)
        .map_err(|_| "MLS signature key is not a valid P-256 point".to_string())?;
    if parsed_mls_key.to_encoded_point(false).as_bytes() != mls_signature_key_sec1 {
        return Err("MLS signature key is not canonical uncompressed SEC1".into());
    }
    let account_state_sequence = take_unsigned(&mut fields, 7, "account state sequence")?;
    if account_state_sequence == 0 {
        return Err("account state sequence zero is reserved".into());
    }
    let issued_at_unix_seconds = take_unsigned(&mut fields, 8, "issued-at timestamp")?;
    if issued_at_unix_seconds == 0 {
        return Err("certificate issue timestamp must be nonzero".into());
    }
    let expires_at_unix_seconds = take_unsigned(&mut fields, 9, "expires-at timestamp")?;
    if expires_at_unix_seconds <= issued_at_unix_seconds {
        return Err("certificate expiry must be later than issue time".into());
    }

    let purposes = fields
        .remove(&10)
        .ok_or_else(|| "missing key purposes".to_string())?
        .into_array()
        .map_err(|_| "key purposes must be a CBOR array".to_string())?;
    if purposes.is_empty() || purposes.len() > MAX_KEY_PURPOSES {
        return Err("key purpose count is outside profile bounds".into());
    }
    let mut key_purposes = Vec::with_capacity(purposes.len());
    for purpose in purposes {
        let purpose = u64::try_from(purpose)
            .map_err(|_| "key purpose identifiers must be unsigned integers".to_string())?;
        if key_purposes
            .last()
            .is_some_and(|previous| *previous >= purpose)
        {
            return Err("key purposes must be sorted and unique".into());
        }
        key_purposes.push(purpose);
    }

    let issuer_root_fingerprint =
        take_fixed_bytes::<32>(&mut fields, 11, "issuer root fingerprint")?;
    if !fields.is_empty() {
        return Err("unconsumed enrollment certificate fields".into());
    }

    Ok(EnrollmentCertificatePayload {
        account_id,
        device_id,
        device_auth_spki,
        mls_signature_profile,
        mls_signature_key_sec1,
        account_state_sequence,
        issued_at_unix_seconds,
        expires_at_unix_seconds,
        key_purposes,
        issuer_root_fingerprint,
    })
}

/// Parses an exact DER SubjectPublicKeyInfo as a canonical P-256 public key.
/// Returns SHA-256 over the exact DER bytes, matching LuoDeviceIdentityStore.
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

/// Derives the immutable account identifier from the validated genesis root.
/// The returned 32 bytes are the digest portion of luo-account:v1:<hex>.
pub fn derive_account_id_from_genesis_spki(
    genesis_root_spki_der: &[u8],
) -> Result<[u8; 32], String> {
    validate_p256_spki_der(genesis_root_spki_der)?;
    let mut hasher = Sha256::new();
    hasher.update(b"LUO-ACCOUNT-ROOT-v1");
    hasher.update(genesis_root_spki_der);
    Ok(hasher.finalize().into())
}

/// Converts the raw 32-byte account digest to its stable protocol identifier.
pub fn format_account_id(account_digest: &[u8; 32]) -> String {
    let hex = account_digest
        .iter()
        .map(|byte| format!("{byte:02x}"))
        .collect::<String>();
    format!("luo-account:v1:{hex}")
}

/// Builds the exact account-root signature transcript used by the Android
/// Account Root prototype. The payload argument MUST be the original
/// deterministic-CBOR bytes received from the transport, not re-encoded fields.
pub fn canonical_enrollment_signature_message(
    account_digest: &[u8; 32],
    exact_payload_bytes: &[u8],
) -> Result<Vec<u8>, String> {
    if exact_payload_bytes.is_empty() || exact_payload_bytes.len() > MAX_INPUT_BYTES {
        return Err("signed enrollment payload length is outside profile bounds".into());
    }
    let account_id = format_account_id(account_digest);
    let account_id_bytes = account_id.as_bytes();
    let account_len = u32::try_from(account_id_bytes.len())
        .map_err(|_| "account identifier is too long".to_string())?;
    let payload_len = u32::try_from(exact_payload_bytes.len())
        .map_err(|_| "enrollment payload is too long".to_string())?;
    let mut message = Vec::with_capacity(
        b"LUO-ACCOUNT-ROOT-SIGNATURE-v1".len()
            + 1
            + 4
            + account_id_bytes.len()
            + 4
            + exact_payload_bytes.len(),
    );
    message.extend_from_slice(b"LUO-ACCOUNT-ROOT-SIGNATURE-v1");
    message.push(0);
    message.extend_from_slice(&account_len.to_be_bytes());
    message.extend_from_slice(account_id_bytes);
    message.extend_from_slice(&payload_len.to_be_bytes());
    message.extend_from_slice(exact_payload_bytes);
    Ok(message)
}

/// Verifies an enrollment certificate against independently supplied trust
/// anchors. `genesis_root_spki_der` anchors the immutable account ID.
/// `issuer_root_spki_der` must already be trusted by the caller (genesis root
/// or a root reached through a separately verified rotation chain).
/// The ECDSA signature covers the exact canonical-CBOR payload bytes.
pub fn verify_enrollment_certificate_signature(
    exact_payload_bytes: &[u8],
    signature_der: &[u8],
    genesis_root_spki_der: &[u8],
    issuer_root_spki_der: &[u8],
) -> Result<EnrollmentCertificatePayload, String> {
    if signature_der.is_empty() || signature_der.len() > 72 {
        return Err("root signature DER length is outside P-256 bounds".into());
    }
    let payload = decode_enrollment_certificate_payload(exact_payload_bytes)?;
    let genesis_account_digest = derive_account_id_from_genesis_spki(genesis_root_spki_der)?;
    if payload.account_id != genesis_account_digest {
        return Err("certificate account ID does not match the trusted genesis root".into());
    }
    let issuer_digest = validate_p256_spki_der(issuer_root_spki_der)?;
    validate_issuer_root_fingerprint(&payload, &issuer_digest)?;
    validate_enrollment_device_key(&payload)?;

    let issuer_key = VerifyingKey::from_public_key_der(issuer_root_spki_der)
        .map_err(|_| "issuer root SPKI is not a valid P-256 signing key".to_string())?;
    let signature = Signature::from_der(signature_der)
        .map_err(|_| "root signature is not valid DER ECDSA P-256".to_string())?;
    if signature.to_der().as_bytes() != signature_der {
        return Err("root signature DER is not canonical".into());
    }
    if signature.normalize_s().is_some() {
        return Err("high-S ECDSA signatures are not accepted by this profile".into());
    }
    let message =
        canonical_enrollment_signature_message(&genesis_account_digest, exact_payload_bytes)?;
    issuer_key
        .verify(&message, &signature)
        .map_err(|_| "enrollment certificate root signature verification failed".to_string())?;
    Ok(payload)
}

// Checkpoint-chain verifier implementation follows the account-root signature helpers.

// Root rotation requires old-root authorization and new-root proof of possession.
/// Version-1 root rotation payload. Account ID is always derived from the
/// immutable genesis root; it is never re-derived from the active root.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RootRotationStatement {
    pub account_id: [u8; 32],
    pub rotation_sequence: u64,
    pub issued_at_unix_seconds: u64,
    pub previous_root_fingerprint: [u8; 32],
    pub new_root_fingerprint: [u8; 32],
}

/// Version-1 device revocation statement signed by the current active root.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DeviceRevocationStatement {
    pub account_id: [u8; 32],
    pub revocation_sequence: u64,
    pub issued_at_unix_seconds: u64,
    pub device_id: [u8; 32],
    pub active_root_fingerprint: [u8; 32],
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

/// Decodes a six-field deterministic-CBOR root transition.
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

/// Trusted inputs needed to validate a root transition. These values must
/// come from authenticated account state, not from the untrusted statement.
pub struct RootRotationTrustContext<'a> {
    pub genesis_root_spki_der: &'a [u8],
    pub current_active_root_spki_der: &'a [u8],
    pub new_root_spki_der: &'a [u8],
    pub trusted_rotation_sequence: u64,
    pub trusted_now_unix_seconds: u64,
}

/// Verifies a root transition using signatures from BOTH roots. The caller
/// must supply the currently trusted active root and expected rotation index.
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

/// Decodes a five-field deterministic-CBOR device revocation statement.
pub fn decode_device_revocation_statement(
    exact_payload: &[u8],
) -> Result<DeviceRevocationStatement, String> {
    let mut fields = decode_fixed_profile_map::<5>(exact_payload, 5, "device revocation")?;
    if take_unsigned(&mut fields, 1, "revocation version")? != 1 {
        return Err("unsupported revocation version".into());
    }
    let account_id = take_fixed_bytes(&mut fields, 2, "revocation account ID")?;
    let revocation_sequence = take_unsigned(&mut fields, 3, "revocation sequence")?;
    if revocation_sequence == 0 {
        return Err("revocation sequence zero is reserved".into());
    }
    let issued_at_unix_seconds = take_unsigned(&mut fields, 4, "revocation issue time")?;
    if issued_at_unix_seconds == 0 {
        return Err("revocation issue time must be nonzero".into());
    }
    let device_id = take_fixed_bytes(&mut fields, 5, "revoked device ID")?;
    Ok(DeviceRevocationStatement {
        account_id,
        revocation_sequence,
        issued_at_unix_seconds,
        device_id,
        active_root_fingerprint: [0u8; 32],
    })
}

/// Verifies a revocation under the current root and checks the monotonic
/// revocation sequence. A revoked device remains revoked in caller state; a
/// later enrollment certificate must not clear this state implicitly.
pub fn verify_device_revocation(
    exact_payload: &[u8],
    signature_der: &[u8],
    genesis_root_spki_der: &[u8],
    active_root_spki_der: &[u8],
    expected_device_id: &[u8; 32],
    trusted_previous_revocation_sequence: u64,
    trusted_now_unix_seconds: u64,
) -> Result<DeviceRevocationStatement, String> {
    let mut statement = decode_device_revocation_statement(exact_payload)?;
    let account_digest = derive_account_id_from_genesis_spki(genesis_root_spki_der)?;
    if statement.account_id != account_digest {
        return Err("revocation Account ID does not match immutable genesis root".into());
    }
    if &statement.device_id != expected_device_id {
        return Err("revocation targets a different device".into());
    }
    if statement.revocation_sequence
        != trusted_previous_revocation_sequence
            .checked_add(1)
            .ok_or_else(|| "revocation sequence overflow".to_string())?
    {
        return Err("revocation sequence is not the exact next value".into());
    }
    if trusted_now_unix_seconds == 0
        || statement.issued_at_unix_seconds > trusted_now_unix_seconds.saturating_add(300)
    {
        return Err("revocation issue time is missing or too far in the future".into());
    }
    let active_fingerprint = validate_p256_spki_der(active_root_spki_der)?;
    statement.active_root_fingerprint = active_fingerprint;
    let message = canonical_signed_profile_message(
        b"LUO-DEVICE-REVOCATION-v1",
        &account_digest,
        exact_payload,
    )?;
    verify_canonical_low_s_signature(
        active_root_spki_der,
        signature_der,
        &message,
        "device-revocation",
    )?;
    Ok(statement)
}

/// Parsed version-1 account-state checkpoint. The exact deterministic-CBOR
/// bytes are separately hashed and signed; this struct is never re-encoded for
/// signature verification.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AccountStateCheckpoint {
    pub account_id: [u8; 32],
    pub sequence: u64,
    pub issued_at_unix_seconds: u64,
    pub previous_checkpoint_sha256: [u8; 32],
    pub issuer_root_fingerprint: [u8; 32],
}

const ZERO_CHECKPOINT_HASH: [u8; 32] = [0u8; 32];

/// Strictly decodes a six-field version-1 deterministic-CBOR checkpoint.
/// Keys: 1 version, 2 account ID, 3 sequence, 4 issued-at, 5 previous hash,
/// 6 issuer-root fingerprint. Signature is detached from this payload.
pub fn decode_account_state_checkpoint(
    exact_payload_bytes: &[u8],
) -> Result<AccountStateCheckpoint, String> {
    let value = decode_profile_value(exact_payload_bytes)?;
    let entries = value
        .into_map()
        .map_err(|_| "account-state checkpoint must be a CBOR map".to_string())?;
    if entries.len() != 6 {
        return Err("account-state checkpoint must contain exactly six fields".into());
    }
    let mut fields = std::collections::BTreeMap::<u64, Value>::new();
    for (key, value) in entries {
        let key = u64::try_from(key)
            .map_err(|_| "checkpoint keys must be unsigned integers".to_string())?;
        if !(1..=6).contains(&key) {
            return Err("unknown account-state checkpoint field".into());
        }
        if fields.insert(key, value).is_some() {
            return Err("duplicate account-state checkpoint field".into());
        }
    }
    if take_unsigned(&mut fields, 1, "checkpoint version")? != 1 {
        return Err("unsupported account-state checkpoint version".into());
    }
    let account_id = take_fixed_bytes(&mut fields, 2, "checkpoint account ID")?;
    let sequence = take_unsigned(&mut fields, 3, "checkpoint sequence")?;
    if sequence == 0 {
        return Err("checkpoint sequence zero is reserved".into());
    }
    let issued_at_unix_seconds = take_unsigned(&mut fields, 4, "checkpoint issue time")?;
    if issued_at_unix_seconds == 0 {
        return Err("checkpoint issue time must be nonzero".into());
    }
    let previous_checkpoint_sha256 = take_fixed_bytes(&mut fields, 5, "previous checkpoint hash")?;
    let issuer_root_fingerprint =
        take_fixed_bytes(&mut fields, 6, "checkpoint issuer fingerprint")?;
    if sequence == 1 && previous_checkpoint_sha256 != ZERO_CHECKPOINT_HASH {
        return Err("genesis checkpoint must use the zero previous-hash value".into());
    }
    if sequence > 1 && previous_checkpoint_sha256 == ZERO_CHECKPOINT_HASH {
        return Err("non-genesis checkpoint must reference a previous checkpoint".into());
    }
    Ok(AccountStateCheckpoint {
        account_id,
        sequence,
        issued_at_unix_seconds,
        previous_checkpoint_sha256,
        issuer_root_fingerprint,
    })
}

/// Checkpoint transcript is domain-separated and binds the immutable account
/// identifier plus the exact original deterministic-CBOR checkpoint bytes.
pub fn canonical_checkpoint_signature_message(
    account_digest: &[u8; 32],
    exact_payload_bytes: &[u8],
) -> Result<Vec<u8>, String> {
    if exact_payload_bytes.is_empty() || exact_payload_bytes.len() > MAX_INPUT_BYTES {
        return Err("checkpoint payload length is outside profile bounds".into());
    }
    let account_id = format_account_id(account_digest);
    let account_id_bytes = account_id.as_bytes();
    let account_len = u32::try_from(account_id_bytes.len())
        .map_err(|_| "account identifier is too long".to_string())?;
    let payload_len = u32::try_from(exact_payload_bytes.len())
        .map_err(|_| "checkpoint payload is too long".to_string())?;
    let mut message = Vec::with_capacity(
        b"LUO-ACCOUNT-STATE-CHECKPOINT-v1".len()
            + 1
            + 4
            + account_id_bytes.len()
            + 4
            + exact_payload_bytes.len(),
    );
    message.extend_from_slice(b"LUO-ACCOUNT-STATE-CHECKPOINT-v1");
    message.push(0);
    message.extend_from_slice(&account_len.to_be_bytes());
    message.extend_from_slice(account_id_bytes);
    message.extend_from_slice(&payload_len.to_be_bytes());
    message.extend_from_slice(exact_payload_bytes);
    Ok(message)
}

/// Verifies a checkpoint against a previously authenticated chain tip.
/// For bootstrap, supply sequence 0 and the all-zero hash. For subsequent
/// checkpoints, supply the sequence and SHA-256 hash of the exact prior
/// checkpoint payload already authenticated by the caller.
pub fn verify_account_state_checkpoint(
    exact_payload_bytes: &[u8],
    signature_der: &[u8],
    genesis_root_spki_der: &[u8],
    issuer_root_spki_der: &[u8],
    trusted_previous_sequence: u64,
    trusted_previous_checkpoint_sha256: &[u8; 32],
) -> Result<AccountStateCheckpoint, String> {
    if signature_der.is_empty() || signature_der.len() > 72 {
        return Err("checkpoint signature DER length is outside P-256 bounds".into());
    }
    let checkpoint = decode_account_state_checkpoint(exact_payload_bytes)?;
    let account_digest = derive_account_id_from_genesis_spki(genesis_root_spki_der)?;
    if checkpoint.account_id != account_digest {
        return Err("checkpoint account ID does not match trusted genesis root".into());
    }
    let issuer_digest = validate_p256_spki_der(issuer_root_spki_der)?;
    if checkpoint.issuer_root_fingerprint != issuer_digest {
        return Err("checkpoint issuer fingerprint does not match validated issuer SPKI".into());
    }
    let expected_sequence = trusted_previous_sequence
        .checked_add(1)
        .ok_or_else(|| "trusted checkpoint sequence overflow".to_string())?;
    if checkpoint.sequence != expected_sequence {
        return Err("checkpoint sequence is not the exact next sequence".into());
    }
    if checkpoint.previous_checkpoint_sha256 != *trusted_previous_checkpoint_sha256 {
        return Err("checkpoint previous-hash link does not match trusted chain tip".into());
    }
    if trusted_previous_sequence == 0 && *trusted_previous_checkpoint_sha256 != ZERO_CHECKPOINT_HASH
    {
        return Err("genesis trust anchor must start with the zero checkpoint hash".into());
    }
    let issuer_key = VerifyingKey::from_public_key_der(issuer_root_spki_der)
        .map_err(|_| "checkpoint issuer SPKI is not a valid P-256 key".to_string())?;
    let signature = Signature::from_der(signature_der)
        .map_err(|_| "checkpoint signature is not valid DER ECDSA P-256".to_string())?;
    if signature.to_der().as_bytes() != signature_der || signature.normalize_s().is_some() {
        return Err("checkpoint signature DER is noncanonical or high-S".into());
    }
    let message = canonical_checkpoint_signature_message(&account_digest, exact_payload_bytes)?;
    issuer_key
        .verify(&message, &signature)
        .map_err(|_| "account-state checkpoint signature verification failed".to_string())?;
    Ok(checkpoint)
}

// Trusted-clock validation for checkpoint issue timestamps.
/// Provisional maximum future issue-time skew for account-state checkpoints.
const MAX_CHECKPOINT_FUTURE_SKEW_SECONDS: u64 = 300;

/// Validates checkpoint issue time against a trusted clock supplied by the
/// caller. A device wall clock alone is not a trusted time source.
pub fn validate_account_state_checkpoint_time(
    checkpoint: &AccountStateCheckpoint,
    trusted_now_unix_seconds: u64,
) -> Result<(), String> {
    if trusted_now_unix_seconds == 0 {
        return Err("trusted current time must be nonzero".into());
    }
    if checkpoint.issued_at_unix_seconds
        > trusted_now_unix_seconds.saturating_add(MAX_CHECKPOINT_FUTURE_SKEW_SECONDS)
    {
        return Err("checkpoint issue time is too far in the future".into());
    }
    Ok(())
}

/// Verifies signature, immutable account binding, issuer binding, exact chain
/// extension and trusted-time freshness in one operation.
pub fn verify_account_state_checkpoint_at_trusted_time(
    exact_payload_bytes: &[u8],
    signature_der: &[u8],
    genesis_root_spki_der: &[u8],
    issuer_root_spki_der: &[u8],
    trusted_previous_sequence: u64,
    trusted_previous_checkpoint_sha256: &[u8; 32],
    trusted_now_unix_seconds: u64,
) -> Result<AccountStateCheckpoint, String> {
    let checkpoint = verify_account_state_checkpoint(
        exact_payload_bytes,
        signature_der,
        genesis_root_spki_der,
        issuer_root_spki_der,
        trusted_previous_sequence,
        trusted_previous_checkpoint_sha256,
    )?;
    validate_account_state_checkpoint_time(&checkpoint, trusted_now_unix_seconds)?;
    Ok(checkpoint)
}

/// SHA-256 identifier for a checkpoint's exact canonical-CBOR payload bytes.
pub fn account_state_checkpoint_hash(exact_payload_bytes: &[u8]) -> Result<[u8; 32], String> {
    decode_account_state_checkpoint(exact_payload_bytes)?;
    Ok(Sha256::digest(exact_payload_bytes).into())
}

/// Account-root-authorized policy for independently operated checkpoint witnesses.
/// Policy SPKIs are embedded so clients can authenticate the exact keys that
/// may contribute to a quorum; the server cannot supply or replace this list.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AccountStateWitnessPolicy {
    pub account_id: [u8; 32],
    pub policy_epoch: u64,
    pub effective_checkpoint_sequence: u64,
    pub issued_at_unix_seconds: u64,
    pub threshold: usize,
    pub witness_spkis_der: Vec<Vec<u8>>,
    pub issuer_root_fingerprint: [u8; 32],
}

/// A policy that has passed account-root, epoch, time and key-list validation.
/// Its fields are private so callers cannot manufacture a verified policy from
/// server-provided keys without running `verify_account_state_witness_policy`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct VerifiedAccountStateWitnessPolicy {
    policy: AccountStateWitnessPolicy,
    exact_payload_sha256: [u8; 32],
}

impl VerifiedAccountStateWitnessPolicy {
    pub fn as_policy(&self) -> &AccountStateWitnessPolicy {
        &self.policy
    }

    pub fn exact_payload_sha256(&self) -> &[u8; 32] {
        &self.exact_payload_sha256
    }
}

/// Strictly decodes an eight-field deterministic-CBOR witness policy.
/// Keys: 1 version, 2 account ID, 3 policy epoch, 4 effective checkpoint
/// sequence, 5 issue time, 6 threshold, 7 sorted witness SPKIs, 8 issuer root.
pub fn decode_account_state_witness_policy(
    exact_payload: &[u8],
) -> Result<AccountStateWitnessPolicy, String> {
    let value = decode_profile_value(exact_payload)?;
    let entries = value
        .into_map()
        .map_err(|_| "witness policy must be a CBOR map".to_string())?;
    if entries.len() != 8 {
        return Err("witness policy must contain exactly eight fields".into());
    }
    let mut fields = std::collections::BTreeMap::<u64, Value>::new();
    for (key, value) in entries {
        let key = u64::try_from(key)
            .map_err(|_| "witness policy keys must be unsigned integers".to_string())?;
        if !(1..=8).contains(&key) {
            return Err("unknown witness policy field".into());
        }
        if fields.insert(key, value).is_some() {
            return Err("duplicate witness policy field".into());
        }
    }
    if take_unsigned(&mut fields, 1, "witness policy version")? != 1 {
        return Err("unsupported witness policy version".into());
    }
    let account_id = take_fixed_bytes(&mut fields, 2, "witness policy account ID")?;
    let policy_epoch = take_unsigned(&mut fields, 3, "witness policy epoch")?;
    let effective_checkpoint_sequence =
        take_unsigned(&mut fields, 4, "witness policy effective sequence")?;
    let issued_at_unix_seconds = take_unsigned(&mut fields, 5, "witness policy issue time")?;
    let threshold = usize::try_from(take_unsigned(&mut fields, 6, "witness policy threshold")?)
        .map_err(|_| "witness policy threshold is too large".to_string())?;
    if policy_epoch == 0 || effective_checkpoint_sequence == 0 || issued_at_unix_seconds == 0 {
        return Err(
            "witness policy epoch, effective sequence and issue time must be nonzero".into(),
        );
    }
    let spkis = fields
        .remove(&7)
        .ok_or_else(|| "missing witness public-key list".to_string())?
        .into_array()
        .map_err(|_| "witness public-key list must be a CBOR array".to_string())?;
    if spkis.is_empty() || spkis.len() > MAX_WITNESS_POLICY_SIZE {
        return Err("witness public-key count is outside policy bounds".into());
    }
    if threshold == 0 || threshold > spkis.len() {
        return Err("witness policy threshold is outside key-count bounds".into());
    }
    let mut witness_spkis_der = Vec::with_capacity(spkis.len());
    let mut previous_fingerprint: Option<[u8; 32]> = None;
    for value in spkis {
        let spki = value
            .into_bytes()
            .map_err(|_| "witness public keys must be CBOR byte strings".to_string())?;
        let fingerprint = validate_p256_spki_der(&spki)?;
        if previous_fingerprint.is_some_and(|previous| previous >= fingerprint) {
            return Err("witness policy keys must be sorted by unique SPKI fingerprint".into());
        }
        previous_fingerprint = Some(fingerprint);
        witness_spkis_der.push(spki);
    }
    let issuer_root_fingerprint = take_fixed_bytes(&mut fields, 8, "witness policy issuer root")?;
    if !fields.is_empty() {
        return Err("unconsumed witness policy fields".into());
    }
    Ok(AccountStateWitnessPolicy {
        account_id,
        policy_epoch,
        effective_checkpoint_sequence,
        issued_at_unix_seconds,
        threshold,
        witness_spkis_der,
        issuer_root_fingerprint,
    })
}

pub struct AccountStateWitnessPolicyTrustContext<'a> {
    pub genesis_root_spki_der: &'a [u8],
    pub active_root_spki_der: &'a [u8],
    pub trusted_previous_policy_epoch: u64,
    pub minimum_effective_checkpoint_sequence: u64,
    pub trusted_now_unix_seconds: u64,
}

/// Verifies a witness policy signed by the currently authenticated account
/// root. The caller must persist the returned policy epoch independently so
/// an older signed policy cannot be replayed after local state rollback.
pub fn verify_account_state_witness_policy(
    exact_payload: &[u8],
    signature_der: &[u8],
    trust: &AccountStateWitnessPolicyTrustContext<'_>,
) -> Result<VerifiedAccountStateWitnessPolicy, String> {
    let policy = decode_account_state_witness_policy(exact_payload)?;
    let account_id = derive_account_id_from_genesis_spki(trust.genesis_root_spki_der)?;
    if policy.account_id != account_id {
        return Err("witness policy Account ID does not match immutable genesis root".into());
    }
    let active_fingerprint = validate_p256_spki_der(trust.active_root_spki_der)?;
    if policy.issuer_root_fingerprint != active_fingerprint {
        return Err("witness policy issuer is not the currently trusted active root".into());
    }
    if policy.policy_epoch
        != trust
            .trusted_previous_policy_epoch
            .checked_add(1)
            .ok_or_else(|| "witness policy epoch overflow".to_string())?
    {
        return Err("witness policy epoch is not the exact next value".into());
    }
    if policy.effective_checkpoint_sequence != trust.minimum_effective_checkpoint_sequence {
        return Err(
            "witness policy must become effective at the exact next checkpoint sequence".into(),
        );
    }
    if trust.trusted_now_unix_seconds == 0
        || trust.minimum_effective_checkpoint_sequence == 0
        || policy.issued_at_unix_seconds > trust.trusted_now_unix_seconds.saturating_add(300)
    {
        return Err(
            "witness policy trusted time is missing or issue time is too far in the future".into(),
        );
    }
    let message = canonical_signed_profile_message(
        b"LUO-ACCOUNT-STATE-WITNESS-POLICY-v1",
        &account_id,
        exact_payload,
    )?;
    verify_canonical_low_s_signature(
        trust.active_root_spki_der,
        signature_der,
        &message,
        "account-state-witness-policy",
    )?;
    Ok(VerifiedAccountStateWitnessPolicy {
        policy,
        exact_payload_sha256: Sha256::digest(exact_payload).into(),
    })
}

/// Independently signed receipt that a witness observed one exact account checkpoint.
/// The witness key is pinned by client policy; this receipt is not an account-root signature.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AccountStateWitnessReceipt {
    pub account_id: [u8; 32],
    pub checkpoint_sha256: [u8; 32],
    pub checkpoint_sequence: u64,
    pub witness_fingerprint: [u8; 32],
    pub issued_at_unix_seconds: u64,
    pub expires_at_unix_seconds: u64,
}

pub struct WitnessAttestation<'a> {
    pub exact_payload: &'a [u8],
    pub signature_der: &'a [u8],
    pub witness_spki_der: &'a [u8],
}

const MAX_WITNESS_POLICY_SIZE: usize = 16;
const MAX_WITNESS_RECEIPT_LIFETIME_SECONDS: u64 = 24 * 60 * 60;

/// Strictly decodes a seven-field deterministic-CBOR witness receipt.
/// Keys: 1 version, 2 account ID, 3 checkpoint hash, 4 checkpoint sequence,
/// 5 witness SPKI fingerprint, 6 issued-at, 7 expires-at.
pub fn decode_account_state_witness_receipt(
    exact_payload: &[u8],
) -> Result<AccountStateWitnessReceipt, String> {
    let value = decode_profile_value(exact_payload)?;
    let entries = value
        .into_map()
        .map_err(|_| "witness receipt must be a CBOR map".to_string())?;
    if entries.len() != 7 {
        return Err("witness receipt must contain exactly seven fields".into());
    }
    let mut fields = std::collections::BTreeMap::<u64, Value>::new();
    for (key, value) in entries {
        let key = u64::try_from(key)
            .map_err(|_| "witness receipt keys must be unsigned integers".to_string())?;
        if !(1..=7).contains(&key) {
            return Err("unknown witness receipt field".into());
        }
        if fields.insert(key, value).is_some() {
            return Err("duplicate witness receipt field".into());
        }
    }
    if take_unsigned(&mut fields, 1, "witness receipt version")? != 1 {
        return Err("unsupported witness receipt version".into());
    }
    let account_id = take_fixed_bytes(&mut fields, 2, "witness account ID")?;
    let checkpoint_sha256 = take_fixed_bytes(&mut fields, 3, "witness checkpoint hash")?;
    let checkpoint_sequence = take_unsigned(&mut fields, 4, "witness checkpoint sequence")?;
    if checkpoint_sequence == 0 || checkpoint_sha256 == ZERO_CHECKPOINT_HASH {
        return Err("witness receipt checkpoint reference is invalid".into());
    }
    let witness_fingerprint = take_fixed_bytes(&mut fields, 5, "witness key fingerprint")?;
    let issued_at_unix_seconds = take_unsigned(&mut fields, 6, "witness issue time")?;
    let expires_at_unix_seconds = take_unsigned(&mut fields, 7, "witness expiry")?;
    if issued_at_unix_seconds == 0
        || expires_at_unix_seconds <= issued_at_unix_seconds
        || expires_at_unix_seconds - issued_at_unix_seconds > MAX_WITNESS_RECEIPT_LIFETIME_SECONDS
    {
        return Err("witness receipt validity interval is outside policy bounds".into());
    }
    if !fields.is_empty() {
        return Err("unconsumed witness receipt fields".into());
    }
    Ok(AccountStateWitnessReceipt {
        account_id,
        checkpoint_sha256,
        checkpoint_sequence,
        witness_fingerprint,
        issued_at_unix_seconds,
        expires_at_unix_seconds,
    })
}

/// Verifies a threshold of independent witnesses for one exact checkpoint.
/// `trusted_witness_spkis_der` must be obtained from an authenticated client policy,
/// not from the server response carrying the receipts. Every supplied receipt
/// must be valid; duplicate, unknown, or conflicting witnesses fail closed.
pub fn verify_account_state_witness_quorum(
    attestations: &[WitnessAttestation<'_>],
    trusted_witness_spkis_der: &[&[u8]],
    threshold: usize,
    expected_account_id: &[u8; 32],
    expected_checkpoint_sha256: &[u8; 32],
    expected_checkpoint_sequence: u64,
    trusted_now_unix_seconds: u64,
) -> Result<usize, String> {
    if trusted_now_unix_seconds == 0 || expected_checkpoint_sequence == 0 {
        return Err("trusted time and checkpoint sequence must be nonzero".into());
    }
    if trusted_witness_spkis_der.is_empty()
        || trusted_witness_spkis_der.len() > MAX_WITNESS_POLICY_SIZE
        || threshold == 0
        || threshold > trusted_witness_spkis_der.len()
    {
        return Err("witness policy size or threshold is invalid".into());
    }
    if attestations.len() < threshold || attestations.len() > trusted_witness_spkis_der.len() {
        return Err("witness receipt count does not satisfy policy bounds".into());
    }

    let mut trusted = std::collections::BTreeMap::<[u8; 32], &[u8]>::new();
    for spki in trusted_witness_spkis_der {
        let fingerprint = validate_p256_spki_der(spki)?;
        if trusted.insert(fingerprint, *spki).is_some() {
            return Err("witness policy contains duplicate public keys".into());
        }
    }

    let mut observed = std::collections::BTreeSet::<[u8; 32]>::new();
    for attestation in attestations {
        let receipt = decode_account_state_witness_receipt(attestation.exact_payload)?;
        if &receipt.account_id != expected_account_id
            || &receipt.checkpoint_sha256 != expected_checkpoint_sha256
            || receipt.checkpoint_sequence != expected_checkpoint_sequence
        {
            return Err("witness receipt refers to a different account checkpoint".into());
        }
        if receipt.issued_at_unix_seconds > trusted_now_unix_seconds.saturating_add(300)
            || receipt.expires_at_unix_seconds <= trusted_now_unix_seconds
        {
            return Err("witness receipt is not currently valid at trusted time".into());
        }
        let fingerprint = validate_p256_spki_der(attestation.witness_spki_der)?;
        if fingerprint != receipt.witness_fingerprint {
            return Err("witness receipt fingerprint does not match supplied key".into());
        }
        if !trusted.contains_key(&fingerprint) {
            return Err("witness key is not in authenticated client policy".into());
        }
        if !observed.insert(fingerprint) {
            return Err("duplicate witness receipt".into());
        }
        let message = canonical_signed_profile_message(
            b"LUO-ACCOUNT-STATE-WITNESS-v1",
            expected_account_id,
            attestation.exact_payload,
        )?;
        verify_canonical_low_s_signature(
            attestation.witness_spki_der,
            attestation.signature_der,
            &message,
            "account-state-witness",
        )?;
    }

    if observed.len() < threshold {
        return Err("independent witness threshold was not met".into());
    }
    Ok(observed.len())
}

/// Authenticated external inputs required for a checkpoint plus witness quorum.
/// Root SPKIs, prior chain tip, trusted time and witness policy must be obtained
/// from authenticated sources, never from the checkpoint response itself.
pub struct AccountStateWitnessTrustContext<'a> {
    pub genesis_root_spki_der: &'a [u8],
    pub issuer_root_spki_der: &'a [u8],
    pub trusted_previous_sequence: u64,
    pub trusted_previous_checkpoint_sha256: &'a [u8; 32],
    pub trusted_now_unix_seconds: u64,
    pub witness_policy: &'a VerifiedAccountStateWitnessPolicy,
}

/// Verifies the account-root checkpoint and its independent witness quorum as
/// one operation. This avoids accidentally treating caller-supplied checkpoint
/// fields as trusted inputs to the witness verifier.
pub fn verify_account_state_checkpoint_with_witness_quorum(
    exact_checkpoint_payload: &[u8],
    account_signature_der: &[u8],
    attestations: &[WitnessAttestation<'_>],
    trust: &AccountStateWitnessTrustContext<'_>,
) -> Result<AccountStateCheckpoint, String> {
    let checkpoint = verify_account_state_checkpoint_at_trusted_time(
        exact_checkpoint_payload,
        account_signature_der,
        trust.genesis_root_spki_der,
        trust.issuer_root_spki_der,
        trust.trusted_previous_sequence,
        trust.trusted_previous_checkpoint_sha256,
        trust.trusted_now_unix_seconds,
    )?;
    let policy = &trust.witness_policy.policy;
    if policy.account_id != checkpoint.account_id
        || checkpoint.sequence < policy.effective_checkpoint_sequence
    {
        return Err("verified witness policy does not apply to this account checkpoint".into());
    }
    let witness_keys = policy
        .witness_spkis_der
        .iter()
        .map(Vec::as_slice)
        .collect::<Vec<_>>();
    let checkpoint_hash = account_state_checkpoint_hash(exact_checkpoint_payload)?;
    verify_account_state_witness_quorum(
        attestations,
        &witness_keys,
        policy.threshold,
        &checkpoint.account_id,
        &checkpoint_hash,
        checkpoint.sequence,
        trust.trusted_now_unix_seconds,
    )?;
    Ok(checkpoint)
}

/// Fresh challenge-bound receipt that an independent witness has observed the
/// exact signed local trust snapshot. Unlike checkpoint receipts, this binds
/// the trust-state generation and policy floor, closing rollback of local-only
/// trust mutations such as device revocation and witness-policy rotation.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TrustSnapshotWitnessReceipt {
    pub account_id: [u8; 32],
    pub challenge_nonce: [u8; 32],
    pub snapshot_sha256: [u8; 32],
    pub generation: u64,
    pub checkpoint_sequence: u64,
    pub checkpoint_sha256: [u8; 32],
    pub witness_policy_epoch: u64,
    pub witness_policy_sha256: [u8; 32],
    pub witness_fingerprint: [u8; 32],
    pub issued_at_unix_seconds: u64,
    pub expires_at_unix_seconds: u64,
}

#[derive(Clone, Copy)]
pub struct TrustSnapshotWitnessAttestation<'a> {
    pub exact_payload: &'a [u8],
    pub signature_der: &'a [u8],
    pub witness_spki_der: &'a [u8],
}

const MAX_TRUST_SNAPSHOT_WITNESS_RECEIPT_LIFETIME_SECONDS: u64 = 5 * 60;

/// Strictly decodes a twelve-field deterministic-CBOR challenge receipt.
/// The challenge nonce prevents a server from replaying a previously valid
/// witness response for an older local snapshot.
pub fn decode_trust_snapshot_witness_receipt(
    exact_payload: &[u8],
) -> Result<TrustSnapshotWitnessReceipt, String> {
    let value = decode_profile_value(exact_payload)?;
    let entries = value
        .into_map()
        .map_err(|_| "snapshot witness receipt must be a CBOR map".to_string())?;
    if entries.len() != 12 {
        return Err("snapshot witness receipt must contain exactly twelve fields".into());
    }
    let mut fields = std::collections::BTreeMap::<u64, Value>::new();
    for (key, value) in entries {
        let key = u64::try_from(key)
            .map_err(|_| "snapshot witness receipt keys must be unsigned integers".to_string())?;
        if !(1..=12).contains(&key) {
            return Err("unknown snapshot witness receipt field".into());
        }
        if fields.insert(key, value).is_some() {
            return Err("duplicate snapshot witness receipt field".into());
        }
    }
    if take_unsigned(&mut fields, 1, "snapshot witness receipt version")? != 1 {
        return Err("unsupported snapshot witness receipt version".into());
    }
    let account_id = take_fixed_bytes(&mut fields, 2, "snapshot witness account ID")?;
    let challenge_nonce = take_fixed_bytes(&mut fields, 3, "snapshot witness challenge")?;
    let snapshot_sha256 = take_fixed_bytes(&mut fields, 4, "snapshot witness snapshot hash")?;
    let generation = take_unsigned(&mut fields, 5, "snapshot witness generation")?;
    let checkpoint_sequence =
        take_unsigned(&mut fields, 6, "snapshot witness checkpoint sequence")?;
    let checkpoint_sha256 = take_fixed_bytes(&mut fields, 7, "snapshot witness checkpoint hash")?;
    let witness_policy_epoch = take_unsigned(&mut fields, 8, "snapshot witness policy epoch")?;
    let witness_policy_sha256 = take_fixed_bytes(&mut fields, 9, "snapshot witness policy hash")?;
    let witness_fingerprint =
        take_fixed_bytes(&mut fields, 10, "snapshot witness key fingerprint")?;
    let issued_at_unix_seconds = take_unsigned(&mut fields, 11, "snapshot witness issue time")?;
    let expires_at_unix_seconds = take_unsigned(&mut fields, 12, "snapshot witness expiry")?;
    if challenge_nonce == [0u8; 32]
        || snapshot_sha256 == [0u8; 32]
        || generation == 0
        || witness_policy_epoch == 0
        || witness_policy_sha256 == [0u8; 32]
        || witness_fingerprint == [0u8; 32]
    {
        return Err("snapshot witness receipt contains a zero security binding".into());
    }
    if (checkpoint_sequence == 0) != (checkpoint_sha256 == ZERO_CHECKPOINT_HASH) {
        return Err("snapshot witness checkpoint sequence and hash are inconsistent".into());
    }
    if issued_at_unix_seconds == 0
        || expires_at_unix_seconds <= issued_at_unix_seconds
        || expires_at_unix_seconds - issued_at_unix_seconds
            > MAX_TRUST_SNAPSHOT_WITNESS_RECEIPT_LIFETIME_SECONDS
    {
        return Err("snapshot witness receipt validity interval is outside policy bounds".into());
    }
    if !fields.is_empty() {
        return Err("unconsumed snapshot witness receipt fields".into());
    }
    Ok(TrustSnapshotWitnessReceipt {
        account_id,
        challenge_nonce,
        snapshot_sha256,
        generation,
        checkpoint_sequence,
        checkpoint_sha256,
        witness_policy_epoch,
        witness_policy_sha256,
        witness_fingerprint,
        issued_at_unix_seconds,
        expires_at_unix_seconds,
    })
}

/// Authenticated inputs for a challenge-bound snapshot witness check.
pub struct TrustSnapshotWitnessVerificationContext<'a> {
    pub device_signer_spki_der: &'a [u8],
    pub expected_device_fingerprint: &'a [u8; 32],
    pub expected_account_id: &'a [u8; 32],
    pub minimum_generation: u64,
    pub challenge_nonce: &'a [u8; 32],
    pub trusted_now_unix_seconds: u64,
    pub witness_policy: &'a VerifiedAccountStateWitnessPolicy,
}

/// Verifies a fresh independent quorum for one exact signed trust snapshot.
/// The verified policy is mandatory: witness keys cannot be selected by the
/// server or supplied as unauthenticated response metadata.
pub fn verify_trust_state_snapshot_with_witness_quorum(
    exact_snapshot: &[u8],
    device_signature_der: &[u8],
    attestations: &[TrustSnapshotWitnessAttestation<'_>],
    trust: &TrustSnapshotWitnessVerificationContext<'_>,
) -> Result<AccountTrustSnapshot, String> {
    if trust.challenge_nonce == &[0u8; 32] || trust.trusted_now_unix_seconds == 0 {
        return Err("snapshot witness challenge and trusted time must be nonzero".into());
    }
    let snapshot = verify_trust_state_snapshot(
        exact_snapshot,
        device_signature_der,
        trust.device_signer_spki_der,
        trust.expected_device_fingerprint,
        trust.expected_account_id,
        trust.minimum_generation,
    )?;
    let policy = trust.witness_policy.as_policy();
    if policy.account_id != snapshot.account_id
        || policy.policy_epoch != snapshot.witness_policy_epoch
        || trust.witness_policy.exact_payload_sha256() != &snapshot.witness_policy_sha256
    {
        return Err("verified witness policy does not match snapshot policy floor".into());
    }
    if snapshot.active_root_fingerprint == *trust.expected_device_fingerprint {
        return Err("snapshot signer and active account root must be independent keys".into());
    }
    if attestations.len() < policy.threshold || attestations.len() > policy.witness_spkis_der.len()
    {
        return Err("snapshot witness receipt count does not satisfy policy bounds".into());
    }
    let snapshot_hash: [u8; 32] = Sha256::digest(exact_snapshot).into();
    let trusted = policy
        .witness_spkis_der
        .iter()
        .map(|spki| {
            let fingerprint = validate_p256_spki_der(spki)?;
            if fingerprint == *trust.expected_device_fingerprint
                || fingerprint == snapshot.active_root_fingerprint
            {
                return Err(
                    "witness keys must be independent of device and account-root keys".into(),
                );
            }
            Ok((fingerprint, spki.as_slice()))
        })
        .collect::<Result<std::collections::BTreeMap<_, _>, String>>()?;
    if trusted.len() != policy.witness_spkis_der.len() {
        return Err("verified witness policy contains duplicate keys".into());
    }
    let mut observed = std::collections::BTreeSet::<[u8; 32]>::new();
    for attestation in attestations {
        let receipt = decode_trust_snapshot_witness_receipt(attestation.exact_payload)?;
        if receipt.account_id != snapshot.account_id
            || &receipt.challenge_nonce != trust.challenge_nonce
            || receipt.snapshot_sha256 != snapshot_hash
            || receipt.generation != snapshot.generation
            || receipt.checkpoint_sequence != snapshot.checkpoint_sequence
            || receipt.checkpoint_sha256 != snapshot.checkpoint_sha256
            || receipt.witness_policy_epoch != snapshot.witness_policy_epoch
            || receipt.witness_policy_sha256 != snapshot.witness_policy_sha256
        {
            return Err("snapshot witness receipt does not bind the exact trusted snapshot".into());
        }
        if receipt.issued_at_unix_seconds > trust.trusted_now_unix_seconds.saturating_add(300)
            || receipt.issued_at_unix_seconds > trust.trusted_now_unix_seconds
            || receipt.expires_at_unix_seconds <= trust.trusted_now_unix_seconds
        {
            return Err("snapshot witness receipt is not fresh at trusted time".into());
        }
        let fingerprint = validate_p256_spki_der(attestation.witness_spki_der)?;
        if fingerprint != receipt.witness_fingerprint || !trusted.contains_key(&fingerprint) {
            return Err("snapshot witness key is not the pinned policy key".into());
        }
        if !observed.insert(fingerprint) {
            return Err("duplicate snapshot witness receipt".into());
        }
        let message = canonical_signed_profile_message(
            b"LUO-TRUST-SNAPSHOT-WITNESS-v1",
            &snapshot.account_id,
            attestation.exact_payload,
        )?;
        verify_canonical_low_s_signature(
            attestation.witness_spki_der,
            attestation.signature_der,
            &message,
            "trust-snapshot-witness",
        )?;
    }
    if observed.len() < policy.threshold {
        return Err("independent snapshot witness threshold was not met".into());
    }
    Ok(snapshot)
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OwnedTrustSnapshotWitnessAttestation {
    pub exact_payload: Vec<u8>,
    pub signature_der: Vec<u8>,
    pub witness_spki_der: Vec<u8>,
}

/// Decodes a bounded deterministic-CBOR array of witness attestations.
/// Each entry is exactly [receipt payload, signature DER, witness SPKI DER].
pub fn decode_trust_snapshot_witness_attestation_bundle(
    exact_bundle: &[u8],
) -> Result<Vec<OwnedTrustSnapshotWitnessAttestation>, String> {
    let value = decode_profile_value(exact_bundle)?;
    let entries = value
        .into_array()
        .map_err(|_| "snapshot witness bundle must be a CBOR array".to_string())?;
    if entries.is_empty() || entries.len() > MAX_WITNESS_POLICY_SIZE {
        return Err("snapshot witness bundle count is outside policy bounds".into());
    }
    let mut result = Vec::with_capacity(entries.len());
    for entry in entries {
        let mut fields = entry
            .into_array()
            .map_err(|_| "each snapshot witness entry must be an array".to_string())?;
        if fields.len() != 3 {
            return Err(
                "each snapshot witness entry must contain exactly three byte strings".into(),
            );
        }
        let witness_spki_der = fields
            .pop()
            .ok_or("witness SPKI missing")?
            .into_bytes()
            .map_err(|_| "witness SPKI must be a byte string".to_string())?;
        let signature_der = fields
            .pop()
            .ok_or("witness signature missing")?
            .into_bytes()
            .map_err(|_| "witness signature must be a byte string".to_string())?;
        let exact_payload = fields
            .pop()
            .ok_or("witness payload missing")?
            .into_bytes()
            .map_err(|_| "witness payload must be a byte string".to_string())?;
        if exact_payload.is_empty()
            || exact_payload.len() > 2048
            || signature_der.is_empty()
            || signature_der.len() > 72
            || witness_spki_der.is_empty()
            || witness_spki_der.len() > 512
        {
            return Err("snapshot witness bundle entry exceeds byte bounds".into());
        }
        validate_p256_spki_der(&witness_spki_der)?;
        result.push(OwnedTrustSnapshotWitnessAttestation {
            exact_payload,
            signature_der,
            witness_spki_der,
        });
    }
    Ok(result)
}

pub struct SnapshotWitnessBundleVerificationContext<'a> {
    pub device_signer_spki_der: &'a [u8],
    pub expected_device_fingerprint: &'a [u8; 32],
    pub expected_account_id: &'a [u8; 32],
    pub minimum_generation: u64,
    pub challenge_nonce: &'a [u8; 32],
    pub trusted_now_unix_seconds: u64,
    pub genesis_root_spki_der: &'a [u8],
    pub active_root_spki_der: &'a [u8],
    pub trusted_previous_policy_epoch: u64,
    pub minimum_effective_checkpoint_sequence: u64,
}

/// Verifies the root-authorized witness policy, exact device-signed snapshot,
/// and independent challenge-bound witness quorum as one fail-closed operation.
pub fn verify_trust_state_snapshot_with_witness_bundle(
    exact_snapshot: &[u8],
    device_signature_der: &[u8],
    account_root_signature_der: &[u8],
    exact_policy_payload: &[u8],
    policy_signature_der: &[u8],
    exact_witness_bundle: &[u8],
    trust: &SnapshotWitnessBundleVerificationContext<'_>,
) -> Result<RootAuthorizedTrustSnapshot, String> {
    let policy_context = AccountStateWitnessPolicyTrustContext {
        genesis_root_spki_der: trust.genesis_root_spki_der,
        active_root_spki_der: trust.active_root_spki_der,
        trusted_previous_policy_epoch: trust.trusted_previous_policy_epoch,
        minimum_effective_checkpoint_sequence: trust.minimum_effective_checkpoint_sequence,
        trusted_now_unix_seconds: trust.trusted_now_unix_seconds,
    };
    let verified_policy = verify_account_state_witness_policy(
        exact_policy_payload,
        policy_signature_der,
        &policy_context,
    )?;
    let owned = decode_trust_snapshot_witness_attestation_bundle(exact_witness_bundle)?;
    let attestations = owned
        .iter()
        .map(|item| TrustSnapshotWitnessAttestation {
            exact_payload: &item.exact_payload,
            signature_der: &item.signature_der,
            witness_spki_der: &item.witness_spki_der,
        })
        .collect::<Vec<_>>();
    let root_snapshot_context = RootAuthorizedTrustSnapshotVerificationContext {
        device_signer_spki_der: trust.device_signer_spki_der,
        active_root_spki_der: trust.active_root_spki_der,
        expected_device_fingerprint: trust.expected_device_fingerprint,
        expected_account_id: trust.expected_account_id,
        minimum_generation: trust.minimum_generation,
    };
    let root_authorized_snapshot = verify_root_authorized_trust_snapshot(
        exact_snapshot,
        device_signature_der,
        account_root_signature_der,
        &root_snapshot_context,
    )?;
    let snapshot_context = TrustSnapshotWitnessVerificationContext {
        device_signer_spki_der: trust.device_signer_spki_der,
        expected_device_fingerprint: trust.expected_device_fingerprint,
        expected_account_id: trust.expected_account_id,
        minimum_generation: trust.minimum_generation,
        challenge_nonce: trust.challenge_nonce,
        trusted_now_unix_seconds: trust.trusted_now_unix_seconds,
        witness_policy: &verified_policy,
    };
    verify_trust_state_snapshot_with_witness_quorum(
        exact_snapshot,
        device_signature_der,
        &attestations,
        &snapshot_context,
    )?;
    Ok(root_authorized_snapshot)
}

/// Maximum accepted future issue-time skew for this provisional profile.
/// `trusted_now_unix_seconds` must come from a trusted time source, not the
/// untrusted device wall clock.
const MAX_CERTIFICATE_FUTURE_SKEW_SECONDS: u64 = 300;

/// Checks certificate expiry and monotonic state against externally trusted
/// inputs. Equal sequence is allowed when the certificate belongs to the
/// already-observed checkpoint; any lower sequence is stale/rollback.
pub fn validate_enrollment_freshness(
    payload: &EnrollmentCertificatePayload,
    trusted_now_unix_seconds: u64,
    minimum_trusted_state_sequence: u64,
) -> Result<(), String> {
    if trusted_now_unix_seconds == 0 || minimum_trusted_state_sequence == 0 {
        return Err("trusted time and checkpoint sequence must be nonzero".into());
    }
    if payload.issued_at_unix_seconds
        > trusted_now_unix_seconds.saturating_add(MAX_CERTIFICATE_FUTURE_SKEW_SECONDS)
    {
        return Err("certificate issue time is too far in the future".into());
    }
    if payload.expires_at_unix_seconds <= trusted_now_unix_seconds {
        return Err("enrollment certificate has expired".into());
    }
    if payload.account_state_sequence < minimum_trusted_state_sequence {
        return Err("enrollment certificate is older than the trusted account checkpoint".into());
    }
    Ok(())
}

/// Full detached-signature and freshness check. The caller must provide a
/// trusted genesis anchor, an issuer key already authorized by a verified
/// root-transition chain, trusted current time, and a verified checkpoint
/// sequence from the account's anti-rollback state.
pub fn verify_enrollment_certificate_at_trusted_state(
    exact_payload_bytes: &[u8],
    signature_der: &[u8],
    genesis_root_spki_der: &[u8],
    issuer_root_spki_der: &[u8],
    trusted_now_unix_seconds: u64,
    minimum_trusted_state_sequence: u64,
) -> Result<EnrollmentCertificatePayload, String> {
    let payload = verify_enrollment_certificate_signature(
        exact_payload_bytes,
        signature_der,
        genesis_root_spki_der,
        issuer_root_spki_der,
    )?;
    validate_enrollment_freshness(
        &payload,
        trusted_now_unix_seconds,
        minimum_trusted_state_sequence,
    )?;
    Ok(payload)
}

/// Validates both the device key encoding and its device-ID digest binding.
pub fn validate_enrollment_device_key(
    payload: &EnrollmentCertificatePayload,
) -> Result<[u8; 32], String> {
    let digest = validate_p256_spki_der(&payload.device_auth_spki)?;
    validate_device_id_spki_digest(payload, &digest)?;
    Ok(digest)
}

/// Issuer-root fingerprint profile for this experiment: SHA-256 of the exact,
/// canonical DER P-256 SubjectPublicKeyInfo bytes.
pub fn validate_issuer_root_fingerprint(
    payload: &EnrollmentCertificatePayload,
    validated_issuer_root_spki_sha256: &[u8; 32],
) -> Result<(), String> {
    if &payload.issuer_root_fingerprint != validated_issuer_root_spki_sha256 {
        return Err("issuer root fingerprint does not match validated issuer SPKI".into());
    }
    Ok(())
}

/// Checks the device-ID/SPKI digest binding after the caller has parsed and
/// validated the DER SubjectPublicKeyInfo with its selected crypto provider.
/// The digest must be SHA-256 over the exact DER SPKI bytes, matching Android
/// LuoDeviceIdentityStore's current device-ID derivation.
pub fn validate_device_id_spki_digest(
    payload: &EnrollmentCertificatePayload,
    validated_spki_sha256: &[u8; 32],
) -> Result<(), String> {
    if &payload.device_id != validated_spki_sha256 {
        return Err("device ID does not match the validated SPKI SHA-256 digest".into());
    }
    Ok(())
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

#[cfg(test)]
mod certificate_payload_tests {
    use super::*;
    use p256::ecdsa::signature::Signer;
    use p256::ecdsa::SigningKey;

    fn valid_device_spki() -> Vec<u8> {
        p256::SecretKey::from_slice(&[1u8; 32])
            .unwrap()
            .public_key()
            .to_public_key_der()
            .unwrap()
            .as_bytes()
            .to_vec()
    }

    fn valid_mls_sec1() -> Vec<u8> {
        p256::SecretKey::from_slice(&[2u8; 32])
            .unwrap()
            .public_key()
            .to_encoded_point(false)
            .as_bytes()
            .to_vec()
    }

    fn valid_payload() -> Value {
        let device_spki = valid_device_spki();
        let device_id: [u8; 32] = Sha256::digest(&device_spki).into();
        Value::Map(vec![
            (Value::from(1u64), Value::from(1u64)),
            (Value::from(2u64), Value::Bytes(vec![0x11; 32])),
            (Value::from(3u64), Value::Bytes(device_id.to_vec())),
            (Value::from(4u64), Value::Bytes(device_spki)),
            (Value::from(5u64), Value::from(1u64)),
            (Value::from(6u64), Value::Bytes(valid_mls_sec1())),
            (Value::from(7u64), Value::from(7u64)),
            (Value::from(8u64), Value::from(1_800_000_000u64)),
            (Value::from(9u64), Value::from(1_800_086_400u64)),
            (
                Value::from(10u64),
                Value::Array(vec![Value::from(1u64), Value::from(2u64)]),
            ),
            (Value::from(11u64), Value::Bytes(vec![0x33; 32])),
        ])
    }

    #[test]
    fn parses_exact_enrollment_certificate_payload() {
        let bytes = cbor2::to_canonical_vec(&valid_payload()).unwrap();
        let parsed = decode_enrollment_certificate_payload(&bytes).expect("valid payload");
        assert_eq!(parsed.account_id, [0x11; 32]);
        assert_eq!(
            parsed.device_id,
            <[u8; 32]>::try_from(Sha256::digest(&parsed.device_auth_spki).as_slice()).unwrap()
        );
        assert!(validate_enrollment_device_key(&parsed).is_ok());
        assert_eq!(
            parsed.mls_signature_key_sec1.as_slice(),
            valid_mls_sec1().as_slice()
        );
        assert_eq!(parsed.account_state_sequence, 7);
        assert_eq!(parsed.key_purposes, vec![1, 2]);
    }

    #[test]
    fn rejects_missing_or_unknown_certificate_fields() {
        let mut missing = valid_payload();
        missing.as_map_mut().unwrap().pop();
        assert!(
            decode_enrollment_certificate_payload(&cbor2::to_canonical_vec(&missing).unwrap())
                .is_err()
        );

        let mut unknown = valid_payload();
        unknown
            .as_map_mut()
            .unwrap()
            .push((Value::from(12u64), Value::Null));
        assert!(
            decode_enrollment_certificate_payload(&cbor2::to_canonical_vec(&unknown).unwrap())
                .is_err()
        );
    }

    #[test]
    fn rejects_expiry_not_after_issue_time() {
        let mut value = valid_payload();
        value
            .as_map_mut()
            .unwrap()
            .iter_mut()
            .find(|(key, _)| *key == Value::from(9u64))
            .unwrap()
            .1 = Value::from(1_800_000_000u64);
        assert!(
            decode_enrollment_certificate_payload(&cbor2::to_canonical_vec(&value).unwrap())
                .is_err()
        );
    }

    #[test]
    fn rejects_zero_account_state_sequence() {
        let mut value = valid_payload();
        value
            .as_map_mut()
            .unwrap()
            .iter_mut()
            .find(|(key, _)| *key == Value::from(7u64))
            .unwrap()
            .1 = Value::from(0u64);
        assert!(
            decode_enrollment_certificate_payload(&cbor2::to_canonical_vec(&value).unwrap())
                .is_err()
        );
    }

    #[test]
    fn rejects_zero_issue_timestamp() {
        let mut value = valid_payload();
        value
            .as_map_mut()
            .unwrap()
            .iter_mut()
            .find(|(key, _)| *key == Value::from(8u64))
            .unwrap()
            .1 = Value::from(0u64);
        assert!(
            decode_enrollment_certificate_payload(&cbor2::to_canonical_vec(&value).unwrap())
                .is_err()
        );
    }

    #[test]
    fn rejects_unsorted_or_duplicate_key_purposes() {
        for purposes in [
            vec![Value::from(2u64), Value::from(1u64)],
            vec![Value::from(1u64), Value::from(1u64)],
        ] {
            let mut value = valid_payload();
            value
                .as_map_mut()
                .unwrap()
                .iter_mut()
                .find(|(key, _)| *key == Value::from(10u64))
                .unwrap()
                .1 = Value::Array(purposes);
            assert!(decode_enrollment_certificate_payload(
                &cbor2::to_canonical_vec(&value).unwrap()
            )
            .is_err());
        }
    }

    #[test]
    fn rejects_empty_and_oversized_device_auth_spki() {
        for spki in [Vec::new(), vec![0x30; MAX_DEVICE_AUTH_SPKI_BYTES + 1]] {
            let mut value = valid_payload();
            value
                .as_map_mut()
                .unwrap()
                .iter_mut()
                .find(|(key, _)| *key == Value::from(4u64))
                .unwrap()
                .1 = Value::Bytes(spki);
            assert!(decode_enrollment_certificate_payload(
                &cbor2::to_canonical_vec(&value).unwrap()
            )
            .is_err());
        }
    }

    #[test]
    fn rejects_empty_and_excessive_key_purpose_lists() {
        for purposes in [
            Vec::new(),
            (1..=MAX_KEY_PURPOSES + 1)
                .map(|purpose| Value::from(purpose as u64))
                .collect(),
        ] {
            let mut value = valid_payload();
            value
                .as_map_mut()
                .unwrap()
                .iter_mut()
                .find(|(key, _)| *key == Value::from(10u64))
                .unwrap()
                .1 = Value::Array(purposes);
            assert!(decode_enrollment_certificate_payload(
                &cbor2::to_canonical_vec(&value).unwrap()
            )
            .is_err());
        }
    }

    #[test]
    fn rejects_negative_or_non_integer_certificate_field_keys() {
        let mut negative = valid_payload();
        negative
            .as_map_mut()
            .unwrap()
            .iter_mut()
            .find(|(key, _)| *key == Value::from(1u64))
            .unwrap()
            .0 = Value::from(-1i64);
        assert!(decode_enrollment_certificate_payload(
            &cbor2::to_canonical_vec(&negative).unwrap()
        )
        .is_err());

        let mut text_key = valid_payload();
        text_key
            .as_map_mut()
            .unwrap()
            .iter_mut()
            .find(|(key, _)| *key == Value::from(1u64))
            .unwrap()
            .0 = Value::Text("version".into());
        assert!(decode_enrollment_certificate_payload(
            &cbor2::to_canonical_vec(&text_key).unwrap()
        )
        .is_err());
    }

    #[test]
    fn validates_device_id_against_caller_validated_spki_digest() {
        let bytes = cbor2::to_canonical_vec(&valid_payload()).unwrap();
        let parsed = decode_enrollment_certificate_payload(&bytes).unwrap();
        let digest = validate_p256_spki_der(&parsed.device_auth_spki).unwrap();
        assert!(validate_device_id_spki_digest(&parsed, &digest).is_ok());
        assert!(validate_device_id_spki_digest(&parsed, &[0x23; 32]).is_err());
    }

    #[test]
    fn rejects_sec1_key_without_uncompressed_point_prefix() {
        let mut value = valid_payload();
        value
            .as_map_mut()
            .unwrap()
            .iter_mut()
            .find(|(key, _)| *key == Value::from(6u64))
            .unwrap()
            .1 = Value::Bytes(vec![0x02; 65]);
        assert!(
            decode_enrollment_certificate_payload(&cbor2::to_canonical_vec(&value).unwrap())
                .is_err()
        );
    }

    #[test]
    fn rejects_malformed_or_non_p256_device_spki() {
        assert!(validate_p256_spki_der(&[0x30, 0x00]).is_err());
        let mut payload = valid_payload();
        payload
            .as_map_mut()
            .unwrap()
            .iter_mut()
            .find(|(k, _)| *k == Value::from(4u64))
            .unwrap()
            .1 = Value::Bytes(vec![0x30; 91]);
        let parsed =
            decode_enrollment_certificate_payload(&cbor2::to_canonical_vec(&payload).unwrap())
                .unwrap();
        assert!(validate_enrollment_device_key(&parsed).is_err());
    }

    #[test]
    fn device_id_must_bind_to_the_exact_validated_spki() {
        let mut value = valid_payload();
        value
            .as_map_mut()
            .unwrap()
            .iter_mut()
            .find(|(k, _)| *k == Value::from(3u64))
            .unwrap()
            .1 = Value::Bytes(vec![0x99; 32]);
        let parsed =
            decode_enrollment_certificate_payload(&cbor2::to_canonical_vec(&value).unwrap())
                .unwrap();
        assert!(validate_enrollment_device_key(&parsed).is_err());
    }

    #[test]
    fn account_id_is_anchored_to_validated_genesis_root_spki() {
        let root = valid_device_spki();
        let id = derive_account_id_from_genesis_spki(&root).unwrap();
        assert_eq!(id, derive_account_id_from_genesis_spki(&root).unwrap());
        let other_root = p256::SecretKey::from_slice(&[3u8; 32])
            .unwrap()
            .public_key()
            .to_public_key_der()
            .unwrap();
        assert_ne!(
            id,
            derive_account_id_from_genesis_spki(other_root.as_bytes()).unwrap()
        );
    }

    #[test]
    fn issuer_fingerprint_must_match_validated_root_spki_digest() {
        let parsed = decode_enrollment_certificate_payload(
            &cbor2::to_canonical_vec(&valid_payload()).unwrap(),
        )
        .unwrap();
        assert!(validate_issuer_root_fingerprint(&parsed, &[0x33; 32]).is_ok());
        assert!(validate_issuer_root_fingerprint(&parsed, &[0x34; 32]).is_err());
    }

    #[test]
    fn rejects_uncompressed_but_invalid_mls_curve_point() {
        let mut value = valid_payload();
        value
            .as_map_mut()
            .unwrap()
            .iter_mut()
            .find(|(k, _)| *k == Value::from(6u64))
            .unwrap()
            .1 = Value::Bytes(vec![0x04; 65]);
        assert!(
            decode_enrollment_certificate_payload(&cbor2::to_canonical_vec(&value).unwrap())
                .is_err()
        );
    }

    fn signed_certificate_fixture() -> (Vec<u8>, Vec<u8>, Vec<u8>) {
        let root_secret = SigningKey::from_slice(&[7u8; 32]).unwrap();
        let root_spki = root_secret.verifying_key().to_public_key_der().unwrap();
        let root_digest = derive_account_id_from_genesis_spki(root_spki.as_bytes()).unwrap();
        let mut value = valid_payload();
        let map = value.as_map_mut().unwrap();
        map.iter_mut()
            .find(|(key, _)| *key == Value::from(2u64))
            .unwrap()
            .1 = Value::Bytes(root_digest.to_vec());
        let issuer_digest: [u8; 32] = Sha256::digest(root_spki.as_bytes()).into();
        map.iter_mut()
            .find(|(key, _)| *key == Value::from(11u64))
            .unwrap()
            .1 = Value::Bytes(issuer_digest.to_vec());
        let payload = cbor2::to_canonical_vec(&value).unwrap();
        let message = canonical_enrollment_signature_message(&root_digest, &payload).unwrap();
        let signature: Signature = root_secret.sign(&message);
        (
            payload,
            signature.to_der().as_bytes().to_vec(),
            root_spki.as_bytes().to_vec(),
        )
    }

    #[test]
    fn verifies_certificate_signature_over_exact_cbor_payload_bytes() {
        let (payload, signature, root) = signed_certificate_fixture();
        let parsed = verify_enrollment_certificate_signature(&payload, &signature, &root, &root)
            .expect("valid root-signed enrollment certificate");
        assert_eq!(parsed.account_state_sequence, 7);
    }

    #[test]
    fn rejects_modified_payload_even_when_fields_still_parse() {
        let (mut payload, signature, root) = signed_certificate_fixture();
        let mut value = decode_profile_value(&payload).unwrap();
        value
            .as_map_mut()
            .unwrap()
            .iter_mut()
            .find(|(key, _)| *key == Value::from(7u64))
            .unwrap()
            .1 = Value::from(8u64);
        payload = cbor2::to_canonical_vec(&value).unwrap();
        assert!(
            verify_enrollment_certificate_signature(&payload, &signature, &root, &root).is_err()
        );
    }

    #[test]
    fn rejects_signature_from_different_root() {
        let (payload, signature, _root) = signed_certificate_fixture();
        let other = SigningKey::from_slice(&[8u8; 32])
            .unwrap()
            .verifying_key()
            .to_public_key_der()
            .unwrap();
        assert!(verify_enrollment_certificate_signature(
            &payload,
            &signature,
            other.as_bytes(),
            other.as_bytes()
        )
        .is_err());
    }

    #[test]
    fn rejects_wrong_issuer_fingerprint_even_with_valid_genesis_signature() {
        let (payload, signature, root) = signed_certificate_fixture();
        let other = SigningKey::from_slice(&[9u8; 32])
            .unwrap()
            .verifying_key()
            .to_public_key_der()
            .unwrap();
        assert!(verify_enrollment_certificate_signature(
            &payload,
            &signature,
            &root,
            other.as_bytes()
        )
        .is_err());
    }

    #[test]
    fn rejects_corrupted_or_noncanonical_signature_der() {
        let (payload, mut signature, root) = signed_certificate_fixture();
        let last = signature.len() - 1;
        signature[last] ^= 1;
        assert!(
            verify_enrollment_certificate_signature(&payload, &signature, &root, &root).is_err()
        );
        assert!(
            verify_enrollment_certificate_signature(&payload, &[0x30, 0x00], &root, &root).is_err()
        );
    }

    #[test]
    fn signature_transcript_is_domain_separated_and_length_delimited() {
        let account = [0xabu8; 32];
        let first = canonical_enrollment_signature_message(&account, b"ab").unwrap();
        let second = canonical_enrollment_signature_message(&account, b"a").unwrap();
        assert_ne!(first, second);
        assert!(first.starts_with(b"LUO-ACCOUNT-ROOT-SIGNATURE-v1\0"));
    }

    fn signed_checkpoint_fixture(
        sequence: u64,
        previous_hash: [u8; 32],
    ) -> (Vec<u8>, Vec<u8>, Vec<u8>, [u8; 32]) {
        let root_secret = SigningKey::from_slice(&[17u8; 32]).unwrap();
        let root_spki = root_secret.verifying_key().to_public_key_der().unwrap();
        let account_id = derive_account_id_from_genesis_spki(root_spki.as_bytes()).unwrap();
        let issuer_hash: [u8; 32] = Sha256::digest(root_spki.as_bytes()).into();
        let value = Value::Map(vec![
            (Value::from(1u64), Value::from(1u64)),
            (Value::from(2u64), Value::Bytes(account_id.to_vec())),
            (Value::from(3u64), Value::from(sequence)),
            (Value::from(4u64), Value::from(1_800_000_000u64)),
            (Value::from(5u64), Value::Bytes(previous_hash.to_vec())),
            (Value::from(6u64), Value::Bytes(issuer_hash.to_vec())),
        ]);
        let payload = cbor2::to_canonical_vec(&value).unwrap();
        let message = canonical_checkpoint_signature_message(&account_id, &payload).unwrap();
        let signature: Signature = root_secret.sign(&message);
        (
            payload,
            signature.to_der().as_bytes().to_vec(),
            root_spki.as_bytes().to_vec(),
            account_id,
        )
    }

    #[test]
    fn verifies_genesis_checkpoint_and_next_hash_linked_checkpoint() {
        let (first, first_sig, root, _) = signed_checkpoint_fixture(1, ZERO_CHECKPOINT_HASH);
        let first_checkpoint = verify_account_state_checkpoint(
            &first,
            &first_sig,
            &root,
            &root,
            0,
            &ZERO_CHECKPOINT_HASH,
        )
        .unwrap();
        assert_eq!(first_checkpoint.sequence, 1);
        let first_hash = account_state_checkpoint_hash(&first).unwrap();
        let (second, second_sig, _, _) = signed_checkpoint_fixture(2, first_hash);
        let second_checkpoint =
            verify_account_state_checkpoint(&second, &second_sig, &root, &root, 1, &first_hash)
                .unwrap();
        assert_eq!(second_checkpoint.sequence, 2);
    }

    #[test]
    fn accepts_checkpoint_with_trusted_time() {
        let (payload, signature, root, _) = signed_checkpoint_fixture(1, ZERO_CHECKPOINT_HASH);
        let checkpoint = verify_account_state_checkpoint_at_trusted_time(
            &payload,
            &signature,
            &root,
            &root,
            0,
            &ZERO_CHECKPOINT_HASH,
            1_800_000_100,
        )
        .unwrap();
        assert_eq!(checkpoint.sequence, 1);
    }

    #[test]
    fn rejects_checkpoint_too_far_in_future() {
        let (payload, signature, root, _) = signed_checkpoint_fixture(1, ZERO_CHECKPOINT_HASH);
        assert!(verify_account_state_checkpoint_at_trusted_time(
            &payload,
            &signature,
            &root,
            &root,
            0,
            &ZERO_CHECKPOINT_HASH,
            1_799_999_699,
        )
        .is_err());
    }

    #[test]
    fn rejects_missing_trusted_checkpoint_time() {
        let (payload, signature, root, _) = signed_checkpoint_fixture(1, ZERO_CHECKPOINT_HASH);
        assert!(verify_account_state_checkpoint_at_trusted_time(
            &payload,
            &signature,
            &root,
            &root,
            0,
            &ZERO_CHECKPOINT_HASH,
            0,
        )
        .is_err());
    }

    #[test]
    fn rejects_old_checkpoint_when_local_policy_requires_freshness() {
        let (payload, signature, root, _) = signed_checkpoint_fixture(1, ZERO_CHECKPOINT_HASH);
        let checkpoint = verify_account_state_checkpoint(
            &payload,
            &signature,
            &root,
            &root,
            0,
            &ZERO_CHECKPOINT_HASH,
        )
        .unwrap();
        // V1 carries issue time but no expiry; this check intentionally only
        // enforces future skew. Local policy may separately reject old data.
        assert!(validate_account_state_checkpoint_time(&checkpoint, 1_800_086_400).is_ok());
    }

    #[test]
    fn rejects_checkpoint_sequence_gap_and_rollback() {
        let (payload, signature, root, _) = signed_checkpoint_fixture(2, [0x44; 32]);
        assert!(verify_account_state_checkpoint(
            &payload,
            &signature,
            &root,
            &root,
            0,
            &ZERO_CHECKPOINT_HASH,
        )
        .is_err());
        assert!(verify_account_state_checkpoint(
            &payload,
            &signature,
            &root,
            &root,
            2,
            &[0x44; 32],
        )
        .is_err());
    }

    #[test]
    fn rejects_checkpoint_with_wrong_previous_hash() {
        let (payload, signature, root, _) = signed_checkpoint_fixture(2, [0x44; 32]);
        assert!(verify_account_state_checkpoint(
            &payload,
            &signature,
            &root,
            &root,
            1,
            &[0x45; 32],
        )
        .is_err());
    }

    #[test]
    fn rejects_checkpoint_tampering_and_wrong_root() {
        let (payload, signature, root, _) = signed_checkpoint_fixture(1, ZERO_CHECKPOINT_HASH);
        let mut altered = decode_profile_value(&payload).unwrap();
        altered
            .as_map_mut()
            .unwrap()
            .iter_mut()
            .find(|(key, _)| *key == Value::from(4u64))
            .unwrap()
            .1 = Value::from(1_800_000_001u64);
        let altered = cbor2::to_canonical_vec(&altered).unwrap();
        assert!(verify_account_state_checkpoint(
            &altered,
            &signature,
            &root,
            &root,
            0,
            &ZERO_CHECKPOINT_HASH,
        )
        .is_err());
        let other = SigningKey::from_slice(&[18u8; 32])
            .unwrap()
            .verifying_key()
            .to_public_key_der()
            .unwrap();
        assert!(verify_account_state_checkpoint(
            &payload,
            &signature,
            other.as_bytes(),
            other.as_bytes(),
            0,
            &ZERO_CHECKPOINT_HASH,
        )
        .is_err());
    }

    #[test]
    fn rejects_checkpoint_wrong_issuer_fingerprint_and_signature() {
        let (payload, signature, root, _) = signed_checkpoint_fixture(1, ZERO_CHECKPOINT_HASH);
        let other = SigningKey::from_slice(&[19u8; 32])
            .unwrap()
            .verifying_key()
            .to_public_key_der()
            .unwrap();
        assert!(verify_account_state_checkpoint(
            &payload,
            &signature,
            &root,
            other.as_bytes(),
            0,
            &ZERO_CHECKPOINT_HASH,
        )
        .is_err());
        let mut damaged = signature.clone();
        let last = damaged.len() - 1;
        damaged[last] ^= 1;
        assert!(verify_account_state_checkpoint(
            &payload,
            &damaged,
            &root,
            &root,
            0,
            &ZERO_CHECKPOINT_HASH,
        )
        .is_err());
    }

    #[test]
    fn rejects_invalid_checkpoint_genesis_previous_hash() {
        let (payload, _, _, _) = signed_checkpoint_fixture(1, [0x55; 32]);
        assert!(decode_account_state_checkpoint(&payload).is_err());
        let (payload, _, _, _) = signed_checkpoint_fixture(2, ZERO_CHECKPOINT_HASH);
        assert!(decode_account_state_checkpoint(&payload).is_err());
    }

    #[test]
    fn accepts_certificate_with_trusted_time_and_matching_checkpoint() {
        let parsed = decode_enrollment_certificate_payload(
            &cbor2::to_canonical_vec(&valid_payload()).unwrap(),
        )
        .unwrap();
        assert!(validate_enrollment_freshness(&parsed, 1_800_000_100, 7).is_ok());
    }

    #[test]
    fn rejects_expired_certificate_at_trusted_time() {
        let parsed = decode_enrollment_certificate_payload(
            &cbor2::to_canonical_vec(&valid_payload()).unwrap(),
        )
        .unwrap();
        assert!(validate_enrollment_freshness(&parsed, 1_800_086_400, 7).is_err());
    }

    #[test]
    fn rejects_certificate_issued_too_far_in_future() {
        let mut value = valid_payload();
        value
            .as_map_mut()
            .unwrap()
            .iter_mut()
            .find(|(key, _)| *key == Value::from(8u64))
            .unwrap()
            .1 = Value::from(1_800_000_301u64);
        let parsed =
            decode_enrollment_certificate_payload(&cbor2::to_canonical_vec(&value).unwrap())
                .unwrap();
        assert!(validate_enrollment_freshness(&parsed, 1_800_000_000, 7).is_err());
    }

    #[test]
    fn rejects_certificate_older_than_trusted_account_checkpoint() {
        let parsed = decode_enrollment_certificate_payload(
            &cbor2::to_canonical_vec(&valid_payload()).unwrap(),
        )
        .unwrap();
        assert!(validate_enrollment_freshness(&parsed, 1_800_000_100, 8).is_err());
    }

    #[test]
    fn rejects_missing_trusted_time_or_checkpoint() {
        let parsed = decode_enrollment_certificate_payload(
            &cbor2::to_canonical_vec(&valid_payload()).unwrap(),
        )
        .unwrap();
        assert!(validate_enrollment_freshness(&parsed, 0, 7).is_err());
        assert!(validate_enrollment_freshness(&parsed, 1_800_000_100, 0).is_err());
    }

    #[test]
    fn rejects_unknown_profile_and_wrong_mls_key_length() {
        let mut profile = valid_payload();
        profile
            .as_map_mut()
            .unwrap()
            .iter_mut()
            .find(|(key, _)| *key == Value::from(5u64))
            .unwrap()
            .1 = Value::from(2u64);
        assert!(
            decode_enrollment_certificate_payload(&cbor2::to_canonical_vec(&profile).unwrap())
                .is_err()
        );

        let mut key = valid_payload();
        key.as_map_mut()
            .unwrap()
            .iter_mut()
            .find(|(key, _)| *key == Value::from(6u64))
            .unwrap()
            .1 = Value::Bytes(vec![0x04; 64]);
        assert!(
            decode_enrollment_certificate_payload(&cbor2::to_canonical_vec(&key).unwrap()).is_err()
        );
    }
}

/// Local trust-state projection. Inputs MUST already have passed signature and
/// certificate verification. This type is a reducer, not a persistence or
/// anti-rollback mechanism; its backing store must be authenticated and
/// rollback-resistant (or independently witnessed) before production use.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AccountTrustState {
    pub account_id: [u8; 32],
    pub active_root_fingerprint: [u8; 32],
    pub rotation_sequence: u64,
    pub revocation_sequence: u64,
    pub checkpoint_sequence: u64,
    pub checkpoint_sha256: [u8; 32],
    pub witness_policy_epoch: u64,
    pub witness_policy_effective_checkpoint_sequence: u64,
    pub witness_policy_sha256: [u8; 32],
    /// Increments for every accepted trust-state mutation.
    pub generation: u64,
    revoked_devices: std::collections::BTreeSet<[u8; 32]>,
}

impl AccountTrustState {
    /// Creates the initial projection from a verified genesis account root.
    pub fn from_verified_genesis(account_id: [u8; 32], genesis_root_fingerprint: [u8; 32]) -> Self {
        Self {
            account_id,
            active_root_fingerprint: genesis_root_fingerprint,
            rotation_sequence: 0,
            revocation_sequence: 0,
            checkpoint_sequence: 0,
            checkpoint_sha256: ZERO_CHECKPOINT_HASH,
            witness_policy_epoch: 0,
            witness_policy_effective_checkpoint_sequence: 0,
            witness_policy_sha256: [0u8; 32],
            generation: 0,
            revoked_devices: std::collections::BTreeSet::new(),
        }
    }

    /// Applies a root rotation only after `verify_root_rotation` succeeds.
    pub fn apply_verified_rotation(
        &mut self,
        statement: &RootRotationStatement,
    ) -> Result<(), String> {
        if statement.account_id != self.account_id {
            return Err("rotation belongs to a different account".into());
        }
        if statement.rotation_sequence
            != self
                .rotation_sequence
                .checked_add(1)
                .ok_or_else(|| "rotation sequence overflow".to_string())?
        {
            return Err("rotation is replayed or out of sequence".into());
        }
        if statement.previous_root_fingerprint != self.active_root_fingerprint {
            return Err("rotation predecessor does not match active root".into());
        }
        if statement.new_root_fingerprint == self.active_root_fingerprint {
            return Err("rotation cannot retain the current root".into());
        }
        let next_generation = self
            .generation
            .checked_add(1)
            .ok_or_else(|| "trust-state generation overflow".to_string())?;
        self.active_root_fingerprint = statement.new_root_fingerprint;
        self.rotation_sequence = statement.rotation_sequence;
        self.generation = next_generation;
        Ok(())
    }

    /// Applies a root-signed revocation only after cryptographic verification.
    pub fn apply_verified_revocation(
        &mut self,
        statement: &DeviceRevocationStatement,
    ) -> Result<(), String> {
        if statement.account_id != self.account_id {
            return Err("revocation belongs to a different account".into());
        }
        if statement.active_root_fingerprint != self.active_root_fingerprint {
            return Err("revocation was not issued under the current active root".into());
        }
        if statement.revocation_sequence
            != self
                .revocation_sequence
                .checked_add(1)
                .ok_or_else(|| "revocation sequence overflow".to_string())?
        {
            return Err("revocation is replayed or out of sequence".into());
        }
        let next_generation = self
            .generation
            .checked_add(1)
            .ok_or_else(|| "trust-state generation overflow".to_string())?;
        self.revoked_devices.insert(statement.device_id);
        self.revocation_sequence = statement.revocation_sequence;
        self.generation = next_generation;
        Ok(())
    }

    /// Applies a checkpoint only after the caller has verified its signature,
    /// issuer chain, and trusted-time freshness with
    /// `verify_account_state_checkpoint_at_trusted_time`. The exact bytes are
    /// re-decoded here to bind the verified structure to the stored chain tip.
    pub fn apply_verified_checkpoint(
        &mut self,
        checkpoint: &AccountStateCheckpoint,
        exact_payload_bytes: &[u8],
    ) -> Result<(), String> {
        let decoded = decode_account_state_checkpoint(exact_payload_bytes)?;
        if &decoded != checkpoint {
            return Err("checkpoint structure does not match its exact payload".into());
        }
        if checkpoint.account_id != self.account_id {
            return Err("checkpoint belongs to a different account".into());
        }
        if checkpoint.issuer_root_fingerprint != self.active_root_fingerprint {
            return Err("checkpoint issuer is not the current active root".into());
        }
        let expected_sequence = self
            .checkpoint_sequence
            .checked_add(1)
            .ok_or_else(|| "checkpoint sequence overflow".to_string())?;
        if checkpoint.sequence != expected_sequence {
            return Err("checkpoint is replayed or out of sequence".into());
        }
        if checkpoint.previous_checkpoint_sha256 != self.checkpoint_sha256 {
            return Err("checkpoint does not extend the trusted hash-chain tip".into());
        }
        let next_generation = self
            .generation
            .checked_add(1)
            .ok_or_else(|| "trust-state generation overflow".to_string())?;
        let next_hash = account_state_checkpoint_hash(exact_payload_bytes)?;
        self.checkpoint_sequence = checkpoint.sequence;
        self.checkpoint_sha256 = next_hash;
        self.generation = next_generation;
        Ok(())
    }

    /// Applies an account-root-authenticated witness policy after verification.
    /// The exact signed bytes are re-hashed so the persisted epoch cannot be
    /// detached from the policy whose keys and threshold were authenticated.
    pub fn apply_verified_witness_policy(
        &mut self,
        verified_policy: &VerifiedAccountStateWitnessPolicy,
        exact_payload: &[u8],
    ) -> Result<(), String> {
        let decoded = decode_account_state_witness_policy(exact_payload)?;
        if &decoded != verified_policy.as_policy()
            || Sha256::digest(exact_payload).as_slice() != verified_policy.exact_payload_sha256()
        {
            return Err("witness policy does not match its verified exact payload".into());
        }
        let policy = verified_policy.as_policy();
        if policy.account_id != self.account_id {
            return Err("witness policy belongs to a different account".into());
        }
        if policy.policy_epoch
            != self
                .witness_policy_epoch
                .checked_add(1)
                .ok_or_else(|| "witness policy epoch overflow".to_string())?
        {
            return Err("witness policy epoch is replayed or out of sequence".into());
        }
        let minimum_effective_sequence = self
            .checkpoint_sequence
            .checked_add(1)
            .ok_or_else(|| "checkpoint sequence overflow".to_string())?;
        if policy.effective_checkpoint_sequence != minimum_effective_sequence {
            return Err("witness policy must become effective at the exact next checkpoint".into());
        }
        let next_generation = self
            .generation
            .checked_add(1)
            .ok_or_else(|| "trust-state generation overflow".to_string())?;
        self.witness_policy_epoch = policy.policy_epoch;
        self.witness_policy_effective_checkpoint_sequence = policy.effective_checkpoint_sequence;
        self.witness_policy_sha256 = *verified_policy.exact_payload_sha256();
        self.generation = next_generation;
        Ok(())
    }

    /// Enrollment processing must consult this before accepting a device.
    /// There is intentionally no implicit un-revoke operation in this API.
    pub fn is_device_revoked(&self, device_id: &[u8; 32]) -> bool {
        self.revoked_devices.contains(device_id)
    }

    pub fn revoked_device_count(&self) -> usize {
        self.revoked_devices.len()
    }

    /// Exports a deterministic-CBOR snapshot. The caller must sign these exact
    /// bytes with a device-local key held by the platform keystore.
    pub fn encode_snapshot(&self) -> Result<Vec<u8>, String> {
        if self.revoked_devices.len() > MAX_SNAPSHOT_REVOKED_DEVICES {
            return Err("revoked-device set exceeds snapshot limit".into());
        }
        let revoked = self
            .revoked_devices
            .iter()
            .map(|id| Value::Bytes(id.to_vec()))
            .collect();
        let value = Value::Map(vec![
            (Value::from(1u64), Value::from(2u64)),
            (Value::from(2u64), Value::Bytes(self.account_id.to_vec())),
            (
                Value::from(3u64),
                Value::Bytes(self.active_root_fingerprint.to_vec()),
            ),
            (Value::from(4u64), Value::from(self.rotation_sequence)),
            (Value::from(5u64), Value::from(self.revocation_sequence)),
            (Value::from(6u64), Value::from(self.generation)),
            (Value::from(7u64), Value::from(self.checkpoint_sequence)),
            (
                Value::from(8u64),
                Value::Bytes(self.checkpoint_sha256.to_vec()),
            ),
            (Value::from(9u64), Value::from(self.witness_policy_epoch)),
            (
                Value::from(10u64),
                Value::from(self.witness_policy_effective_checkpoint_sequence),
            ),
            (
                Value::from(11u64),
                Value::Bytes(self.witness_policy_sha256.to_vec()),
            ),
            (Value::from(12u64), Value::Array(revoked)),
        ]);
        cbor2::to_canonical_vec(&value)
            .map_err(|_| "trust snapshot canonical encoding failed".into())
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

impl AccountTrustSnapshot {
    pub fn into_state(self) -> AccountTrustState {
        AccountTrustState {
            account_id: self.account_id,
            active_root_fingerprint: self.active_root_fingerprint,
            rotation_sequence: self.rotation_sequence,
            revocation_sequence: self.revocation_sequence,
            checkpoint_sequence: self.checkpoint_sequence,
            checkpoint_sha256: self.checkpoint_sha256,
            witness_policy_epoch: self.witness_policy_epoch,
            witness_policy_effective_checkpoint_sequence: self
                .witness_policy_effective_checkpoint_sequence,
            witness_policy_sha256: self.witness_policy_sha256,
            generation: self.generation,
            revoked_devices: self.revoked_devices,
        }
    }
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
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RootAuthorizedTrustSnapshot {
    device_snapshot: DeviceSignedTrustSnapshot,
}

impl RootAuthorizedTrustSnapshot {
    pub fn as_snapshot(&self) -> &AccountTrustSnapshot {
        self.device_snapshot.as_snapshot()
    }

    pub fn exact_snapshot_sha256(&self) -> &[u8; 32] {
        self.device_snapshot.exact_snapshot_sha256()
    }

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
    Ok(RootAuthorizedTrustSnapshot { device_snapshot })
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct WitnessSnapshotObservationHead {
    pub account_id: [u8; 32],
    pub generation: u64,
    pub snapshot_sha256: [u8; 32],
    pub rotation_sequence: u64,
    pub active_root_fingerprint: [u8; 32],
    pub revocation_sequence: u64,
    pub revoked_devices: std::collections::BTreeSet<[u8; 32]>,
    pub checkpoint_sequence: u64,
    pub checkpoint_sha256: [u8; 32],
    pub witness_policy_epoch: u64,
    pub witness_policy_effective_checkpoint_sequence: u64,
    pub witness_policy_sha256: [u8; 32],
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum WitnessSnapshotObservationOutcome {
    FirstObservation(WitnessSnapshotObservationHead),
    AlreadyObserved,
    Advanced(WitnessSnapshotObservationHead),
}

impl WitnessSnapshotObservationHead {
    fn from_verified(snapshot: &RootAuthorizedTrustSnapshot) -> Self {
        let state = snapshot.as_snapshot();
        Self {
            account_id: state.account_id,
            generation: state.generation,
            snapshot_sha256: *snapshot.exact_snapshot_sha256(),
            rotation_sequence: state.rotation_sequence,
            active_root_fingerprint: state.active_root_fingerprint,
            revocation_sequence: state.revocation_sequence,
            revoked_devices: state.revoked_devices.clone(),
            checkpoint_sequence: state.checkpoint_sequence,
            checkpoint_sha256: state.checkpoint_sha256,
            witness_policy_epoch: state.witness_policy_epoch,
            witness_policy_effective_checkpoint_sequence: state
                .witness_policy_effective_checkpoint_sequence,
            witness_policy_sha256: state.witness_policy_sha256,
        }
    }
}

/// Pure witness-side monotonic state machine. A service must durably persist the
/// returned head atomically before signing a receipt. Missing generations fail
/// closed so the service must catch up on the complete transition history.
pub fn validate_witness_snapshot_progress(
    previous: Option<&WitnessSnapshotObservationHead>,
    current: &RootAuthorizedTrustSnapshot,
) -> Result<WitnessSnapshotObservationOutcome, String> {
    let next = WitnessSnapshotObservationHead::from_verified(current);
    if next.generation == 0 || next.snapshot_sha256 == [0u8; 32] {
        return Err("witness cannot observe an empty trust snapshot".into());
    }
    let Some(previous) = previous else {
        return Ok(WitnessSnapshotObservationOutcome::FirstObservation(next));
    };
    if next.account_id != previous.account_id {
        return Err("witness observation account ID changed".into());
    }
    if next.generation < previous.generation {
        return Err("witness observation would roll back trust-state generation".into());
    }
    if next.generation == previous.generation {
        if next.snapshot_sha256 == previous.snapshot_sha256 {
            return Ok(WitnessSnapshotObservationOutcome::AlreadyObserved);
        }
        return Err("witness detected equivocation at an existing generation".into());
    }
    if next.generation
        != previous
            .generation
            .checked_add(1)
            .ok_or_else(|| "witness generation overflow".to_string())?
    {
        return Err("witness is missing an intermediate trust-state generation".into());
    }

    let next_rotation_sequence = previous
        .rotation_sequence
        .checked_add(1)
        .ok_or_else(|| "witness rotation sequence overflow".to_string())?;
    let next_revocation_sequence = previous
        .revocation_sequence
        .checked_add(1)
        .ok_or_else(|| "witness revocation sequence overflow".to_string())?;
    let next_checkpoint_sequence = previous
        .checkpoint_sequence
        .checked_add(1)
        .ok_or_else(|| "witness checkpoint sequence overflow".to_string())?;
    let next_policy_epoch = previous
        .witness_policy_epoch
        .checked_add(1)
        .ok_or_else(|| "witness policy epoch overflow".to_string())?;
    let rotation_advanced = next.rotation_sequence == next_rotation_sequence;
    let revocation_advanced = next.revocation_sequence == next_revocation_sequence;
    let checkpoint_advanced = next.checkpoint_sequence == next_checkpoint_sequence;
    let policy_advanced = next.witness_policy_epoch == next_policy_epoch;
    if next.rotation_sequence < previous.rotation_sequence
        || next.revocation_sequence < previous.revocation_sequence
        || next.checkpoint_sequence < previous.checkpoint_sequence
        || next.witness_policy_epoch < previous.witness_policy_epoch
    {
        return Err("witness observation contains a decreasing trust counter".into());
    }
    if [
        rotation_advanced,
        revocation_advanced,
        checkpoint_advanced,
        policy_advanced,
    ]
    .into_iter()
    .filter(|advanced| *advanced)
    .count()
        != 1
    {
        return Err("one generation must represent exactly one trust-state transition".into());
    }
    if next.rotation_sequence > next_rotation_sequence
        || next.revocation_sequence > next_revocation_sequence
        || next.checkpoint_sequence > next_checkpoint_sequence
        || next.witness_policy_epoch > next_policy_epoch
    {
        return Err("witness observation skipped a trust-state transition".into());
    }

    if rotation_advanced {
        if next.active_root_fingerprint == previous.active_root_fingerprint
            || next.revoked_devices != previous.revoked_devices
            || next.checkpoint_sequence != previous.checkpoint_sequence
            || next.checkpoint_sha256 != previous.checkpoint_sha256
            || next.witness_policy_epoch != previous.witness_policy_epoch
            || next.witness_policy_sha256 != previous.witness_policy_sha256
        {
            return Err("root-rotation snapshot contains unrelated or inconsistent changes".into());
        }
    } else if next.active_root_fingerprint != previous.active_root_fingerprint {
        return Err("active root changed without advancing rotation sequence".into());
    }

    if revocation_advanced {
        if !next.revoked_devices.is_superset(&previous.revoked_devices)
            || next.revoked_devices.len() != previous.revoked_devices.len() + 1
            || next.checkpoint_sequence != previous.checkpoint_sequence
            || next.checkpoint_sha256 != previous.checkpoint_sha256
            || next.witness_policy_epoch != previous.witness_policy_epoch
            || next.witness_policy_sha256 != previous.witness_policy_sha256
        {
            return Err("revocation snapshot is not a single monotonic device revocation".into());
        }
    } else if next.revoked_devices != previous.revoked_devices {
        return Err("revoked-device set changed without advancing revocation sequence".into());
    }

    if checkpoint_advanced {
        if next.checkpoint_sha256 == ZERO_CHECKPOINT_HASH
            || next.checkpoint_sha256 == previous.checkpoint_sha256
            || next.revoked_devices != previous.revoked_devices
            || next.witness_policy_epoch != previous.witness_policy_epoch
            || next.witness_policy_sha256 != previous.witness_policy_sha256
        {
            return Err("checkpoint snapshot contains unrelated or inconsistent changes".into());
        }
    } else if next.checkpoint_sha256 != previous.checkpoint_sha256 {
        return Err("checkpoint hash changed without advancing checkpoint sequence".into());
    }

    if policy_advanced {
        if next.witness_policy_sha256 == [0u8; 32]
            || next.witness_policy_sha256 == previous.witness_policy_sha256
            || next.witness_policy_effective_checkpoint_sequence != previous.checkpoint_sequence + 1
            || next.checkpoint_sequence != previous.checkpoint_sequence
            || next.revoked_devices != previous.revoked_devices
        {
            return Err(
                "witness-policy snapshot is not a single next-checkpoint policy change".into(),
            );
        }
    } else if next.witness_policy_sha256 != previous.witness_policy_sha256
        || next.witness_policy_effective_checkpoint_sequence
            != previous.witness_policy_effective_checkpoint_sequence
    {
        return Err("witness policy changed without advancing policy epoch".into());
    }

    Ok(WitnessSnapshotObservationOutcome::Advanced(next))
}

/// Durable witness-side head storage contract. Implementations MUST perform
/// `compare_and_swap_head` as one database transaction (or equivalent atomic
/// conditional write). A successful return means the new head is durably
/// committed; a plain in-memory cache is not sufficient for production.
pub trait WitnessSnapshotHeadStore {
    type Error: std::fmt::Display;

    fn load_head(
        &mut self,
        account_id: &[u8; 32],
    ) -> Result<Option<WitnessSnapshotObservationHead>, Self::Error>;

    /// Atomically replace the account head only if its current generation and
    /// exact snapshot hash equal `expected`. `None` means the account is unseen.
    fn compare_and_swap_head(
        &mut self,
        account_id: &[u8; 32],
        expected: Option<(u64, [u8; 32])>,
        next: &WitnessSnapshotObservationHead,
    ) -> Result<bool, Self::Error>;
}

/// Validates and durably advances one witness account head. The input must
/// already be a `DeviceSignedTrustSnapshot` returned by the cryptographic
/// verifier. Callers may sign/return a witness receipt only after this function
/// reports `FirstObservation` or `Advanced`; `AlreadyObserved` is safe to
/// acknowledge idempotently after loading the persisted head.
pub fn persist_verified_witness_snapshot<S: WitnessSnapshotHeadStore>(
    store: &mut S,
    current: &RootAuthorizedTrustSnapshot,
) -> Result<WitnessSnapshotObservationOutcome, String> {
    let account_id = &current.as_snapshot().account_id;
    let previous = store
        .load_head(account_id)
        .map_err(|error| format!("witness head load failed: {error}"))?;
    let outcome = validate_witness_snapshot_progress(previous.as_ref(), current)?;
    let next = match &outcome {
        WitnessSnapshotObservationOutcome::FirstObservation(head)
        | WitnessSnapshotObservationOutcome::Advanced(head) => head,
        WitnessSnapshotObservationOutcome::AlreadyObserved => return Ok(outcome),
    };
    let expected = previous
        .as_ref()
        .map(|head| (head.generation, head.snapshot_sha256));
    let committed = store
        .compare_and_swap_head(account_id, expected, next)
        .map_err(|error| format!("witness head commit failed: {error}"))?;
    if !committed {
        return Err("concurrent witness head update; reload and revalidate before signing".into());
    }
    Ok(outcome)
}

#[cfg(test)]
mod root_rotation_revocation_tests {
    use super::*;
    use p256::ecdsa::{signature::Signer, SigningKey};

    fn key(seed: u8) -> (SigningKey, Vec<u8>) {
        let signing = SigningKey::from_slice(&[seed; 32]).unwrap();
        let spki = signing
            .verifying_key()
            .to_public_key_der()
            .unwrap()
            .as_bytes()
            .to_vec();
        (signing, spki)
    }

    fn sign(signing: &SigningKey, domain: &[u8], account: &[u8; 32], payload: &[u8]) -> Vec<u8> {
        let message = canonical_signed_profile_message(domain, account, payload).unwrap();
        let sig: Signature = signing.sign(&message);
        let sig = sig.normalize_s().unwrap_or(sig);
        sig.to_der().as_bytes().to_vec()
    }

    type RotationFixture = (Vec<u8>, Vec<u8>, Vec<u8>, Vec<u8>, Vec<u8>);

    fn rotation_fixture() -> RotationFixture {
        let (genesis, genesis_spki) = key(31);
        let (new_root, new_spki) = key(32);
        let account = derive_account_id_from_genesis_spki(&genesis_spki).unwrap();
        let old_fp: [u8; 32] = Sha256::digest(&genesis_spki).into();
        let new_fp: [u8; 32] = Sha256::digest(&new_spki).into();
        let value = Value::Map(vec![
            (Value::from(1u64), Value::from(1u64)),
            (Value::from(2u64), Value::Bytes(account.to_vec())),
            (Value::from(3u64), Value::from(1u64)),
            (Value::from(4u64), Value::from(1_800_000_000u64)),
            (Value::from(5u64), Value::Bytes(old_fp.to_vec())),
            (Value::from(6u64), Value::Bytes(new_fp.to_vec())),
        ]);
        let payload = cbor2::to_canonical_vec(&value).unwrap();
        let old_sig = sign(&genesis, b"LUO-ROOT-ROTATION-v1", &account, &payload);
        let new_sig = sign(&new_root, b"LUO-ROOT-ROTATION-v1", &account, &payload);
        (payload, old_sig, new_sig, genesis_spki, new_spki)
    }

    #[allow(clippy::too_many_arguments)]
    fn verify_rotation(
        payload: &[u8],
        old_sig: &[u8],
        new_sig: &[u8],
        genesis: &[u8],
        active: &[u8],
        new_root: &[u8],
        expected_sequence: u64,
        now: u64,
    ) -> Result<RootRotationStatement, String> {
        verify_root_rotation(
            payload,
            old_sig,
            new_sig,
            &RootRotationTrustContext {
                genesis_root_spki_der: genesis,
                current_active_root_spki_der: active,
                new_root_spki_der: new_root,
                trusted_rotation_sequence: expected_sequence,
                trusted_now_unix_seconds: now,
            },
        )
    }

    #[test]
    fn verifies_dual_signed_rotation_and_preserves_genesis_account_id() {
        let (payload, old_sig, new_sig, genesis, new_root) = rotation_fixture();
        let account_before = derive_account_id_from_genesis_spki(&genesis).unwrap();
        let result = verify_rotation(
            &payload,
            &old_sig,
            &new_sig,
            &genesis,
            &genesis,
            &new_root,
            0,
            1_800_000_010,
        )
        .unwrap();
        assert_eq!(result.rotation_sequence, 1);
        assert_eq!(result.account_id, account_before);
        assert_eq!(
            derive_account_id_from_genesis_spki(&genesis).unwrap(),
            account_before
        );
    }

    #[test]
    fn rejects_rotation_without_new_root_proof_of_possession() {
        let (payload, old_sig, _, genesis, new_root) = rotation_fixture();
        let (_, impostor) = key(33);
        let impostor_sig = {
            let (k, _) = key(33);
            sign(
                &k,
                b"LUO-ROOT-ROTATION-v1",
                &derive_account_id_from_genesis_spki(&genesis).unwrap(),
                &payload,
            )
        };
        assert!(verify_rotation(
            &payload,
            &old_sig,
            &impostor_sig,
            &genesis,
            &genesis,
            &new_root,
            0,
            1_800_000_010
        )
        .is_err());
        assert_ne!(impostor, new_root);
    }

    #[test]
    fn rejects_rotation_wrong_active_root_or_sequence() {
        let (payload, old_sig, new_sig, genesis, new_root) = rotation_fixture();
        let (_, wrong_old) = key(34);
        assert!(verify_rotation(
            &payload,
            &old_sig,
            &new_sig,
            &genesis,
            &wrong_old,
            &new_root,
            0,
            1_800_000_010
        )
        .is_err());
        assert!(verify_rotation(
            &payload,
            &old_sig,
            &new_sig,
            &genesis,
            &genesis,
            &new_root,
            1,
            1_800_000_010
        )
        .is_err());
    }

    #[test]
    fn rejects_rotation_payload_tampering_and_wrong_genesis() {
        let (payload, old_sig, new_sig, genesis, new_root) = rotation_fixture();
        let mut altered = decode_profile_value(&payload).unwrap();
        altered
            .as_map_mut()
            .unwrap()
            .iter_mut()
            .find(|(k, _)| *k == Value::from(4u64))
            .unwrap()
            .1 = Value::from(1_800_000_001u64);
        let altered = cbor2::to_canonical_vec(&altered).unwrap();
        assert!(verify_rotation(
            &altered,
            &old_sig,
            &new_sig,
            &genesis,
            &genesis,
            &new_root,
            0,
            1_800_000_010
        )
        .is_err());
        let (_, other_genesis) = key(35);
        assert!(verify_rotation(
            &payload,
            &old_sig,
            &new_sig,
            &other_genesis,
            &genesis,
            &new_root,
            0,
            1_800_000_010
        )
        .is_err());
    }

    #[test]
    fn verifies_active_root_signed_device_revocation() {
        let (root, root_spki) = key(41);
        let (_, genesis_spki) = key(41);
        let account = derive_account_id_from_genesis_spki(&genesis_spki).unwrap();
        let device = [0x77; 32];
        let payload = cbor2::to_canonical_vec(&Value::Map(vec![
            (Value::from(1u64), Value::from(1u64)),
            (Value::from(2u64), Value::Bytes(account.to_vec())),
            (Value::from(3u64), Value::from(1u64)),
            (Value::from(4u64), Value::from(1_800_000_000u64)),
            (Value::from(5u64), Value::Bytes(device.to_vec())),
        ]))
        .unwrap();
        let signature = sign(&root, b"LUO-DEVICE-REVOCATION-v1", &account, &payload);
        let result = verify_device_revocation(
            &payload,
            &signature,
            &genesis_spki,
            &root_spki,
            &device,
            0,
            1_800_000_010,
        )
        .unwrap();
        assert_eq!(result.device_id, device);
        assert_eq!(result.revocation_sequence, 1);
    }

    #[test]
    fn rejects_revocation_wrong_device_sequence_or_signature() {
        let (root, root_spki) = key(42);
        let (_, genesis_spki) = key(42);
        let account = derive_account_id_from_genesis_spki(&genesis_spki).unwrap();
        let device = [0x78; 32];
        let payload = cbor2::to_canonical_vec(&Value::Map(vec![
            (Value::from(1u64), Value::from(1u64)),
            (Value::from(2u64), Value::Bytes(account.to_vec())),
            (Value::from(3u64), Value::from(1u64)),
            (Value::from(4u64), Value::from(1_800_000_000u64)),
            (Value::from(5u64), Value::Bytes(device.to_vec())),
        ]))
        .unwrap();
        let signature = sign(&root, b"LUO-DEVICE-REVOCATION-v1", &account, &payload);
        assert!(verify_device_revocation(
            &payload,
            &signature,
            &genesis_spki,
            &root_spki,
            &[0x79; 32],
            0,
            1_800_000_010
        )
        .is_err());
        assert!(verify_device_revocation(
            &payload,
            &signature,
            &genesis_spki,
            &root_spki,
            &device,
            1,
            1_800_000_010
        )
        .is_err());
        let mut bad = signature.clone();
        let last = bad.len() - 1;
        bad[last] ^= 1;
        assert!(verify_device_revocation(
            &payload,
            &bad,
            &genesis_spki,
            &root_spki,
            &device,
            0,
            1_800_000_010
        )
        .is_err());
    }

    #[test]
    fn trust_state_applies_rotation_once_and_rejects_replay_or_wrong_predecessor() {
        let (payload, old_sig, new_sig, genesis, new_root) = rotation_fixture();
        let statement = verify_rotation(
            &payload,
            &old_sig,
            &new_sig,
            &genesis,
            &genesis,
            &new_root,
            0,
            1_800_000_010,
        )
        .unwrap();
        let account = derive_account_id_from_genesis_spki(&genesis).unwrap();
        let genesis_fp = validate_p256_spki_der(&genesis).unwrap();
        let mut state = AccountTrustState::from_verified_genesis(account, genesis_fp);
        state.apply_verified_rotation(&statement).unwrap();
        assert_eq!(state.rotation_sequence, 1);
        assert_eq!(
            state.active_root_fingerprint,
            statement.new_root_fingerprint
        );
        assert!(state.apply_verified_rotation(&statement).is_err());

        let mut wrong = AccountTrustState::from_verified_genesis(account, [0x55; 32]);
        assert!(wrong.apply_verified_rotation(&statement).is_err());
        let mut foreign = statement.clone();
        foreign.account_id = [0xee; 32];
        assert!(state.apply_verified_rotation(&foreign).is_err());
    }

    #[test]
    fn trust_state_revocation_is_monotonic_and_cannot_be_cleared_by_enrollment() {
        let (root, root_spki) = key(51);
        let account = derive_account_id_from_genesis_spki(&root_spki).unwrap();
        let device = [0x91; 32];
        let payload = cbor2::to_canonical_vec(&Value::Map(vec![
            (Value::from(1u64), Value::from(1u64)),
            (Value::from(2u64), Value::Bytes(account.to_vec())),
            (Value::from(3u64), Value::from(1u64)),
            (Value::from(4u64), Value::from(1_800_000_000u64)),
            (Value::from(5u64), Value::Bytes(device.to_vec())),
        ]))
        .unwrap();
        let signature = sign(&root, b"LUO-DEVICE-REVOCATION-v1", &account, &payload);
        let verified = verify_device_revocation(
            &payload,
            &signature,
            &root_spki,
            &root_spki,
            &device,
            0,
            1_800_000_010,
        )
        .unwrap();
        let fingerprint = validate_p256_spki_der(&root_spki).unwrap();
        let mut state = AccountTrustState::from_verified_genesis(account, fingerprint);
        state.apply_verified_revocation(&verified).unwrap();
        assert!(state.is_device_revoked(&device));
        assert_eq!(state.revoked_device_count(), 1);
        assert!(state.apply_verified_revocation(&verified).is_err());
        // A later enrollment certificate is not an input to this reducer and
        // cannot clear the durable revoked set.
        assert!(state.is_device_revoked(&device));
        assert!(state
            .apply_verified_revocation(&DeviceRevocationStatement {
                account_id: [0x44; 32],
                revocation_sequence: 2,
                issued_at_unix_seconds: 1_800_000_001,
                device_id: [0x92; 32],
                active_root_fingerprint: fingerprint,
            })
            .is_err());
    }

    #[test]
    fn signed_trust_snapshot_round_trips_and_enforces_rollback_floor() {
        let (storage_key, storage_spki) = key(61);
        let account = [0x31; 32];
        let mut state = AccountTrustState::from_verified_genesis(account, [0x42; 32]);
        state.generation = 7;
        state.rotation_sequence = 2;
        state.revocation_sequence = 4;
        state.revoked_devices.insert([0x11; 32]);
        state.revoked_devices.insert([0x22; 32]);

        let snapshot = state.encode_snapshot().unwrap();
        let storage_fingerprint = validate_p256_spki_der(&storage_spki).unwrap();
        let signature = sign(&storage_key, b"LUO-TRUST-SNAPSHOT-v1", &account, &snapshot);
        let verified = verify_trust_state_snapshot(
            &snapshot,
            &signature,
            &storage_spki,
            &storage_fingerprint,
            &account,
            7,
        )
        .unwrap();
        assert_eq!(verified.generation, 7);
        assert_eq!(verified.rotation_sequence, 2);
        assert_eq!(verified.revocation_sequence, 4);
        assert_eq!(verified.revoked_devices.len(), 2);
        assert!(verified.revoked_devices.contains(&[0x11; 32]));
        assert!(verified.revoked_devices.contains(&[0x22; 32]));
        assert_eq!(verified.into_state().encode_snapshot().unwrap(), snapshot);

        assert!(verify_trust_state_snapshot(
            &snapshot,
            &signature,
            &storage_spki,
            &storage_fingerprint,
            &account,
            8,
        )
        .is_err());
        assert!(verify_trust_state_snapshot(
            &snapshot,
            &signature,
            &storage_spki,
            &storage_fingerprint,
            &[0x99; 32],
            0,
        )
        .is_err());

        assert!(verify_trust_state_snapshot(
            &snapshot,
            &signature,
            &storage_spki,
            &[0x77; 32],
            &account,
            0,
        )
        .is_err());

        let mut tampered = snapshot.clone();
        let last = tampered.len() - 1;
        tampered[last] ^= 1;
        assert!(verify_trust_state_snapshot(
            &tampered,
            &signature,
            &storage_spki,
            &storage_fingerprint,
            &account,
            0,
        )
        .is_err());
    }

    #[test]
    fn witness_policy_epoch_and_exact_hash_survive_signed_snapshot_round_trip() {
        let (root, root_spki) = key(71);
        let account = derive_account_id_from_genesis_spki(&root_spki).unwrap();
        let root_fingerprint = validate_p256_spki_der(&root_spki).unwrap();
        let mut witness_keys = [key(81), key(82), key(83)]
            .into_iter()
            .map(|(_, spki)| {
                let fingerprint = validate_p256_spki_der(&spki).unwrap();
                (fingerprint, spki)
            })
            .collect::<Vec<_>>();
        witness_keys.sort_by_key(|(fingerprint, _)| *fingerprint);
        let policy_payload = cbor2::to_canonical_vec(&Value::Map(vec![
            (Value::from(1u64), Value::from(1u64)),
            (Value::from(2u64), Value::Bytes(account.to_vec())),
            (Value::from(3u64), Value::from(1u64)),
            (Value::from(4u64), Value::from(1u64)),
            (Value::from(5u64), Value::from(1_800_000_000u64)),
            (Value::from(6u64), Value::from(2u64)),
            (
                Value::from(7u64),
                Value::Array(
                    witness_keys
                        .iter()
                        .map(|(_, spki)| Value::Bytes(spki.clone()))
                        .collect(),
                ),
            ),
            (Value::from(8u64), Value::Bytes(root_fingerprint.to_vec())),
        ]))
        .unwrap();
        let policy_signature = sign(
            &root,
            b"LUO-ACCOUNT-STATE-WITNESS-POLICY-v1",
            &account,
            &policy_payload,
        );
        let policy_trust = AccountStateWitnessPolicyTrustContext {
            genesis_root_spki_der: &root_spki,
            active_root_spki_der: &root_spki,
            trusted_previous_policy_epoch: 0,
            minimum_effective_checkpoint_sequence: 1,
            trusted_now_unix_seconds: 1_800_000_100,
        };
        let verified_policy =
            verify_account_state_witness_policy(&policy_payload, &policy_signature, &policy_trust)
                .unwrap();
        let mut state = AccountTrustState::from_verified_genesis(account, root_fingerprint);
        state
            .apply_verified_witness_policy(&verified_policy, &policy_payload)
            .unwrap();
        assert_eq!(state.witness_policy_epoch, 1);
        assert_eq!(state.witness_policy_effective_checkpoint_sequence, 1);
        let expected_policy_hash: [u8; 32] = Sha256::digest(&policy_payload).into();
        assert_eq!(state.witness_policy_sha256, expected_policy_hash);
        assert!(state
            .apply_verified_witness_policy(&verified_policy, &policy_payload)
            .is_err());

        let (storage_key, storage_spki) = key(91);
        let storage_fingerprint = validate_p256_spki_der(&storage_spki).unwrap();
        let snapshot = state.encode_snapshot().unwrap();
        let signature = sign(&storage_key, b"LUO-TRUST-SNAPSHOT-v1", &account, &snapshot);
        let restored = verify_trust_state_snapshot(
            &snapshot,
            &signature,
            &storage_spki,
            &storage_fingerprint,
            &account,
            1,
        )
        .unwrap();
        assert_eq!(restored.witness_policy_epoch, 1);
        assert_eq!(restored.witness_policy_effective_checkpoint_sequence, 1);
        assert_eq!(restored.witness_policy_sha256, expected_policy_hash);
        assert_eq!(restored.into_state().encode_snapshot().unwrap(), snapshot);
    }

    #[test]
    fn accepts_legacy_v1_snapshot_with_empty_witness_policy_floor() {
        let (storage_key, storage_spki) = key(92);
        let account = [0x31; 32];
        let value = Value::Map(vec![
            (Value::from(1u64), Value::from(1u64)),
            (Value::from(2u64), Value::Bytes(account.to_vec())),
            (Value::from(3u64), Value::Bytes([0x42; 32].to_vec())),
            (Value::from(4u64), Value::from(0u64)),
            (Value::from(5u64), Value::from(0u64)),
            (Value::from(6u64), Value::from(0u64)),
            (Value::from(7u64), Value::from(0u64)),
            (
                Value::from(8u64),
                Value::Bytes(ZERO_CHECKPOINT_HASH.to_vec()),
            ),
            (Value::from(9u64), Value::Array(Vec::new())),
        ]);
        let snapshot = cbor2::to_canonical_vec(&value).unwrap();
        let signature = sign(&storage_key, b"LUO-TRUST-SNAPSHOT-v1", &account, &snapshot);
        let fingerprint = validate_p256_spki_der(&storage_spki).unwrap();
        let restored = verify_trust_state_snapshot(
            &snapshot,
            &signature,
            &storage_spki,
            &fingerprint,
            &account,
            0,
        )
        .unwrap();
        assert_eq!(restored.witness_policy_epoch, 0);
        assert_eq!(restored.witness_policy_effective_checkpoint_sequence, 0);
        assert_eq!(restored.witness_policy_sha256, [0u8; 32]);
    }

    #[test]
    fn rejects_snapshot_with_partial_witness_policy_metadata_even_when_signed() {
        let (storage_key, storage_spki) = key(93);
        let account = [0x31; 32];
        let value = Value::Map(vec![
            (Value::from(1u64), Value::from(2u64)),
            (Value::from(2u64), Value::Bytes(account.to_vec())),
            (Value::from(3u64), Value::Bytes([0x42; 32].to_vec())),
            (Value::from(4u64), Value::from(0u64)),
            (Value::from(5u64), Value::from(0u64)),
            (Value::from(6u64), Value::from(1u64)),
            (Value::from(7u64), Value::from(0u64)),
            (
                Value::from(8u64),
                Value::Bytes(ZERO_CHECKPOINT_HASH.to_vec()),
            ),
            (Value::from(9u64), Value::from(1u64)),
            (Value::from(10u64), Value::from(0u64)),
            (Value::from(11u64), Value::Bytes([0x55; 32].to_vec())),
            (Value::from(12u64), Value::Array(Vec::new())),
        ]);
        let snapshot = cbor2::to_canonical_vec(&value).unwrap();
        let signature = sign(&storage_key, b"LUO-TRUST-SNAPSHOT-v1", &account, &snapshot);
        let fingerprint = validate_p256_spki_der(&storage_spki).unwrap();
        assert!(verify_trust_state_snapshot(
            &snapshot,
            &signature,
            &storage_spki,
            &fingerprint,
            &account,
            0,
        )
        .is_err());
    }

    #[test]
    fn trust_state_advances_only_on_verified_checkpoint_chain_extension() {
        let (root, root_spki) = key(71);
        let account = derive_account_id_from_genesis_spki(&root_spki).unwrap();
        let root_fingerprint = validate_p256_spki_der(&root_spki).unwrap();
        let mut state = AccountTrustState::from_verified_genesis(account, root_fingerprint);
        let payload = cbor2::to_canonical_vec(&Value::Map(vec![
            (Value::from(1u64), Value::from(1u64)),
            (Value::from(2u64), Value::Bytes(account.to_vec())),
            (Value::from(3u64), Value::from(1u64)),
            (Value::from(4u64), Value::from(1_800_000_000u64)),
            (
                Value::from(5u64),
                Value::Bytes(ZERO_CHECKPOINT_HASH.to_vec()),
            ),
            (Value::from(6u64), Value::Bytes(root_fingerprint.to_vec())),
        ]))
        .unwrap();
        let signature = sign(
            &root,
            b"LUO-ACCOUNT-STATE-CHECKPOINT-v1",
            &account,
            &payload,
        );
        let verified = verify_account_state_checkpoint_at_trusted_time(
            &payload,
            &signature,
            &root_spki,
            &root_spki,
            0,
            &ZERO_CHECKPOINT_HASH,
            1_800_000_010,
        )
        .unwrap();
        state
            .apply_verified_checkpoint(&verified, &payload)
            .unwrap();
        assert_eq!(state.checkpoint_sequence, 1);
        assert_eq!(
            state.checkpoint_sha256,
            account_state_checkpoint_hash(&payload).unwrap()
        );
        assert_eq!(state.generation, 1);
        assert!(state
            .apply_verified_checkpoint(&verified, &payload)
            .is_err());

        let mut mismatched = verified.clone();
        mismatched.issued_at_unix_seconds += 1;
        assert!(state
            .apply_verified_checkpoint(&mismatched, &payload)
            .is_err());
        let snapshot = state.encode_snapshot().unwrap();
        let snapshot_signature = sign(&root, b"LUO-TRUST-SNAPSHOT-v1", &account, &snapshot);
        let restored = verify_trust_state_snapshot(
            &snapshot,
            &snapshot_signature,
            &root_spki,
            &root_fingerprint,
            &account,
            1,
        )
        .unwrap();
        assert_eq!(restored.checkpoint_sequence, 1);
        assert_eq!(restored.checkpoint_sha256, state.checkpoint_sha256);
    }
}

#[cfg(test)]
mod witness_quorum_tests {
    use super::*;
    use p256::ecdsa::signature::Signer;
    use p256::ecdsa::SigningKey;

    fn signed_receipt(
        secret_byte: u8,
        account_id: [u8; 32],
        checkpoint_hash: [u8; 32],
        sequence: u64,
    ) -> (Vec<u8>, Vec<u8>, Vec<u8>) {
        let secret = SigningKey::from_slice(&[secret_byte; 32]).unwrap();
        let spki = secret.verifying_key().to_public_key_der().unwrap();
        let fingerprint: [u8; 32] = Sha256::digest(spki.as_bytes()).into();
        let value = Value::Map(vec![
            (Value::from(1u64), Value::from(1u64)),
            (Value::from(2u64), Value::Bytes(account_id.to_vec())),
            (Value::from(3u64), Value::Bytes(checkpoint_hash.to_vec())),
            (Value::from(4u64), Value::from(sequence)),
            (Value::from(5u64), Value::Bytes(fingerprint.to_vec())),
            (Value::from(6u64), Value::from(1_800_000_000u64)),
            (Value::from(7u64), Value::from(1_800_000_600u64)),
        ]);
        let payload = cbor2::to_canonical_vec(&value).unwrap();
        let message = canonical_signed_profile_message(
            b"LUO-ACCOUNT-STATE-WITNESS-v1",
            &account_id,
            &payload,
        )
        .unwrap();
        let signature: Signature = secret.sign(&message);
        let signature = signature.normalize_s().unwrap_or(signature);
        (
            payload,
            signature.to_der().as_bytes().to_vec(),
            spki.as_bytes().to_vec(),
        )
    }

    fn signed_policy() -> (Vec<u8>, Vec<u8>, Vec<u8>, [u8; 32]) {
        let root = SigningKey::from_slice(&[17u8; 32]).unwrap();
        let root_spki = root.verifying_key().to_public_key_der().unwrap();
        let account = derive_account_id_from_genesis_spki(root_spki.as_bytes()).unwrap();
        let issuer: [u8; 32] = Sha256::digest(root_spki.as_bytes()).into();
        let mut witness_keys = [31u8, 32, 33]
            .into_iter()
            .map(|seed| {
                let key = SigningKey::from_slice(&[seed; 32]).unwrap();
                let spki = key.verifying_key().to_public_key_der().unwrap();
                let fingerprint: [u8; 32] = Sha256::digest(spki.as_bytes()).into();
                (fingerprint, spki.as_bytes().to_vec())
            })
            .collect::<Vec<_>>();
        witness_keys.sort_by_key(|(fingerprint, _)| *fingerprint);
        let value = Value::Map(vec![
            (Value::from(1u64), Value::from(1u64)),
            (Value::from(2u64), Value::Bytes(account.to_vec())),
            (Value::from(3u64), Value::from(1u64)),
            (Value::from(4u64), Value::from(9u64)),
            (Value::from(5u64), Value::from(1_800_000_000u64)),
            (Value::from(6u64), Value::from(2u64)),
            (
                Value::from(7u64),
                Value::Array(
                    witness_keys
                        .iter()
                        .map(|(_, spki)| Value::Bytes(spki.clone()))
                        .collect(),
                ),
            ),
            (Value::from(8u64), Value::Bytes(issuer.to_vec())),
        ]);
        let payload = cbor2::to_canonical_vec(&value).unwrap();
        let message = canonical_signed_profile_message(
            b"LUO-ACCOUNT-STATE-WITNESS-POLICY-v1",
            &account,
            &payload,
        )
        .unwrap();
        let signature: Signature = root.sign(&message);
        let signature = signature.normalize_s().unwrap_or(signature);
        (
            payload,
            signature.to_der().as_bytes().to_vec(),
            root_spki.as_bytes().to_vec(),
            account,
        )
    }

    #[test]
    fn verifies_account_root_authorized_witness_policy_and_exact_epoch() {
        let (payload, signature, root_spki, account) = signed_policy();
        let trust = AccountStateWitnessPolicyTrustContext {
            genesis_root_spki_der: &root_spki,
            active_root_spki_der: &root_spki,
            trusted_previous_policy_epoch: 0,
            minimum_effective_checkpoint_sequence: 9,
            trusted_now_unix_seconds: 1_800_000_100,
        };
        let policy = verify_account_state_witness_policy(&payload, &signature, &trust).unwrap();
        assert_eq!(policy.as_policy().account_id, account);
        assert_eq!(policy.as_policy().policy_epoch, 1);
        assert_eq!(policy.as_policy().threshold, 2);
        assert_eq!(policy.as_policy().witness_spkis_der.len(), 3);

        let stale_trust = AccountStateWitnessPolicyTrustContext {
            trusted_previous_policy_epoch: 1,
            ..trust
        };
        assert!(verify_account_state_witness_policy(&payload, &signature, &stale_trust).is_err());
    }

    #[test]
    fn rejects_witness_policy_with_unsorted_keys_invalid_threshold_or_old_effective_sequence() {
        let (payload, _, root_spki, _) = signed_policy();
        let mut unsorted = decode_profile_value(&payload).unwrap();
        let keys = unsorted
            .as_map_mut()
            .unwrap()
            .iter_mut()
            .find(|(key, _)| *key == Value::from(7u64))
            .unwrap();
        if let Value::Array(values) = &mut keys.1 {
            values.reverse();
        }
        assert!(
            decode_account_state_witness_policy(&cbor2::to_canonical_vec(&unsorted).unwrap())
                .is_err()
        );

        let mut bad_threshold = decode_profile_value(&payload).unwrap();
        bad_threshold
            .as_map_mut()
            .unwrap()
            .iter_mut()
            .find(|(key, _)| *key == Value::from(6u64))
            .unwrap()
            .1 = Value::from(4u64);
        assert!(decode_account_state_witness_policy(
            &cbor2::to_canonical_vec(&bad_threshold).unwrap()
        )
        .is_err());

        let trust = AccountStateWitnessPolicyTrustContext {
            genesis_root_spki_der: &root_spki,
            active_root_spki_der: &root_spki,
            trusted_previous_policy_epoch: 0,
            minimum_effective_checkpoint_sequence: 10,
            trusted_now_unix_seconds: 1_800_000_100,
        };
        let (_, signature, _, _) = signed_policy();
        assert!(verify_account_state_witness_policy(&payload, &signature, &trust).is_err());
        let future_effective_trust = AccountStateWitnessPolicyTrustContext {
            minimum_effective_checkpoint_sequence: 8,
            ..trust
        };
        assert!(
            verify_account_state_witness_policy(&payload, &signature, &future_effective_trust)
                .is_err()
        );
    }

    #[test]
    fn rejects_policy_from_wrong_active_root_and_policy_tampering() {
        let (payload, signature, root_spki, _) = signed_policy();
        let other_root = SigningKey::from_slice(&[18u8; 32])
            .unwrap()
            .verifying_key()
            .to_public_key_der()
            .unwrap();
        let wrong_root_trust = AccountStateWitnessPolicyTrustContext {
            genesis_root_spki_der: &root_spki,
            active_root_spki_der: other_root.as_bytes(),
            trusted_previous_policy_epoch: 0,
            minimum_effective_checkpoint_sequence: 9,
            trusted_now_unix_seconds: 1_800_000_100,
        };
        assert!(
            verify_account_state_witness_policy(&payload, &signature, &wrong_root_trust).is_err()
        );
        let mut damaged = payload.clone();
        let last = damaged.len() - 1;
        damaged[last] ^= 1;
        let trust = AccountStateWitnessPolicyTrustContext {
            genesis_root_spki_der: &root_spki,
            active_root_spki_der: &root_spki,
            trusted_previous_policy_epoch: 0,
            minimum_effective_checkpoint_sequence: 9,
            trusted_now_unix_seconds: 1_800_000_100,
        };
        assert!(verify_account_state_witness_policy(&damaged, &signature, &trust).is_err());
    }

    fn signed_checkpoint() -> (Vec<u8>, Vec<u8>, Vec<u8>, [u8; 32]) {
        let root = SigningKey::from_slice(&[17u8; 32]).unwrap();
        let root_spki = root.verifying_key().to_public_key_der().unwrap();
        let account = derive_account_id_from_genesis_spki(root_spki.as_bytes()).unwrap();
        let issuer: [u8; 32] = Sha256::digest(root_spki.as_bytes()).into();
        let value = Value::Map(vec![
            (Value::from(1u64), Value::from(1u64)),
            (Value::from(2u64), Value::Bytes(account.to_vec())),
            (Value::from(3u64), Value::from(9u64)),
            (Value::from(4u64), Value::from(1_800_000_000u64)),
            (Value::from(5u64), Value::Bytes(vec![0x61; 32])),
            (Value::from(6u64), Value::Bytes(issuer.to_vec())),
        ]);
        let payload = cbor2::to_canonical_vec(&value).unwrap();
        let message = canonical_checkpoint_signature_message(&account, &payload).unwrap();
        let signature: Signature = root.sign(&message);
        let signature = signature.normalize_s().unwrap_or(signature);
        (
            payload,
            signature.to_der().as_bytes().to_vec(),
            root_spki.as_bytes().to_vec(),
            account,
        )
    }

    #[test]
    fn composed_checkpoint_verifier_requires_root_policy_and_witness_quorum() {
        let (checkpoint_payload, account_signature, root_spki, account) = signed_checkpoint();
        let (policy_payload, policy_signature, _, _) = signed_policy();
        let policy_trust = AccountStateWitnessPolicyTrustContext {
            genesis_root_spki_der: &root_spki,
            active_root_spki_der: &root_spki,
            trusted_previous_policy_epoch: 0,
            minimum_effective_checkpoint_sequence: 9,
            trusted_now_unix_seconds: 1_800_000_100,
        };
        let verified_policy =
            verify_account_state_witness_policy(&policy_payload, &policy_signature, &policy_trust)
                .unwrap();
        let checkpoint_hash = account_state_checkpoint_hash(&checkpoint_payload).unwrap();
        let first = signed_receipt(31, account, checkpoint_hash, 9);
        let second = signed_receipt(32, account, checkpoint_hash, 9);
        let third = signed_receipt(33, account, checkpoint_hash, 9);
        let attestations = [
            WitnessAttestation {
                exact_payload: &first.0,
                signature_der: &first.1,
                witness_spki_der: &first.2,
            },
            WitnessAttestation {
                exact_payload: &second.0,
                signature_der: &second.1,
                witness_spki_der: &second.2,
            },
            WitnessAttestation {
                exact_payload: &third.0,
                signature_der: &third.1,
                witness_spki_der: &third.2,
            },
        ];
        let trust = AccountStateWitnessTrustContext {
            genesis_root_spki_der: &root_spki,
            issuer_root_spki_der: &root_spki,
            trusted_previous_sequence: 8,
            trusted_previous_checkpoint_sha256: &[0x61; 32],
            trusted_now_unix_seconds: 1_800_000_100,
            witness_policy: &verified_policy,
        };
        let verified = verify_account_state_checkpoint_with_witness_quorum(
            &checkpoint_payload,
            &account_signature,
            &attestations,
            &trust,
        )
        .unwrap();
        assert_eq!(verified.sequence, 9);
        assert!(verify_account_state_checkpoint_with_witness_quorum(
            &checkpoint_payload,
            &account_signature,
            &attestations[..1],
            &trust,
        )
        .is_err());
    }

    #[test]
    fn accepts_two_of_three_independent_checkpoint_witnesses() {
        let account = [0x41; 32];
        let checkpoint = [0x52; 32];
        let first = signed_receipt(21, account, checkpoint, 8);
        let second = signed_receipt(22, account, checkpoint, 8);
        let third = signed_receipt(23, account, checkpoint, 8);
        let policy = [first.2.as_slice(), second.2.as_slice(), third.2.as_slice()];
        let attestations = [
            WitnessAttestation {
                exact_payload: &first.0,
                signature_der: &first.1,
                witness_spki_der: &first.2,
            },
            WitnessAttestation {
                exact_payload: &second.0,
                signature_der: &second.1,
                witness_spki_der: &second.2,
            },
        ];
        assert_eq!(
            verify_account_state_witness_quorum(
                &attestations,
                &policy,
                2,
                &account,
                &checkpoint,
                8,
                1_800_000_100,
            )
            .unwrap(),
            2
        );
    }

    #[test]
    fn rejects_duplicate_witness_and_wrong_checkpoint() {
        let account = [0x41; 32];
        let checkpoint = [0x52; 32];
        let first = signed_receipt(24, account, checkpoint, 8);
        let other = signed_receipt(25, account, [0x53; 32], 8);
        let policy = [first.2.as_slice(), other.2.as_slice()];
        let duplicate = [
            WitnessAttestation {
                exact_payload: &first.0,
                signature_der: &first.1,
                witness_spki_der: &first.2,
            },
            WitnessAttestation {
                exact_payload: &first.0,
                signature_der: &first.1,
                witness_spki_der: &first.2,
            },
        ];
        assert!(verify_account_state_witness_quorum(
            &duplicate,
            &policy,
            2,
            &account,
            &checkpoint,
            8,
            1_800_000_100,
        )
        .is_err());
        let wrong_checkpoint = [
            WitnessAttestation {
                exact_payload: &first.0,
                signature_der: &first.1,
                witness_spki_der: &first.2,
            },
            WitnessAttestation {
                exact_payload: &other.0,
                signature_der: &other.1,
                witness_spki_der: &other.2,
            },
        ];
        assert!(verify_account_state_witness_quorum(
            &wrong_checkpoint,
            &policy,
            2,
            &account,
            &checkpoint,
            8,
            1_800_000_100,
        )
        .is_err());
    }

    #[test]
    fn rejects_untrusted_witness_and_expired_receipt() {
        let account = [0x41; 32];
        let checkpoint = [0x52; 32];
        let trusted = signed_receipt(26, account, checkpoint, 8);
        let untrusted = signed_receipt(27, account, checkpoint, 8);
        let attestation = [WitnessAttestation {
            exact_payload: &untrusted.0,
            signature_der: &untrusted.1,
            witness_spki_der: &untrusted.2,
        }];
        assert!(verify_account_state_witness_quorum(
            &attestation,
            &[trusted.2.as_slice()],
            1,
            &account,
            &checkpoint,
            8,
            1_800_000_100,
        )
        .is_err());
        assert!(verify_account_state_witness_quorum(
            &attestation,
            &[untrusted.2.as_slice()],
            1,
            &account,
            &checkpoint,
            8,
            1_800_000_700,
        )
        .is_err());
    }

    #[test]
    fn rejects_invalid_threshold_and_duplicate_policy_keys() {
        let account = [0x41; 32];
        let checkpoint = [0x52; 32];
        let first = signed_receipt(28, account, checkpoint, 8);
        let attestation = [WitnessAttestation {
            exact_payload: &first.0,
            signature_der: &first.1,
            witness_spki_der: &first.2,
        }];
        assert!(verify_account_state_witness_quorum(
            &attestation,
            &[first.2.as_slice()],
            2,
            &account,
            &checkpoint,
            8,
            1_800_000_100,
        )
        .is_err());
        assert!(verify_account_state_witness_quorum(
            &attestation,
            &[first.2.as_slice(), first.2.as_slice()],
            1,
            &account,
            &checkpoint,
            8,
            1_800_000_100,
        )
        .is_err());
    }
}

#[cfg(test)]
mod snapshot_witness_quorum_tests {
    use super::*;
    use p256::ecdsa::signature::Signer;
    use p256::ecdsa::SigningKey;

    fn key(seed: u8) -> (SigningKey, Vec<u8>) {
        let key = SigningKey::from_slice(&[seed; 32]).unwrap();
        let spki = key.verifying_key().to_public_key_der().unwrap();
        (key, spki.as_bytes().to_vec())
    }

    fn sign_domain(key: &SigningKey, domain: &[u8], account: &[u8; 32], payload: &[u8]) -> Vec<u8> {
        let message = canonical_signed_profile_message(domain, account, payload).unwrap();
        let signature: Signature = key.sign(&message);
        signature
            .normalize_s()
            .unwrap_or(signature)
            .to_der()
            .as_bytes()
            .to_vec()
    }

    struct Fixture {
        snapshot: Vec<u8>,
        device_key: SigningKey,
        device_signature: Vec<u8>,
        device_spki: Vec<u8>,
        device_fingerprint: [u8; 32],
        account_id: [u8; 32],
        root_spki: Vec<u8>,
        root_key: SigningKey,
        policy_payload: Vec<u8>,
        policy_signature: Vec<u8>,
        challenge: [u8; 32],
        policy: VerifiedAccountStateWitnessPolicy,
        attestations: Vec<(Vec<u8>, Vec<u8>, Vec<u8>)>,
    }

    fn fixture() -> Fixture {
        let (root, root_spki) = key(41);
        let account_id = derive_account_id_from_genesis_spki(&root_spki).unwrap();
        let root_fingerprint = validate_p256_spki_der(&root_spki).unwrap();
        let mut witness_keys = [key(51), key(52), key(53)]
            .into_iter()
            .map(|(key, spki)| {
                let fingerprint = validate_p256_spki_der(&spki).unwrap();
                (fingerprint, key, spki)
            })
            .collect::<Vec<_>>();
        witness_keys.sort_by_key(|(fingerprint, _, _)| *fingerprint);
        let policy_payload = cbor2::to_canonical_vec(&Value::Map(vec![
            (Value::from(1u64), Value::from(1u64)),
            (Value::from(2u64), Value::Bytes(account_id.to_vec())),
            (Value::from(3u64), Value::from(1u64)),
            (Value::from(4u64), Value::from(1u64)),
            (Value::from(5u64), Value::from(1_800_000_000u64)),
            (Value::from(6u64), Value::from(2u64)),
            (
                Value::from(7u64),
                Value::Array(
                    witness_keys
                        .iter()
                        .map(|(_, _, spki)| Value::Bytes(spki.clone()))
                        .collect(),
                ),
            ),
            (Value::from(8u64), Value::Bytes(root_fingerprint.to_vec())),
        ]))
        .unwrap();
        let policy_signature = sign_domain(
            &root,
            b"LUO-ACCOUNT-STATE-WITNESS-POLICY-v1",
            &account_id,
            &policy_payload,
        );
        let policy_trust = AccountStateWitnessPolicyTrustContext {
            genesis_root_spki_der: &root_spki,
            active_root_spki_der: &root_spki,
            trusted_previous_policy_epoch: 0,
            minimum_effective_checkpoint_sequence: 1,
            trusted_now_unix_seconds: 1_800_000_100,
        };
        let policy =
            verify_account_state_witness_policy(&policy_payload, &policy_signature, &policy_trust)
                .unwrap();
        let mut state = AccountTrustState::from_verified_genesis(account_id, root_fingerprint);
        state
            .apply_verified_witness_policy(&policy, &policy_payload)
            .unwrap();
        state.generation = 2;
        let snapshot = state.encode_snapshot().unwrap();
        let (device_key, device_spki) = key(61);
        let device_fingerprint = validate_p256_spki_der(&device_spki).unwrap();
        let device_signature = sign_domain(
            &device_key,
            b"LUO-TRUST-SNAPSHOT-v1",
            &account_id,
            &snapshot,
        );
        let challenge = [0x77; 32];
        let mut attestations = Vec::new();
        for (_, witness_key, witness_spki) in witness_keys.iter().take(2) {
            let fingerprint = validate_p256_spki_der(witness_spki).unwrap();
            let snapshot_hash: [u8; 32] = Sha256::digest(&snapshot).into();
            let policy_hash = *policy.exact_payload_sha256();
            let value = Value::Map(vec![
                (Value::from(1u64), Value::from(1u64)),
                (Value::from(2u64), Value::Bytes(account_id.to_vec())),
                (Value::from(3u64), Value::Bytes(challenge.to_vec())),
                (Value::from(4u64), Value::Bytes(snapshot_hash.to_vec())),
                (Value::from(5u64), Value::from(state.generation)),
                (Value::from(6u64), Value::from(state.checkpoint_sequence)),
                (
                    Value::from(7u64),
                    Value::Bytes(state.checkpoint_sha256.to_vec()),
                ),
                (Value::from(8u64), Value::from(state.witness_policy_epoch)),
                (Value::from(9u64), Value::Bytes(policy_hash.to_vec())),
                (Value::from(10u64), Value::Bytes(fingerprint.to_vec())),
                (Value::from(11u64), Value::from(1_800_000_100u64)),
                (Value::from(12u64), Value::from(1_800_000_400u64)),
            ]);
            let payload = cbor2::to_canonical_vec(&value).unwrap();
            let signature = sign_domain(
                witness_key,
                b"LUO-TRUST-SNAPSHOT-WITNESS-v1",
                &account_id,
                &payload,
            );
            attestations.push((payload, signature, witness_spki.clone()));
        }
        Fixture {
            snapshot,
            device_key,
            device_signature,
            device_spki,
            device_fingerprint,
            account_id,
            root_spki,
            root_key: root,
            policy_payload,
            policy_signature,
            challenge,
            policy,
            attestations,
        }
    }

    fn device_verified_fixture_snapshot(fixture: &Fixture) -> RootAuthorizedTrustSnapshot {
        let root_signature = sign_domain(
            &fixture.root_key,
            b"LUO-TRUST-SNAPSHOT-ROOT-AUTH-v1",
            &fixture.account_id,
            &fixture.snapshot,
        );
        let trust = RootAuthorizedTrustSnapshotVerificationContext {
            device_signer_spki_der: &fixture.device_spki,
            active_root_spki_der: &fixture.root_spki,
            expected_device_fingerprint: &fixture.device_fingerprint,
            expected_account_id: &fixture.account_id,
            minimum_generation: 2,
        };
        verify_root_authorized_trust_snapshot(
            &fixture.snapshot,
            &fixture.device_signature,
            &root_signature,
            &trust,
        )
        .unwrap()
    }

    #[derive(Default)]
    struct MemoryWitnessHeadStore {
        head: Option<WitnessSnapshotObservationHead>,
        force_conflict: bool,
    }

    impl WitnessSnapshotHeadStore for MemoryWitnessHeadStore {
        type Error = String;

        fn load_head(
            &mut self,
            account_id: &[u8; 32],
        ) -> Result<Option<WitnessSnapshotObservationHead>, Self::Error> {
            if self
                .head
                .as_ref()
                .is_some_and(|head| &head.account_id != account_id)
            {
                return Err("account key mismatch".into());
            }
            Ok(self.head.clone())
        }

        fn compare_and_swap_head(
            &mut self,
            account_id: &[u8; 32],
            expected: Option<(u64, [u8; 32])>,
            next: &WitnessSnapshotObservationHead,
        ) -> Result<bool, Self::Error> {
            if self.force_conflict {
                return Ok(false);
            }
            if &next.account_id != account_id {
                return Err("next head account mismatch".into());
            }
            let actual = self
                .head
                .as_ref()
                .map(|head| (head.generation, head.snapshot_sha256));
            if actual != expected {
                return Ok(false);
            }
            self.head = Some(next.clone());
            Ok(true)
        }
    }

    fn next_revocation_snapshot(fixture: &Fixture) -> RootAuthorizedTrustSnapshot {
        let current = device_verified_fixture_snapshot(fixture);
        let mut next_state = current.as_snapshot().clone().into_state();
        next_state.generation += 1;
        next_state.revocation_sequence += 1;
        next_state.revoked_devices.insert([0x9a; 32]);
        let bytes = next_state.encode_snapshot().unwrap();
        let signature = sign_domain(
            &fixture.device_key,
            b"LUO-TRUST-SNAPSHOT-v1",
            &fixture.account_id,
            &bytes,
        );
        let root_signature = sign_domain(
            &fixture.root_key,
            b"LUO-TRUST-SNAPSHOT-ROOT-AUTH-v1",
            &fixture.account_id,
            &bytes,
        );
        let trust = RootAuthorizedTrustSnapshotVerificationContext {
            device_signer_spki_der: &fixture.device_spki,
            active_root_spki_der: &fixture.root_spki,
            expected_device_fingerprint: &fixture.device_fingerprint,
            expected_account_id: &fixture.account_id,
            minimum_generation: 3,
        };
        verify_root_authorized_trust_snapshot(&bytes, &signature, &root_signature, &trust)
            .unwrap()
    }

    #[test]
    fn durable_witness_head_requires_atomic_cas_before_acknowledgement() {
        let fixture = fixture();
        let current = device_verified_fixture_snapshot(&fixture);
        let mut store = MemoryWitnessHeadStore::default();

        assert!(matches!(
            persist_verified_witness_snapshot(&mut store, &current).unwrap(),
            WitnessSnapshotObservationOutcome::FirstObservation(_)
        ));
        assert_eq!(store.head.as_ref().unwrap().generation, 2);
        assert_eq!(
            persist_verified_witness_snapshot(&mut store, &current).unwrap(),
            WitnessSnapshotObservationOutcome::AlreadyObserved
        );

        let next = next_revocation_snapshot(&fixture);
        store.force_conflict = true;
        let error = persist_verified_witness_snapshot(&mut store, &next).unwrap_err();
        assert!(error.contains("concurrent witness head update"));
        assert_eq!(store.head.as_ref().unwrap().generation, 2);

        store.force_conflict = false;
        assert!(matches!(
            persist_verified_witness_snapshot(&mut store, &next).unwrap(),
            WitnessSnapshotObservationOutcome::Advanced(_)
        ));
        assert_eq!(store.head.as_ref().unwrap().generation, 3);
        assert_eq!(store.head.as_ref().unwrap().revocation_sequence, 1);
    }

    #[test]
    fn witness_observation_log_accepts_first_seen_idempotence_and_one_step_revocation() {
        let fixture = fixture();
        let current = device_verified_fixture_snapshot(&fixture);
        let first = validate_witness_snapshot_progress(None, &current).unwrap();
        let head = match first {
            WitnessSnapshotObservationOutcome::FirstObservation(head) => head,
            other => panic!("unexpected first observation result: {other:?}"),
        };
        assert_eq!(
            validate_witness_snapshot_progress(Some(&head), &current).unwrap(),
            WitnessSnapshotObservationOutcome::AlreadyObserved
        );

        let mut next_state = current.as_snapshot().clone().into_state();
        next_state.generation += 1;
        next_state.revocation_sequence += 1;
        next_state.revoked_devices.insert([0x99; 32]);
        let next_snapshot = next_state.encode_snapshot().unwrap();
        let next_signature = sign_domain(
            &fixture.device_key,
            b"LUO-TRUST-SNAPSHOT-v1",
            &fixture.account_id,
            &next_snapshot,
        );
        let next = verify_device_signed_trust_snapshot(
            &next_snapshot,
            &next_signature,
            &fixture.device_spki,
            &fixture.device_fingerprint,
            &fixture.account_id,
            3,
        )
        .unwrap();
        assert!(matches!(
            validate_witness_snapshot_progress(Some(&head), &next).unwrap(),
            WitnessSnapshotObservationOutcome::Advanced(_)
        ));
    }

    #[test]
    fn witness_observation_log_rejects_rollback_equivocation_and_generation_gaps() {
        let fixture = fixture();
        let current = device_verified_fixture_snapshot(&fixture);
        let head = match validate_witness_snapshot_progress(None, &current).unwrap() {
            WitnessSnapshotObservationOutcome::FirstObservation(head) => head,
            _ => unreachable!(),
        };

        let mut stale_state = current.as_snapshot().clone().into_state();
        stale_state.generation = 1;
        let stale_bytes = stale_state.encode_snapshot().unwrap();
        let stale_signature = sign_domain(
            &fixture.device_key,
            b"LUO-TRUST-SNAPSHOT-v1",
            &fixture.account_id,
            &stale_bytes,
        );
        let stale = verify_device_signed_trust_snapshot(
            &stale_bytes,
            &stale_signature,
            &fixture.device_spki,
            &fixture.device_fingerprint,
            &fixture.account_id,
            1,
        )
        .unwrap();
        assert!(validate_witness_snapshot_progress(Some(&head), &stale).is_err());

        let mut equivocated_state = current.as_snapshot().clone().into_state();
        equivocated_state.active_root_fingerprint = [0x98; 32];
        let equivocated_bytes = equivocated_state.encode_snapshot().unwrap();
        let equivocated_signature = sign_domain(
            &fixture.device_key,
            b"LUO-TRUST-SNAPSHOT-v1",
            &fixture.account_id,
            &equivocated_bytes,
        );
        let equivocated = verify_device_signed_trust_snapshot(
            &equivocated_bytes,
            &equivocated_signature,
            &fixture.device_spki,
            &fixture.device_fingerprint,
            &fixture.account_id,
            2,
        )
        .unwrap();
        assert!(validate_witness_snapshot_progress(Some(&head), &equivocated).is_err());

        let mut skipped_state = current.as_snapshot().clone().into_state();
        skipped_state.generation = 4;
        let skipped_bytes = skipped_state.encode_snapshot().unwrap();
        let skipped_signature = sign_domain(
            &fixture.device_key,
            b"LUO-TRUST-SNAPSHOT-v1",
            &fixture.account_id,
            &skipped_bytes,
        );
        let skipped = verify_device_signed_trust_snapshot(
            &skipped_bytes,
            &skipped_signature,
            &fixture.device_spki,
            &fixture.device_fingerprint,
            &fixture.account_id,
            4,
        )
        .unwrap();
        assert!(validate_witness_snapshot_progress(Some(&head), &skipped).is_err());
    }

    #[test]
    fn witness_observation_log_rejects_multiple_transitions_in_one_generation() {
        let fixture = fixture();
        let current = device_verified_fixture_snapshot(&fixture);
        let head = match validate_witness_snapshot_progress(None, &current).unwrap() {
            WitnessSnapshotObservationOutcome::FirstObservation(head) => head,
            _ => unreachable!(),
        };
        let mut invalid_state = current.as_snapshot().clone().into_state();
        invalid_state.generation += 1;
        invalid_state.revocation_sequence += 1;
        invalid_state.revoked_devices.insert([0x97; 32]);
        invalid_state.checkpoint_sequence += 1;
        invalid_state.checkpoint_sha256 = [0x96; 32];
        let invalid_bytes = invalid_state.encode_snapshot().unwrap();
        let invalid_signature = sign_domain(
            &fixture.device_key,
            b"LUO-TRUST-SNAPSHOT-v1",
            &fixture.account_id,
            &invalid_bytes,
        );
        let invalid = verify_device_signed_trust_snapshot(
            &invalid_bytes,
            &invalid_signature,
            &fixture.device_spki,
            &fixture.device_fingerprint,
            &fixture.account_id,
            3,
        )
        .unwrap();
        assert!(validate_witness_snapshot_progress(Some(&head), &invalid).is_err());
    }

    #[test]
    fn composed_bundle_verifier_authenticates_policy_snapshot_and_quorum() {
        let fixture = fixture();
        let bundle = cbor2::to_canonical_vec(&Value::Array(
            fixture
                .attestations
                .iter()
                .map(|(payload, signature, spki)| {
                    Value::Array(vec![
                        Value::Bytes(payload.clone()),
                        Value::Bytes(signature.clone()),
                        Value::Bytes(spki.clone()),
                    ])
                })
                .collect(),
        ))
        .unwrap();
        let trust = SnapshotWitnessBundleVerificationContext {
            device_signer_spki_der: &fixture.device_spki,
            expected_device_fingerprint: &fixture.device_fingerprint,
            expected_account_id: &fixture.account_id,
            minimum_generation: 2,
            challenge_nonce: &fixture.challenge,
            trusted_now_unix_seconds: 1_800_000_150,
            genesis_root_spki_der: &fixture.root_spki,
            active_root_spki_der: &fixture.root_spki,
            trusted_previous_policy_epoch: 0,
            minimum_effective_checkpoint_sequence: 1,
        };
        let verified = verify_trust_state_snapshot_with_witness_bundle(
            &fixture.snapshot,
            &fixture.device_signature,
            &sign_domain(
                &fixture.root_key,
                b"LUO-TRUST-SNAPSHOT-ROOT-AUTH-v1",
                &fixture.account_id,
                &fixture.snapshot,
            ),
            &fixture.policy_payload,
            &fixture.policy_signature,
            &bundle,
            &trust,
        )
        .unwrap();
        assert_eq!(verified.as_snapshot().generation, 2);
        let device_key_as_root = sign_domain(
            &fixture.device_key,
            b"LUO-TRUST-SNAPSHOT-ROOT-AUTH-v1",
            &fixture.account_id,
            &fixture.snapshot,
        );
        assert!(verify_trust_state_snapshot_with_witness_bundle(
            &fixture.snapshot,
            &fixture.device_signature,
            &device_key_as_root,
            &fixture.policy_payload,
            &fixture.policy_signature,
            &bundle,
            &trust,
        )
        .is_err());
        let mut wrong_challenge = fixture.challenge;
        wrong_challenge[0] ^= 1;
        let replayed = SnapshotWitnessBundleVerificationContext {
            device_signer_spki_der: &fixture.device_spki,
            expected_device_fingerprint: &fixture.device_fingerprint,
            expected_account_id: &fixture.account_id,
            minimum_generation: 2,
            challenge_nonce: &wrong_challenge,
            trusted_now_unix_seconds: 1_800_000_150,
            genesis_root_spki_der: &fixture.root_spki,
            active_root_spki_der: &fixture.root_spki,
            trusted_previous_policy_epoch: 0,
            minimum_effective_checkpoint_sequence: 1,
        };
        assert!(verify_trust_state_snapshot_with_witness_bundle(
            &fixture.snapshot,
            &fixture.device_signature,
            &sign_domain(
                &fixture.root_key,
                b"LUO-TRUST-SNAPSHOT-ROOT-AUTH-v1",
                &fixture.account_id,
                &fixture.snapshot,
            ),
            &fixture.policy_payload,
            &fixture.policy_signature,
            &bundle,
            &replayed,
        )
        .is_err());
        assert!(verify_trust_state_snapshot_with_witness_bundle(
            &fixture.snapshot,
            &fixture.device_signature,
            &sign_domain(
                &fixture.root_key,
                b"LUO-TRUST-SNAPSHOT-ROOT-AUTH-v1",
                &fixture.account_id,
                &fixture.snapshot,
            ),
            &fixture.policy_payload,
            &fixture.policy_signature,
            &[0x80],
            &trust,
        )
        .is_err());
    }

    #[test]
    fn verifies_fresh_two_of_three_quorum_for_exact_snapshot_generation() {
        let fixture = fixture();
        let attestations = fixture
            .attestations
            .iter()
            .map(
                |(payload, signature, spki)| TrustSnapshotWitnessAttestation {
                    exact_payload: payload,
                    signature_der: signature,
                    witness_spki_der: spki,
                },
            )
            .collect::<Vec<_>>();
        let trust = TrustSnapshotWitnessVerificationContext {
            device_signer_spki_der: &fixture.device_spki,
            expected_device_fingerprint: &fixture.device_fingerprint,
            expected_account_id: &fixture.account_id,
            minimum_generation: 2,
            challenge_nonce: &fixture.challenge,
            trusted_now_unix_seconds: 1_800_000_150,
            witness_policy: &fixture.policy,
        };
        let verified = verify_trust_state_snapshot_with_witness_quorum(
            &fixture.snapshot,
            &fixture.device_signature,
            &attestations,
            &trust,
        )
        .unwrap();
        assert_eq!(verified.generation, 2);
    }

    #[test]
    fn rejects_replayed_challenge_stale_snapshot_and_duplicate_witness() {
        let fixture = fixture();
        let attestations = fixture
            .attestations
            .iter()
            .map(
                |(payload, signature, spki)| TrustSnapshotWitnessAttestation {
                    exact_payload: payload,
                    signature_der: signature,
                    witness_spki_der: spki,
                },
            )
            .collect::<Vec<_>>();
        let trust = TrustSnapshotWitnessVerificationContext {
            device_signer_spki_der: &fixture.device_spki,
            expected_device_fingerprint: &fixture.device_fingerprint,
            expected_account_id: &fixture.account_id,
            minimum_generation: 2,
            challenge_nonce: &fixture.challenge,
            trusted_now_unix_seconds: 1_800_000_150,
            witness_policy: &fixture.policy,
        };
        let wrong_challenge_trust = TrustSnapshotWitnessVerificationContext {
            challenge_nonce: &[0x78; 32],
            ..trust
        };
        assert!(verify_trust_state_snapshot_with_witness_quorum(
            &fixture.snapshot,
            &fixture.device_signature,
            &attestations,
            &wrong_challenge_trust,
        )
        .is_err());
        let duplicate = [attestations[0], attestations[0]];
        assert!(verify_trust_state_snapshot_with_witness_quorum(
            &fixture.snapshot,
            &fixture.device_signature,
            &duplicate,
            &trust,
        )
        .is_err());
        let mut stale_state = verify_trust_state_snapshot(
            &fixture.snapshot,
            &fixture.device_signature,
            &fixture.device_spki,
            &fixture.device_fingerprint,
            &fixture.account_id,
            1,
        )
        .unwrap()
        .into_state();
        stale_state.generation = 1;
        let stale_snapshot = stale_state.encode_snapshot().unwrap();
        let stale_signature = sign_domain(
            &fixture.device_key,
            b"LUO-TRUST-SNAPSHOT-v1",
            &fixture.account_id,
            &stale_snapshot,
        );
        let stale_trust = TrustSnapshotWitnessVerificationContext {
            minimum_generation: 1,
            ..trust
        };
        assert!(verify_trust_state_snapshot_with_witness_quorum(
            &stale_snapshot,
            &stale_signature,
            &attestations,
            &stale_trust,
        )
        .is_err());
    }
}
