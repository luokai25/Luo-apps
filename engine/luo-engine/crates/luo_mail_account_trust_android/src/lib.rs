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
