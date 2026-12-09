#![deny(unsafe_code)]

//! Experimental native-link probe for OpenMLS on Android.
//!
//! This crate is deliberately not linked into the Luo Android application.
//! Its bounded JNI entry point creates two ephemeral MLS clients, joins them
//! to one group, exchanges authenticated application messages, and checks
//! replay/tamper rejection. No user identity, persistent key, or network
//! transport is used.

use openmls::prelude::{tls_codec::*, *};
use openmls_basic_credential::SignatureKeyPair;
use openmls_rust_crypto::OpenMlsRustCrypto;
use openmls_traits::types::SignatureScheme;

pub mod jni_keystore_backend;
pub mod keystore_signer;

fn create_credential(
    identity: &[u8],
    provider: &OpenMlsRustCrypto,
) -> Option<(CredentialWithKey, SignatureKeyPair)> {
    let credential = BasicCredential::new(identity.to_vec());
    let signer = SignatureKeyPair::new(SignatureScheme::ECDSA_SECP256R1_SHA256).ok()?;
    signer.store(provider.storage()).ok()?;

    Some((
        CredentialWithKey {
            credential: credential.into(),
            signature_key: signer.to_public_vec().into(),
        },
        signer,
    ))
}

fn run_two_client_probe() -> Option<i32> {
    let alice_provider = OpenMlsRustCrypto::default();
    let bob_provider = OpenMlsRustCrypto::default();
    let ciphersuite = Ciphersuite::MLS_128_DHKEMP256_AES128GCM_SHA256_P256;

    let (alice_credential, alice_signer) =
        create_credential(b"luo-android-probe-alice", &alice_provider)?;
    let (bob_credential, bob_signer) = create_credential(b"luo-android-probe-bob", &bob_provider)?;

    let bob_key_package = KeyPackage::builder()
        .build(ciphersuite, &bob_provider, &bob_signer, bob_credential)
        .ok()?;

    let create_config = MlsGroupCreateConfig::builder()
        .ciphersuite(ciphersuite)
        .use_ratchet_tree_extension(true)
        .build();
    let mut alice_group = MlsGroup::new(
        &alice_provider,
        &alice_signer,
        &create_config,
        alice_credential,
    )
    .ok()?;

    let (_commit, welcome, _group_info) = alice_group
        .add_members(
            &alice_provider,
            &alice_signer,
            core::slice::from_ref(bob_key_package.key_package()),
        )
        .ok()?;
    alice_group.merge_pending_commit(&alice_provider).ok()?;

    let join_config = MlsGroupJoinConfig::builder().build();
    let welcome: MlsMessageIn = welcome.into();
    let welcome = match welcome.extract() {
        MlsMessageBodyIn::Welcome(welcome) => welcome,
        _ => return Some(0),
    };
    let staged_join =
        StagedWelcome::new_from_welcome(&bob_provider, &join_config, welcome, None).ok()?;
    let mut bob_group = staged_join.into_group(&bob_provider).ok()?;

    if alice_group.members().count() != 2 || bob_group.members().count() != 2 {
        return Some(0);
    }

    let alice_plaintext = b"android MLS probe: Alice to Bob";
    let alice_message = alice_group
        .create_message(&alice_provider, &alice_signer, alice_plaintext)
        .ok()?;
    let alice_bytes = alice_message.to_bytes().ok()?;
    let alice_in = MlsMessageIn::tls_deserialize_exact(alice_bytes.clone()).ok()?;
    let alice_protocol: ProtocolMessage = alice_in.try_into_protocol_message().ok()?;
    let received_by_bob = bob_group
        .process_message(&bob_provider, alice_protocol)
        .ok()?;
    match received_by_bob.into_content() {
        ProcessedMessageContent::ApplicationMessage(message) => {
            if message.into_bytes() != alice_plaintext {
                return Some(0);
            }
        }
        _ => return Some(0),
    }

    // A consumed MLS message must not be accepted or delivered a second time.
    let duplicate_in = MlsMessageIn::tls_deserialize_exact(alice_bytes).ok()?;
    let duplicate_protocol: ProtocolMessage = duplicate_in.try_into_protocol_message().ok()?;
    if bob_group
        .process_message(&bob_provider, duplicate_protocol)
        .is_ok()
    {
        return Some(0);
    }

    let bob_plaintext = b"android MLS probe: Bob to Alice";
    let bob_message = bob_group
        .create_message(&bob_provider, &bob_signer, bob_plaintext)
        .ok()?;
    let bob_bytes = bob_message.to_bytes().ok()?;
    let bob_in = MlsMessageIn::tls_deserialize_exact(bob_bytes).ok()?;
    let bob_protocol: ProtocolMessage = bob_in.try_into_protocol_message().ok()?;
    let received_by_alice = alice_group
        .process_message(&alice_provider, bob_protocol)
        .ok()?;
    match received_by_alice.into_content() {
        ProcessedMessageContent::ApplicationMessage(message) => {
            if message.into_bytes() != bob_plaintext {
                return Some(0);
            }
        }
        _ => return Some(0),
    }

    // A modified ciphertext must fail authentication.
    let tamper_message = alice_group
        .create_message(&alice_provider, &alice_signer, b"tamper check")
        .ok()?;
    let mut tampered_bytes = tamper_message.to_bytes().ok()?;
    let last = tampered_bytes.last_mut()?;
    *last ^= 0x01;
    let tampered_in = MlsMessageIn::tls_deserialize_exact(tampered_bytes).ok()?;
    let tampered_protocol: ProtocolMessage = tampered_in.try_into_protocol_message().ok()?;
    if bob_group
        .process_message(&bob_provider, tampered_protocol)
        .is_ok()
    {
        return Some(0);
    }

    Some(1)
}

struct SuppliedKeystoreSignatureBackend {
    expected_payload: Vec<u8>,
    signature: Vec<u8>,
}

impl keystore_signer::KeystoreSigningBackend for SuppliedKeystoreSignatureBackend {
    fn sign_p256_sha256(
        &self,
        payload: &[u8],
    ) -> Result<Vec<u8>, keystore_signer::BackendSigningError> {
        if payload != self.expected_payload {
            return Err(keystore_signer::BackendSigningError);
        }
        Ok(self.signature.clone())
    }
}

/// Copy a bounded Java byte array through the JNI function table.
///
/// Only the two JNI table entries used here are accessed. The caller supplies
/// arrays from the instrumentation test; no Java object is retained.
///
/// # Safety
/// `env` must be the active JNI environment for this native call and `array`
/// must be a valid Java byte array for that environment.
#[allow(unsafe_code)]
unsafe fn copy_java_bytes(
    env: *mut *const std::ffi::c_void,
    array: *mut std::ffi::c_void,
    max_len: usize,
) -> Option<Vec<u8>> {
    if env.is_null() || array.is_null() {
        return None;
    }
    // JNI table indices are defined by the JNI specification:
    // GetArrayLength = 171, GetByteArrayRegion = 200.
    let table = unsafe { *env }.cast::<*const std::ffi::c_void>();
    if table.is_null() {
        return None;
    }
    let get_array_length: unsafe extern "system" fn(
        *mut *const std::ffi::c_void,
        *mut std::ffi::c_void,
    ) -> i32 = unsafe { std::mem::transmute(*table.add(171)) };
    let get_byte_array_region: unsafe extern "system" fn(
        *mut *const std::ffi::c_void,
        *mut std::ffi::c_void,
        i32,
        i32,
        *mut i8,
    ) = unsafe { std::mem::transmute(*table.add(200)) };

    let len = unsafe { get_array_length(env, array) };
    if len <= 0 || len as usize > max_len {
        return None;
    }
    let mut bytes = vec![0u8; len as usize];
    unsafe {
        get_byte_array_region(env, array, 0, len, bytes.as_mut_ptr().cast::<i8>());
    }
    Some(bytes)
}

/// Verify an Android Keystore ECDSA signature with the exact pinned
/// OpenMLS RustCrypto provider. The public key must be SEC1 uncompressed P-256.
///
/// # Safety
/// This is a JNI entry point. The VM must supply a valid environment and three
/// live byte arrays matching the declared Java native method signature.
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_com_luo_apps_LuoMailNativeProbe_nativeVerifyKeystoreSignature(
    env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    message_array: *mut std::ffi::c_void,
    signature_array: *mut std::ffi::c_void,
    public_key_array: *mut std::ffi::c_void,
) -> i32 {
    std::panic::catch_unwind(|| {
        let env = env.cast::<*const std::ffi::c_void>();
        let message = unsafe { copy_java_bytes(env, message_array, 4096) };
        let signature = unsafe { copy_java_bytes(env, signature_array, 72) };
        let public_key = unsafe { copy_java_bytes(env, public_key_array, 65) };
        let (Some(message), Some(signature), Some(public_key)) = (message, signature, public_key)
        else {
            return 0;
        };
        if public_key.len() != 65 || public_key[0] != 0x04 {
            return 0;
        }

        let provider = OpenMlsRustCrypto::default();
        use openmls_traits::{crypto::OpenMlsCrypto, signatures::Signer};
        let signer =
            keystore_signer::BoundedKeystoreSigner::new(SuppliedKeystoreSignatureBackend {
                expected_payload: message.clone(),
                signature,
            });
        let Ok(signature) = signer.sign(&message) else {
            return 0;
        };
        provider
            .crypto()
            .verify_signature(signer.signature_scheme(), &message, &public_key, &signature)
            .is_ok() as i32
    })
    .unwrap_or(0)
}

/// Verify a trust snapshot using the standalone account-trust crate.
/// Both the enrolled device and active account root must authorize identical bytes.
///
/// # Safety
/// The VM must provide the active JNI environment and live byte arrays matching
/// this native method's Java declaration for the duration of this synchronous call.
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_com_luo_apps_LuoMailNativeProbe_nativeVerifyRootAuthorizedTrustSnapshot(
    env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    snapshot_array: *mut std::ffi::c_void,
    device_signature_array: *mut std::ffi::c_void,
    root_signature_array: *mut std::ffi::c_void,
    device_spki_array: *mut std::ffi::c_void,
    active_root_spki_array: *mut std::ffi::c_void,
    expected_device_fingerprint_array: *mut std::ffi::c_void,
    expected_account_id_array: *mut std::ffi::c_void,
    minimum_generation: i64,
) -> i64 {
    std::panic::catch_unwind(|| {
        if minimum_generation < 0 {
            return -1;
        }
        let env = env.cast::<*const std::ffi::c_void>();
        let snapshot = unsafe { copy_java_bytes(env, snapshot_array, 16 * 1024) };
        let device_signature = unsafe { copy_java_bytes(env, device_signature_array, 72) };
        let root_signature = unsafe { copy_java_bytes(env, root_signature_array, 72) };
        let device_spki = unsafe { copy_java_bytes(env, device_spki_array, 512) };
        let active_root_spki = unsafe { copy_java_bytes(env, active_root_spki_array, 512) };
        let fingerprint = unsafe { copy_java_bytes(env, expected_device_fingerprint_array, 32) };
        let account_id = unsafe { copy_java_bytes(env, expected_account_id_array, 32) };
        let (
            Some(snapshot),
            Some(device_signature),
            Some(root_signature),
            Some(device_spki),
            Some(active_root_spki),
            Some(fingerprint),
            Some(account_id),
        ) = (
            snapshot,
            device_signature,
            root_signature,
            device_spki,
            active_root_spki,
            fingerprint,
            account_id,
        )
        else {
            return -1;
        };
        let Ok(expected_device_fingerprint): Result<[u8; 32], _> = fingerprint.try_into() else {
            return -1;
        };
        let Ok(expected_account_id): Result<[u8; 32], _> = account_id.try_into() else {
            return -1;
        };
        let context = luo_mail_account_trust::RootAuthorizedTrustSnapshotVerificationContext {
            device_signer_spki_der: &device_spki,
            active_root_spki_der: &active_root_spki,
            expected_device_fingerprint: &expected_device_fingerprint,
            expected_account_id: &expected_account_id,
            minimum_generation: minimum_generation as u64,
        };
        let Ok(verified) = luo_mail_account_trust::verify_root_authorized_trust_snapshot(
            &snapshot,
            &device_signature,
            &root_signature,
            &context,
        ) else {
            return -1;
        };
        i64::try_from(verified.as_snapshot().generation).unwrap_or(-1)
    })
    .unwrap_or(-1)
}

/// Verify a device-signed trust snapshot using the single-sourced strict Rust
/// CBOR and P-256 verifier. Returns the generation decoded by Rust, or -1 on
/// any invalid input, signature, account binding, signer binding or generation
/// floor failure. The generation in the Android file envelope is not trusted.
///
/// Java signature: native long nativeVerifyTrustSnapshot(byte[] snapshot,
/// byte[] signatureDer, byte[] signerSpkiDer, byte[] expectedSignerFingerprint,
/// byte[] expectedAccountId, long minimumGeneration).
///
/// # Safety
/// The VM must supply the active JNI environment and live byte arrays for this
/// synchronous call. No Java reference or input buffer is retained.
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_com_luo_apps_LuoMailNativeProbe_nativeVerifyTrustSnapshot(
    env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    snapshot_array: *mut std::ffi::c_void,
    signature_array: *mut std::ffi::c_void,
    signer_spki_array: *mut std::ffi::c_void,
    expected_fingerprint_array: *mut std::ffi::c_void,
    expected_account_array: *mut std::ffi::c_void,
    minimum_generation: i64,
) -> i64 {
    std::panic::catch_unwind(|| {
        if minimum_generation < 0 {
            return -1;
        }
        let env = env.cast::<*const std::ffi::c_void>();
        let snapshot = unsafe { copy_java_bytes(env, snapshot_array, 16 * 1024) };
        let signature = unsafe { copy_java_bytes(env, signature_array, 72) };
        let signer_spki = unsafe { copy_java_bytes(env, signer_spki_array, 512) };
        let fingerprint = unsafe { copy_java_bytes(env, expected_fingerprint_array, 32) };
        let account_id = unsafe { copy_java_bytes(env, expected_account_array, 32) };
        let (
            Some(snapshot),
            Some(signature),
            Some(signer_spki),
            Some(fingerprint),
            Some(account_id),
        ) = (snapshot, signature, signer_spki, fingerprint, account_id)
        else {
            return -1;
        };
        let Ok(expected_fingerprint): Result<[u8; 32], _> = fingerprint.try_into() else {
            return -1;
        };
        let Ok(expected_account_id): Result<[u8; 32], _> = account_id.try_into() else {
            return -1;
        };
        let Ok(verified) = luo_mail_cbor_spike::verify_trust_state_snapshot(
            &snapshot,
            &signature,
            &signer_spki,
            &expected_fingerprint,
            &expected_account_id,
            minimum_generation as u64,
        ) else {
            return -1;
        };
        i64::try_from(verified.generation).unwrap_or(-1)
    })
    .unwrap_or(-1)
}

/// JNI entry point used only by the isolated Android instrumentation probe.
///
/// Returns 1 after a successful two-client MLS exchange and negative checks,
/// or 0 on failure. The JNI arguments are intentionally not dereferenced.
// SAFETY: this is the unique JNI symbol for the test app's nativeProbe method.
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_luo_apps_LuoMailNativeProbe_nativeProbe(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
) -> i32 {
    std::panic::catch_unwind(run_two_client_probe)
        .ok()
        .flatten()
        .unwrap_or(0)
}

/// Build an actual OpenMLS KeyPackage using a Java Keystore signing callback.
///
/// The callback object must expose public byte[] signForMls(byte[] payload).
/// Its implementation owns the Keystore alias and never returns private-key
/// material. This probe is isolated from the production application.
///
/// # Safety
/// JNI supplies a live environment, callback object and public-key byte array
/// for the duration of this call.
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_com_luo_apps_LuoMailNativeProbe_nativeBuildKeystoreBackedKeyPackage(
    env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    callback: *mut std::ffi::c_void,
    public_key_array: *mut std::ffi::c_void,
) -> i32 {
    std::panic::catch_unwind(|| {
        let env = env.cast::<*const std::ffi::c_void>();
        let public_key = unsafe { copy_java_bytes(env, public_key_array, 65) };
        let Some(public_key) = public_key else {
            return 0;
        };
        if public_key.len() != 65 || public_key[0] != 0x04 || callback.is_null() {
            return 0;
        }

        let provider = OpenMlsRustCrypto::default();
        let credential = BasicCredential::new(b"luo-android-keystore-probe".to_vec());
        let credential_with_key = CredentialWithKey {
            credential: credential.into(),
            signature_key: public_key.clone().into(),
        };
        // SAFETY: callback and env are live for this synchronous JNI call;
        // the KeyPackage builder invokes the signer before this function exits.
        let backend =
            unsafe { jni_keystore_backend::JniKeystoreSigningBackend::new(env, callback) };
        let signer = keystore_signer::CredentialBoundKeystoreSigner::new(
            backend,
            OpenMlsRustCrypto::default(),
            public_key,
        );
        let ciphersuite = Ciphersuite::MLS_128_DHKEMP256_AES128GCM_SHA256_P256;
        let Ok(bundle) =
            KeyPackage::builder().build(ciphersuite, &provider, &signer, credential_with_key)
        else {
            return 0;
        };
        bundle
            .key_package()
            .tls_serialize_detached()
            .map(|bytes| (!bytes.is_empty()) as i32)
            .unwrap_or(0)
    })
    .unwrap_or(0)
}

/// JNI verifier for a root-authorized witness policy and challenge-bound quorum.
/// Returns the Rust-verified snapshot generation, or -1 on every failure.
///
/// # Safety
/// All JNI references must be valid for the duration of this synchronous call.
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_com_luo_apps_LuoMailNativeProbe_nativeVerifyTrustSnapshotWithWitnesses(
    env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    snapshot_array: *mut std::ffi::c_void,
    device_signature_array: *mut std::ffi::c_void,
    account_root_signature_array: *mut std::ffi::c_void,
    device_signer_spki_array: *mut std::ffi::c_void,
    expected_device_fingerprint_array: *mut std::ffi::c_void,
    expected_account_id_array: *mut std::ffi::c_void,
    minimum_generation: i64,
    challenge_nonce_array: *mut std::ffi::c_void,
    trusted_now_unix_seconds: i64,
    genesis_root_spki_array: *mut std::ffi::c_void,
    active_root_spki_array: *mut std::ffi::c_void,
    trusted_previous_policy_epoch: i64,
    minimum_effective_checkpoint_sequence: i64,
    witness_policy_payload_array: *mut std::ffi::c_void,
    policy_signature_array: *mut std::ffi::c_void,
    witness_bundle_array: *mut std::ffi::c_void,
) -> i64 {
    std::panic::catch_unwind(|| {
        if minimum_generation < 0
            || trusted_now_unix_seconds <= 0
            || trusted_previous_policy_epoch < 0
            || minimum_effective_checkpoint_sequence <= 0
        {
            return -1;
        }
        let env = env.cast::<*const std::ffi::c_void>();
        let snapshot = unsafe { copy_java_bytes(env, snapshot_array, 16 * 1024) };
        let device_signature = unsafe { copy_java_bytes(env, device_signature_array, 72) };
        let account_root_signature =
            unsafe { copy_java_bytes(env, account_root_signature_array, 72) };
        let device_spki = unsafe { copy_java_bytes(env, device_signer_spki_array, 512) };
        let device_fingerprint =
            unsafe { copy_java_bytes(env, expected_device_fingerprint_array, 32) };
        let account_id = unsafe { copy_java_bytes(env, expected_account_id_array, 32) };
        let challenge = unsafe { copy_java_bytes(env, challenge_nonce_array, 32) };
        let genesis_spki = unsafe { copy_java_bytes(env, genesis_root_spki_array, 512) };
        let active_spki = unsafe { copy_java_bytes(env, active_root_spki_array, 512) };
        let policy_payload = unsafe { copy_java_bytes(env, witness_policy_payload_array, 4096) };
        let policy_signature = unsafe { copy_java_bytes(env, policy_signature_array, 72) };
        let witness_bundle = unsafe { copy_java_bytes(env, witness_bundle_array, 16 * 1024) };
        let (
            Some(snapshot),
            Some(device_signature),
            Some(account_root_signature),
            Some(device_spki),
            Some(device_fingerprint),
            Some(account_id),
            Some(challenge),
            Some(genesis_spki),
            Some(active_spki),
            Some(policy_payload),
            Some(policy_signature),
            Some(witness_bundle),
        ) = (
            snapshot,
            device_signature,
            account_root_signature,
            device_spki,
            device_fingerprint,
            account_id,
            challenge,
            genesis_spki,
            active_spki,
            policy_payload,
            policy_signature,
            witness_bundle,
        )
        else {
            return -1;
        };
        let Ok(device_fingerprint): Result<[u8; 32], _> = device_fingerprint.try_into() else {
            return -1;
        };
        let Ok(account_id): Result<[u8; 32], _> = account_id.try_into() else {
            return -1;
        };
        let Ok(challenge): Result<[u8; 32], _> = challenge.try_into() else {
            return -1;
        };
        let context = luo_mail_cbor_spike::SnapshotWitnessBundleVerificationContext {
            device_signer_spki_der: &device_spki,
            expected_device_fingerprint: &device_fingerprint,
            expected_account_id: &account_id,
            minimum_generation: minimum_generation as u64,
            challenge_nonce: &challenge,
            trusted_now_unix_seconds: trusted_now_unix_seconds as u64,
            genesis_root_spki_der: &genesis_spki,
            active_root_spki_der: &active_spki,
            trusted_previous_policy_epoch: trusted_previous_policy_epoch as u64,
            minimum_effective_checkpoint_sequence: minimum_effective_checkpoint_sequence as u64,
        };
        let Ok(verified) = luo_mail_cbor_spike::verify_trust_state_snapshot_with_witness_bundle(
            &snapshot,
            &device_signature,
            &account_root_signature,
            &policy_payload,
            &policy_signature,
            &witness_bundle,
            &context,
        ) else {
            return -1;
        };
        i64::try_from(verified.as_snapshot().generation).unwrap_or(-1)
    })
    .unwrap_or(-1)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn creates_two_client_group_and_checks_message_security() {
        assert_eq!(run_two_client_probe(), Some(1));
    }

    #[test]
    fn jni_entry_point_returns_success_for_native_probe() {
        assert_eq!(
            Java_com_luo_apps_LuoMailNativeProbe_nativeProbe(
                std::ptr::null_mut(),
                std::ptr::null_mut(),
            ),
            1
        );
    }
}
