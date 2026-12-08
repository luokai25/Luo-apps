use openmls::prelude::{tls_codec::*, *};
use openmls_basic_credential::SignatureKeyPair;
use openmls_rust_crypto::OpenMlsRustCrypto;
use openmls_traits::types::SignatureScheme;

fn create_credential(
    identity: &[u8],
    provider: &OpenMlsRustCrypto,
) -> (CredentialWithKey, SignatureKeyPair) {
    let credential = BasicCredential::new(identity.to_vec());
    let signature_keys = SignatureKeyPair::new(SignatureScheme::ECDSA_SECP256R1_SHA256)
        .expect("create P-256 signer");
    signature_keys
        .store(provider.storage())
        .expect("store ephemeral test signer");

    (
        CredentialWithKey {
            credential: credential.into(),
            signature_key: signature_keys.to_public_vec().into(),
        },
        signature_keys,
    )
}

#[test]
fn two_clients_create_group_and_exchange_encrypted_messages() {
    let alice_provider = OpenMlsRustCrypto::default();
    let bob_provider = OpenMlsRustCrypto::default();

    let ciphersuite = Ciphersuite::MLS_128_DHKEMP256_AES128GCM_SHA256_P256;
    let (alice_credential, alice_signer) =
        create_credential(b"luo-test-account-alice/device-1", &alice_provider);
    let (bob_credential, bob_signer) =
        create_credential(b"luo-test-account-bob/device-1", &bob_provider);

    let bob_key_package = KeyPackage::builder()
        .build(
            ciphersuite,
            &bob_provider,
            &bob_signer,
            bob_credential.clone(),
        )
        .expect("build Bob key package");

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
    .expect("create Alice group");

    let (commit, welcome, _group_info) = alice_group
        .add_members(
            &alice_provider,
            &alice_signer,
            core::slice::from_ref(bob_key_package.key_package()),
        )
        .expect("add Bob to the group");

    alice_group
        .merge_pending_commit(&alice_provider)
        .expect("merge Alice's add-member commit");

    let join_config = MlsGroupJoinConfig::builder().build();
    let welcome: MlsMessageIn = welcome.into();
    let welcome = welcome.into_welcome().expect("convert Welcome message");
    let staged_join = StagedWelcome::new_from_welcome(&bob_provider, &join_config, welcome, None)
        .expect("stage Bob's Welcome");
    let mut bob_group = staged_join
        .into_group(&bob_provider)
        .expect("join Bob to the group");

    assert_eq!(alice_group.members().count(), 2);
    assert_eq!(bob_group.members().count(), 2);

    let alice_plaintext = b"hello from Alice";
    let alice_message = alice_group
        .create_message(&alice_provider, &alice_signer, alice_plaintext)
        .expect("encrypt Alice message");
    let alice_bytes = alice_message.to_bytes().expect("serialize Alice message");
    let alice_in = MlsMessageIn::tls_deserialize_exact(alice_bytes.clone())
        .expect("deserialize Alice message");
    let alice_protocol: ProtocolMessage = alice_in
        .try_into_protocol_message()
        .expect("parse Alice protocol message");
    let received_by_bob = bob_group
        .process_message(&bob_provider, alice_protocol)
        .expect("authenticate and decrypt Alice message");

    match received_by_bob.into_content() {
        ProcessedMessageContent::ApplicationMessage(message) => {
            assert_eq!(message.into_bytes(), alice_plaintext);
        }
        other => panic!("expected an application message, got {other:?}"),
    }

    // A replay of an already-consumed MLS message must not be delivered twice.
    let duplicate_in = MlsMessageIn::tls_deserialize_exact(alice_bytes)
        .expect("deserialize duplicate Alice message");
    let duplicate_protocol: ProtocolMessage = duplicate_in
        .try_into_protocol_message()
        .expect("parse duplicate Alice protocol message");
    assert!(
        bob_group
            .process_message(&bob_provider, duplicate_protocol)
            .is_err(),
        "duplicate MLS application messages must be rejected"
    );

    let bob_plaintext = b"hello from Bob";
    let bob_message = bob_group
        .create_message(&bob_provider, &bob_signer, bob_plaintext)
        .expect("encrypt Bob message");
    let bob_bytes = bob_message.to_bytes().expect("serialize Bob message");
    let bob_in = MlsMessageIn::tls_deserialize_exact(bob_bytes).expect("deserialize Bob message");
    let bob_protocol: ProtocolMessage = bob_in
        .try_into_protocol_message()
        .expect("parse Bob protocol message");
    let received_by_alice = alice_group
        .process_message(&alice_provider, bob_protocol)
        .expect("authenticate and decrypt Bob message");

    match received_by_alice.into_content() {
        ProcessedMessageContent::ApplicationMessage(message) => {
            assert_eq!(message.into_bytes(), bob_plaintext);
        }
        other => panic!("expected an application message, got {other:?}"),
    }

    // The commit is intentionally kept in scope above to make clear that the
    // Delivery Service must fan it out to current members in a real deployment.
    let _serialized_commit = commit.to_bytes().expect("serialize group commit");
}

#[test]
fn rejects_modified_encrypted_message() {
    let alice_provider = OpenMlsRustCrypto::default();
    let bob_provider = OpenMlsRustCrypto::default();
    let ciphersuite = Ciphersuite::MLS_128_DHKEMP256_AES128GCM_SHA256_P256;

    let (alice_credential, alice_signer) =
        create_credential(b"luo-test-account-alice/device-1", &alice_provider);
    let (bob_credential, bob_signer) =
        create_credential(b"luo-test-account-bob/device-1", &bob_provider);

    let bob_key_package = KeyPackage::builder()
        .build(ciphersuite, &bob_provider, &bob_signer, bob_credential)
        .expect("build Bob key package");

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
    .expect("create Alice group");

    let (_commit, welcome, _group_info) = alice_group
        .add_members(
            &alice_provider,
            &alice_signer,
            core::slice::from_ref(bob_key_package.key_package()),
        )
        .expect("add Bob");
    alice_group
        .merge_pending_commit(&alice_provider)
        .expect("merge add-member commit");

    let join_config = MlsGroupJoinConfig::builder().build();
    let welcome: MlsMessageIn = welcome.into();
    let welcome = welcome.into_welcome().expect("convert Welcome");
    let staged_join = StagedWelcome::new_from_welcome(&bob_provider, &join_config, welcome, None)
        .expect("stage Welcome");
    let mut bob_group = staged_join.into_group(&bob_provider).expect("join Bob");

    let outbound = alice_group
        .create_message(&alice_provider, &alice_signer, b"tamper me")
        .expect("create encrypted message");
    let mut bytes = outbound.to_bytes().expect("serialize message");
    let last = bytes.last_mut().expect("non-empty MLS message");
    *last ^= 0x01;

    let inbound = MlsMessageIn::tls_deserialize_exact(bytes)
        .expect("modified message remains structurally parseable");
    let protocol: ProtocolMessage = inbound
        .try_into_protocol_message()
        .expect("convert modified protocol message");
    assert!(
        bob_group.process_message(&bob_provider, protocol).is_err(),
        "modified ciphertext must not authenticate"
    );
}
