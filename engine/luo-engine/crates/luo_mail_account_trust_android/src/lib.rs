#![deny(unsafe_code)]

//! Production Android JNI boundary for the bounded Luo Mail account-trust verifier.
//! It accepts only bounded byte arrays and returns a decoded generation or -1.

/// Copies a bounded Java byte array through the active JNI function table.
///
/// # Safety
/// `env` must be the active JNI environment for this call and `array` must be
/// a valid Java byte array belonging to that environment.
#[allow(unsafe_code)]
unsafe fn copy_java_bytes(
    env: *mut *const std::ffi::c_void,
    array: *mut std::ffi::c_void,
    max_len: usize,
) -> Option<Vec<u8>> {
    if env.is_null() || array.is_null() {
        return None;
    }
    // JNI table indices: GetArrayLength = 171, GetByteArrayRegion = 200.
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

/// Verifies the exact snapshot with both the enrolled device and active account root.
///
/// # Safety
/// The VM must supply a live JNI environment and valid byte arrays matching the
/// Java declaration for the duration of this synchronous call. No input is retained.
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_com_luo_apps_LuoMailTrustNative_nativeVerifyRootAuthorizedTrustSnapshot(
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

/// Verifies one dual-authorized root transition against an independently
/// authenticated genesis anchor and current active-root state.
///
/// Returns the newly authenticated rotation sequence, or -1 on failure.
/// The caller must obtain the genesis key, active key, sequence and trusted
/// time from authenticated state; values read only from this local file are
/// not sufficient anti-rollback protection.
///
/// # Safety
/// The VM must supply a live JNI environment and valid byte arrays matching
/// the Java declaration for the duration of this synchronous call.
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_com_luo_apps_LuoMailTrustNative_nativeVerifyRootRotation(
    env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    genesis_root_spki_array: *mut std::ffi::c_void,
    active_root_spki_array: *mut std::ffi::c_void,
    new_root_spki_array: *mut std::ffi::c_void,
    exact_payload_array: *mut std::ffi::c_void,
    old_root_signature_array: *mut std::ffi::c_void,
    new_root_signature_array: *mut std::ffi::c_void,
    trusted_rotation_sequence: i64,
    trusted_now_unix_seconds: i64,
    previous_issued_at_unix_seconds: i64,
) -> i64 {
    std::panic::catch_unwind(|| {
        if trusted_rotation_sequence < 0
            || trusted_now_unix_seconds <= 0
            || previous_issued_at_unix_seconds < 0
        {
            return -1;
        }
        let env = env.cast::<*const std::ffi::c_void>();
        let genesis = unsafe { copy_java_bytes(env, genesis_root_spki_array, 512) };
        let active = unsafe { copy_java_bytes(env, active_root_spki_array, 512) };
        let new_root = unsafe { copy_java_bytes(env, new_root_spki_array, 512) };
        let payload = unsafe { copy_java_bytes(env, exact_payload_array, 16 * 1024) };
        let old_signature = unsafe { copy_java_bytes(env, old_root_signature_array, 72) };
        let new_signature = unsafe { copy_java_bytes(env, new_root_signature_array, 72) };
        let (
            Some(genesis),
            Some(active),
            Some(new_root),
            Some(payload),
            Some(old_signature),
            Some(new_signature),
        ) = (
            genesis,
            active,
            new_root,
            payload,
            old_signature,
            new_signature,
        ) else {
            return -1;
        };
        let context = luo_mail_account_trust::RootRotationTrustContext {
            genesis_root_spki_der: &genesis,
            current_active_root_spki_der: &active,
            new_root_spki_der: &new_root,
            trusted_rotation_sequence: trusted_rotation_sequence as u64,
            trusted_now_unix_seconds: trusted_now_unix_seconds as u64,
        };
        match luo_mail_account_trust::verify_root_rotation(
            &payload,
            &old_signature,
            &new_signature,
            &context,
        ) {
            Ok(statement)
                if statement.issued_at_unix_seconds
                    >= previous_issued_at_unix_seconds as u64 =>
            {
                i64::try_from(statement.issued_at_unix_seconds).unwrap_or(-1)
            }
            Ok(_) => -1,
            Err(_) => -1,
        }
    })
    .unwrap_or(-1)
}
