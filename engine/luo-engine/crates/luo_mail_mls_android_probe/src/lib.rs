#![deny(unsafe_code)]

//! Experimental native-link probe for OpenMLS on Android.
//!
//! This crate is deliberately not linked into the Luo Android application.
//! It exports one bounded C ABI probe so CI can build an Android .so and verify
//! that the pinned OpenMLS provider can create a one-member MLS group.
//! No user identity, persistent key, network transport or message plaintext is used.

use openmls::credentials::BasicCredential;
use openmls::prelude::{Ciphersuite, CredentialWithKey, MlsGroup, MlsGroupCreateConfig};
use openmls_basic_credential::SignatureKeyPair;
use openmls_rust_crypto::OpenMlsRustCrypto;
use openmls_traits::{types::SignatureScheme, OpenMlsProvider};

/// Returns 1 when the pinned OpenMLS P-256 provider can create a local test group.
///
/// Returns 0 on any error. Panics are contained at the FFI boundary.
// SAFETY: this is the single uniquely named C symbol in this isolated cdylib.
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "C" fn luo_mail_mls_android_probe() -> u32 {
    std::panic::catch_unwind(|| {
        let provider = OpenMlsRustCrypto::default();
        let ciphersuite = Ciphersuite::MLS_128_DHKEMP256_AES128GCM_SHA256_P256;
        let credential = BasicCredential::new(b"luo-android-native-probe".to_vec());
        let signer = SignatureKeyPair::new(SignatureScheme::ECDSA_SECP256R1_SHA256).ok()?;
        signer.store(provider.storage()).ok()?;

        let credential_with_key = CredentialWithKey {
            credential: credential.into(),
            signature_key: signer.to_public_vec().into(),
        };
        let config = MlsGroupCreateConfig::builder()
            .ciphersuite(ciphersuite)
            .use_ratchet_tree_extension(true)
            .build();
        let group = MlsGroup::new(&provider, &signer, &config, credential_with_key).ok()?;

        if group.members().count() == 1 {
            Some(1)
        } else {
            Some(0)
        }
    })
    .ok()
    .flatten()
    .unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn creates_ephemeral_one_member_group() {
        assert_eq!(luo_mail_mls_android_probe(), 1);
    }
}
