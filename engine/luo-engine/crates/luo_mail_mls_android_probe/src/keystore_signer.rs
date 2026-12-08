//! Narrow adapter boundary for a future Android Keystore-backed MLS signer.
//!
//! This module does not itself call Android APIs. The Android backend must be
//! supplied by the Android integration layer and must fail closed if its key
//! alias is missing, invalidated, or unavailable.

use openmls_rust_crypto::OpenMlsRustCrypto;
use openmls_traits::{
    crypto::OpenMlsCrypto,
    signatures::{Signer, SignerError},
    types::SignatureScheme,
    OpenMlsProvider,
};

/// Maximum transcript size accepted by the signer boundary.
const MAX_SIGNING_INPUT_BYTES: usize = 64 * 1024;
/// Maximum DER-encoded P-256 ECDSA signature size.
const MAX_P256_DER_SIGNATURE_BYTES: usize = 72;

/// Backend operation that signs with one pre-registered P-256 Keystore key.
///
/// Implementations must use SHA-256 with ECDSA, must not accept an algorithm
/// selected by the caller, and must never fall back to an exportable key.
#[derive(Debug, Clone, Copy)]
pub struct BackendSigningError;

pub trait KeystoreSigningBackend {
    fn sign_p256_sha256(&self, payload: &[u8]) -> Result<Vec<u8>, BackendSigningError>;
}

/// OpenMLS signer adapter with a fixed signature scheme and strict bounds.
pub struct BoundedKeystoreSigner<B> {
    backend: B,
}

impl<B> BoundedKeystoreSigner<B> {
    pub fn new(backend: B) -> Self {
        Self { backend }
    }
}

impl<B: KeystoreSigningBackend> Signer for BoundedKeystoreSigner<B> {
    fn sign(&self, payload: &[u8]) -> Result<Vec<u8>, SignerError> {
        if payload.is_empty() || payload.len() > MAX_SIGNING_INPUT_BYTES {
            return Err(SignerError::SigningError);
        }

        let signature = self
            .backend
            .sign_p256_sha256(payload)
            .map_err(|_| SignerError::SigningError)?;

        // Android SHA256withECDSA returns ASN.1 DER. OpenMLS performs the
        // authoritative DER and signature verification when peers process it.
        if !(8..=MAX_P256_DER_SIGNATURE_BYTES).contains(&signature.len())
            || signature.first() != Some(&0x30)
        {
            return Err(SignerError::InvalidSignature);
        }

        Ok(signature)
    }

    fn signature_scheme(&self) -> SignatureScheme {
        SignatureScheme::ECDSA_SECP256R1_SHA256
    }
}

/// OpenMLS signer that additionally proves each returned signature matches
/// the exact public key embedded in the MLS credential.
///
/// This prevents a caller from pairing a valid Keystore callback with a
/// different credential public key and accidentally producing an unusable
/// KeyPackage.
pub struct CredentialBoundKeystoreSigner<B> {
    signer: BoundedKeystoreSigner<B>,
    verifier: OpenMlsRustCrypto,
    credential_public_key: Vec<u8>,
}

impl<B> CredentialBoundKeystoreSigner<B> {
    pub fn new(backend: B, verifier: OpenMlsRustCrypto, credential_public_key: Vec<u8>) -> Self {
        Self {
            signer: BoundedKeystoreSigner::new(backend),
            verifier,
            credential_public_key,
        }
    }
}

impl<B: KeystoreSigningBackend> Signer for CredentialBoundKeystoreSigner<B> {
    fn sign(&self, payload: &[u8]) -> Result<Vec<u8>, SignerError> {
        let signature = self.signer.sign(payload)?;
        // Do not let OpenMLS consume a signature unless it verifies against
        // the exact credential key that will be published in the KeyPackage.
        self.verifier
            .crypto()
            .verify_signature(
                self.signer.signature_scheme(),
                payload,
                &self.credential_public_key,
                &signature,
            )
            .map_err(|_| SignerError::InvalidSignature)?;
        Ok(signature)
    }

    fn signature_scheme(&self) -> SignatureScheme {
        self.signer.signature_scheme()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use openmls_basic_credential::SignatureKeyPair;
    use openmls_rust_crypto::OpenMlsRustCrypto;
    use openmls_traits::{crypto::OpenMlsCrypto, OpenMlsProvider};

    struct TestBackend(SignatureKeyPair);

    impl KeystoreSigningBackend for TestBackend {
        fn sign_p256_sha256(&self, payload: &[u8]) -> Result<Vec<u8>, BackendSigningError> {
            Signer::sign(&self.0, payload).map_err(|_| BackendSigningError)
        }
    }

    struct InvalidBackend;

    impl KeystoreSigningBackend for InvalidBackend {
        fn sign_p256_sha256(&self, _payload: &[u8]) -> Result<Vec<u8>, BackendSigningError> {
            Ok(vec![0x30, 0x00])
        }
    }

    struct FailingBackend;

    impl KeystoreSigningBackend for FailingBackend {
        fn sign_p256_sha256(&self, _payload: &[u8]) -> Result<Vec<u8>, BackendSigningError> {
            Err(BackendSigningError)
        }
    }

    #[test]
    fn delegates_exact_payload_and_returns_openmls_verifiable_signature() {
        let provider = OpenMlsRustCrypto::default();
        let key_pair = SignatureKeyPair::new(SignatureScheme::ECDSA_SECP256R1_SHA256).unwrap();
        let public_key = key_pair.to_public_vec();
        let signer = BoundedKeystoreSigner::new(TestBackend(key_pair));
        let payload = b"Luo Mail bounded signer adapter interoperability";

        assert_eq!(
            signer.signature_scheme(),
            SignatureScheme::ECDSA_SECP256R1_SHA256
        );
        let signature = signer.sign(payload).unwrap();
        assert!(provider
            .crypto()
            .verify_signature(
                SignatureScheme::ECDSA_SECP256R1_SHA256,
                payload,
                &public_key,
                &signature,
            )
            .is_ok());
    }

    #[test]
    fn rejects_empty_and_oversized_payloads_before_backend_use() {
        let key_pair = SignatureKeyPair::new(SignatureScheme::ECDSA_SECP256R1_SHA256).unwrap();
        let signer = BoundedKeystoreSigner::new(TestBackend(key_pair));
        assert_eq!(signer.sign(&[]), Err(SignerError::SigningError));
        assert_eq!(
            signer.sign(&vec![0u8; MAX_SIGNING_INPUT_BYTES + 1]),
            Err(SignerError::SigningError)
        );
    }

    #[test]
    fn rejects_malformed_der_signature_shape() {
        let signer = BoundedKeystoreSigner::new(InvalidBackend);
        assert_eq!(
            signer.sign(b"bounded test"),
            Err(SignerError::InvalidSignature)
        );
    }

    #[test]
    fn credential_bound_signer_accepts_matching_public_key() {
        let key_pair = SignatureKeyPair::new(SignatureScheme::ECDSA_SECP256R1_SHA256).unwrap();
        let public_key = key_pair.to_public_vec();
        let signer = CredentialBoundKeystoreSigner::new(
            TestBackend(key_pair),
            OpenMlsRustCrypto::default(),
            public_key,
        );
        assert!(signer.sign(b"credential binding check").is_ok());
        assert_eq!(
            signer.signature_scheme(),
            SignatureScheme::ECDSA_SECP256R1_SHA256
        );
    }

    #[test]
    fn credential_bound_signer_rejects_mismatched_public_key() {
        let signing_key = SignatureKeyPair::new(SignatureScheme::ECDSA_SECP256R1_SHA256).unwrap();
        let wrong_key = SignatureKeyPair::new(SignatureScheme::ECDSA_SECP256R1_SHA256).unwrap();
        let signer = CredentialBoundKeystoreSigner::new(
            TestBackend(signing_key),
            OpenMlsRustCrypto::default(),
            wrong_key.to_public_vec(),
        );
        assert_eq!(
            signer.sign(b"credential binding check"),
            Err(SignerError::InvalidSignature)
        );
    }

    #[test]
    fn propagates_backend_failure_without_fallback() {
        let signer = BoundedKeystoreSigner::new(FailingBackend);
        assert_eq!(signer.sign(b"bounded test"), Err(SignerError::SigningError));
    }
}
