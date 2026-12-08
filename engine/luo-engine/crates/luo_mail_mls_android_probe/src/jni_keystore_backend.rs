//! JNI callback backend for the isolated Android Keystore MLS probe.
//!
//! This is deliberately limited to one synchronous JNI call: Rust asks the
//! supplied Java object to sign bytes using its pre-registered Keystore key.
//! The private key never crosses JNI. Do not move this module into the app
//! until the JNI boundary and lifecycle have received independent review.

use core::ffi::c_void;

use crate::keystore_signer::{BackendSigningError, KeystoreSigningBackend};

const MAX_INPUT_BYTES: usize = 64 * 1024;
const MAX_OUTPUT_BYTES: usize = 72;

#[repr(C)]
union JniValue {
    l: *mut c_void,
}

/// A synchronous callback valid only during the native JNI invocation that
/// created it. The JNI environment and callback are local references and must
/// never be retained beyond that invocation or used from another thread.
pub struct JniKeystoreSigningBackend {
    env: *mut *const c_void,
    callback: *mut c_void,
}

impl JniKeystoreSigningBackend {
    /// # Safety
    /// env must be the active JNI environment and callback a live Java object
    /// reference belonging to that environment. The backend must be used
    /// synchronously on the same thread before the native call returns.
    #[allow(unsafe_code)]
    pub unsafe fn new(env: *mut *const c_void, callback: *mut c_void) -> Self {
        Self { env, callback }
    }
}

impl KeystoreSigningBackend for JniKeystoreSigningBackend {
    #[allow(unsafe_code)]
    fn sign_p256_sha256(&self, payload: &[u8]) -> Result<Vec<u8>, BackendSigningError> {
        if payload.is_empty() || payload.len() > MAX_INPUT_BYTES {
            return Err(BackendSigningError);
        }
        // SAFETY: constructor contract guarantees a live environment and
        // callback for this synchronous invocation. All JNI operations and
        // local references remain on the calling thread.
        unsafe { invoke_sign_callback(self.env, self.callback, payload) }.ok_or(BackendSigningError)
    }
}

/// Invoke callback.signForMls(byte[]) and copy its bounded result.
///
/// JNI function-table indices are defined by the JNI ABI. All returned local
/// references are deleted before returning. Any Java exception is cleared
/// and converted into a fail-closed signing error.
///
/// # Safety
/// env and callback must satisfy the constructor's active-call contract.
#[allow(unsafe_code)]
unsafe fn invoke_sign_callback(
    env: *mut *const c_void,
    callback: *mut c_void,
    payload: &[u8],
) -> Option<Vec<u8>> {
    if env.is_null() || callback.is_null() || payload.is_empty() || payload.len() > MAX_INPUT_BYTES
    {
        return None;
    }
    let table = unsafe { *env }.cast::<*const c_void>();
    if table.is_null() {
        return None;
    }

    // GetObjectClass=31, GetMethodID=33, DeleteLocalRef=23,
    // NewByteArray=176, SetByteArrayRegion=208, CallObjectMethodA=36,
    // ExceptionCheck=228, ExceptionClear=17, GetArrayLength=171,
    // GetByteArrayRegion=200.
    let get_object_class: unsafe extern "system" fn(
        *mut *const c_void,
        *mut c_void,
    ) -> *mut c_void = unsafe { core::mem::transmute(*table.add(31)) };
    let get_method_id: unsafe extern "system" fn(
        *mut *const c_void,
        *mut c_void,
        *const i8,
        *const i8,
    ) -> *mut c_void = unsafe { core::mem::transmute(*table.add(33)) };
    let delete_local_ref: unsafe extern "system" fn(*mut *const c_void, *mut c_void) =
        unsafe { core::mem::transmute(*table.add(23)) };
    let new_byte_array: unsafe extern "system" fn(*mut *const c_void, i32) -> *mut c_void =
        unsafe { core::mem::transmute(*table.add(176)) };
    let set_byte_array_region: unsafe extern "system" fn(
        *mut *const c_void,
        *mut c_void,
        i32,
        i32,
        *const i8,
    ) = unsafe { core::mem::transmute(*table.add(208)) };
    let call_object_method_a: unsafe extern "system" fn(
        *mut *const c_void,
        *mut c_void,
        *mut c_void,
        *const JniValue,
    ) -> *mut c_void = unsafe { core::mem::transmute(*table.add(36)) };
    let exception_check: unsafe extern "system" fn(*mut *const c_void) -> u8 =
        unsafe { core::mem::transmute(*table.add(228)) };
    let exception_clear: unsafe extern "system" fn(*mut *const c_void) =
        unsafe { core::mem::transmute(*table.add(17)) };
    let get_array_length: unsafe extern "system" fn(*mut *const c_void, *mut c_void) -> i32 =
        unsafe { core::mem::transmute(*table.add(171)) };
    let get_byte_array_region: unsafe extern "system" fn(
        *mut *const c_void,
        *mut c_void,
        i32,
        i32,
        *mut i8,
    ) = unsafe { core::mem::transmute(*table.add(200)) };

    let class = unsafe { get_object_class(env, callback) };
    if class.is_null() || unsafe { exception_check(env) } != 0 {
        if unsafe { exception_check(env) } != 0 {
            unsafe { exception_clear(env) };
        }
        return None;
    }

    let method = unsafe {
        get_method_id(
            env,
            class,
            b"signForMls\0".as_ptr().cast(),
            b"([B)[B\0".as_ptr().cast(),
        )
    };
    if method.is_null() || unsafe { exception_check(env) } != 0 {
        if unsafe { exception_check(env) } != 0 {
            unsafe { exception_clear(env) };
        }
        unsafe { delete_local_ref(env, class) };
        return None;
    }

    let input = unsafe { new_byte_array(env, payload.len() as i32) };
    if input.is_null() || unsafe { exception_check(env) } != 0 {
        if unsafe { exception_check(env) } != 0 {
            unsafe { exception_clear(env) };
        }
        unsafe { delete_local_ref(env, class) };
        return None;
    }
    unsafe {
        set_byte_array_region(
            env,
            input,
            0,
            payload.len() as i32,
            payload.as_ptr().cast::<i8>(),
        );
    }
    if unsafe { exception_check(env) } != 0 {
        unsafe { exception_clear(env) };
        unsafe {
            delete_local_ref(env, input);
            delete_local_ref(env, class);
        }
        return None;
    }

    let args = [JniValue { l: input }];
    let output = unsafe { call_object_method_a(env, callback, method, args.as_ptr()) };
    unsafe {
        delete_local_ref(env, input);
        delete_local_ref(env, class);
    }
    if output.is_null() || unsafe { exception_check(env) } != 0 {
        if unsafe { exception_check(env) } != 0 {
            unsafe { exception_clear(env) };
        }
        if !output.is_null() {
            unsafe { delete_local_ref(env, output) };
        }
        return None;
    }

    let output_len = unsafe { get_array_length(env, output) };
    if output_len <= 0
        || output_len as usize > MAX_OUTPUT_BYTES
        || unsafe { exception_check(env) } != 0
    {
        if unsafe { exception_check(env) } != 0 {
            unsafe { exception_clear(env) };
        }
        unsafe { delete_local_ref(env, output) };
        return None;
    }

    let mut signature = vec![0u8; output_len as usize];
    unsafe {
        get_byte_array_region(
            env,
            output,
            0,
            output_len,
            signature.as_mut_ptr().cast::<i8>(),
        );
        delete_local_ref(env, output);
    }
    if unsafe { exception_check(env) } != 0 {
        unsafe { exception_clear(env) };
        return None;
    }
    Some(signature)
}
