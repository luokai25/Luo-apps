package com.luo.apps;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyProperties;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.interfaces.ECPublicKey;
import java.math.BigInteger;
import java.security.spec.X509EncodedKeySpec;
import java.util.UUID;

@RunWith(AndroidJUnit4.class)
public final class LuoMailNativeProbeTest {
    @Test
    public void loadsNativeLibraryAndCreatesMlsGroup() {
        assertEquals(1, LuoMailNativeProbe.nativeProbe());
    }

    private static byte[] fixedUnsigned(BigInteger value) {
        byte[] encoded = value.toByteArray();
        int sourceOffset = encoded.length > 32 && encoded[0] == 0 ? 1 : 0;
        int length = encoded.length - sourceOffset;
        if (length > 32) {
            throw new IllegalArgumentException("P-256 coordinate exceeds 32 bytes");
        }
        byte[] result = new byte[32];
        System.arraycopy(encoded, sourceOffset, result, 32 - length, length);
        return result;
    }

    private static byte[] sec1Uncompressed(ECPublicKey publicKey) {
        byte[] point = new byte[65];
        point[0] = 0x04;
        byte[] x = fixedUnsigned(publicKey.getW().getAffineX());
        byte[] y = fixedUnsigned(publicKey.getW().getAffineY());
        System.arraycopy(x, 0, point, 1, 32);
        System.arraycopy(y, 0, point, 33, 32);
        return point;
    }

    @Test
    public void androidKeystoreP256SignatureIsAcceptedByPinnedOpenMlsRustCrypto() throws Exception {
        String alias = "luo-mail-mls-probe-" + UUID.randomUUID();
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setKeySize(256)
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setUserAuthenticationRequired(false)
                    .build());
            KeyPair pair = generator.generateKeyPair();

            assertEquals("Keystore private key must be EC",
                    KeyProperties.KEY_ALGORITHM_EC, pair.getPrivate().getAlgorithm());
            assertEquals("P-256 public key must use a 256-bit field",
                    256, ((java.security.interfaces.ECPublicKey) pair.getPublic())
                            .getParams().getCurve().getField().getFieldSize());
            assertTrue("Keystore private key material must not be exportable",
                    pair.getPrivate().getEncoded() == null);

            byte[] message = "Luo Mail Android Keystore signer interoperability probe"
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            Signature signer = Signature.getInstance("SHA256withECDSA");
            signer.initSign(pair.getPrivate());
            signer.update(message);
            byte[] derSignature = signer.sign();

            assertTrue("ECDSA signature should be a bounded DER sequence",
                    derSignature.length >= 8 && derSignature.length <= 72);
            assertEquals("DER signatures begin with SEQUENCE tag 0x30",
                    0x30, derSignature[0] & 0xff);

            java.security.PublicKey exportedPublicKey = KeyFactory.getInstance("EC")
                    .generatePublic(new X509EncodedKeySpec(pair.getPublic().getEncoded()));
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(exportedPublicKey);
            verifier.update(message);
            assertTrue("Exported P-256 public key must verify the Keystore signature",
                    verifier.verify(derSignature));

            byte[] sec1PublicKey = sec1Uncompressed((ECPublicKey) pair.getPublic());
            assertEquals("OpenMLS P-256 key must use SEC1 uncompressed encoding",
                    65, sec1PublicKey.length);
            assertEquals(0x04, sec1PublicKey[0] & 0xff);
            assertEquals("Pinned OpenMLS RustCrypto must accept the real Keystore signature",
                    1, LuoMailNativeProbe.nativeVerifyKeystoreSignature(
                            message, derSignature, sec1PublicKey));

            byte[] tampered = derSignature.clone();
            tampered[tampered.length - 1] ^= 0x01;
            assertFalse("Pinned OpenMLS RustCrypto must reject a modified signature",
                    LuoMailNativeProbe.nativeVerifyKeystoreSignature(
                            message, tampered, sec1PublicKey) == 1);
            byte[] wrongMessage = message.clone();
            wrongMessage[0] ^= 0x01;
            assertFalse("Pinned OpenMLS RustCrypto must reject a different message",
                    LuoMailNativeProbe.nativeVerifyKeystoreSignature(
                            wrongMessage, derSignature, sec1PublicKey) == 1);

            KeyStore.PrivateKeyEntry storedEntry =
                    (KeyStore.PrivateKeyEntry) keyStore.getEntry(alias, null);
            assertTrue("Generated private key must remain in Android Keystore",
                    storedEntry != null && storedEntry.getPrivateKey().getEncoded() == null);

            KeyInfo keyInfo = KeyFactory.getInstance("EC", "AndroidKeyStore")
                    .getKeySpec(pair.getPrivate(), KeyInfo.class);
            assertEquals("Keystore must report the requested key size", 256, keyInfo.getKeySize());
            assertEquals("Key must be generated inside Android Keystore",
                    KeyProperties.ORIGIN_GENERATED, keyInfo.getOrigin());
            assertEquals("Key must only allow signing and verification",
                    KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY,
                    keyInfo.getPurposes());
            // The native OpenMLS KeyPackage builder must call back into this
            // object to sign its real MLS transcript with the same Keystore key.
            LuoMailKeystoreSigner mlsSigner = new LuoMailKeystoreSigner(alias);
            assertEquals("OpenMLS must build a KeyPackage with the Keystore signer",
                    1, LuoMailNativeProbe.nativeBuildKeystoreBackedKeyPackage(
                            mlsSigner, sec1PublicKey));
            assertTrue("OpenMLS Signer adapter must invoke the Java Keystore callback",
                    mlsSigner.getInvocationCount() > 0);
            byte[] mlsPayload = mlsSigner.getLastPayload();
            byte[] mlsSignature = mlsSigner.getLastSignature();
            assertTrue("The MLS signer callback must capture its transcript", mlsPayload != null);
            assertTrue("The MLS signer callback must capture its signature", mlsSignature != null);
            Signature mlsVerifier = Signature.getInstance("SHA256withECDSA");
            mlsVerifier.initVerify(exportedPublicKey);
            mlsVerifier.update(mlsPayload);
            assertTrue("The MLS KeyPackage signature must match the Keystore public key",
                    mlsVerifier.verify(mlsSignature));

            KeyPairGenerator wrongKeyGenerator = KeyPairGenerator.getInstance("EC");
            wrongKeyGenerator.initialize(new ECGenParameterSpec("secp256r1"));
            ECPublicKey wrongCredentialPublicKey =
                    (ECPublicKey) wrongKeyGenerator.generateKeyPair().getPublic();
            assertEquals("Signer must reject a callback key that differs from credential key",
                    0, LuoMailNativeProbe.nativeBuildKeystoreBackedKeyPackage(
                            mlsSigner, sec1Uncompressed(wrongCredentialPublicKey)));

            LuoMailKeystoreSigner missingAliasSigner =
                    new LuoMailKeystoreSigner("missing-" + UUID.randomUUID());
            assertEquals("Missing Keystore aliases must fail closed without a fallback key",
                    0, LuoMailNativeProbe.nativeBuildKeystoreBackedKeyPackage(
                            missingAliasSigner, sec1PublicKey));

            Log.i("LuoMailNativeProbe",
                    "OpenMLS KeyPackage signed by Android Keystore; insideSecureHardware="
                            + keyInfo.isInsideSecureHardware());
        } finally {
            keyStore.load(null);
            keyStore.deleteEntry(alias);
        }
    }
}
