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
import java.security.spec.X509EncodedKeySpec;
import java.util.UUID;

@RunWith(AndroidJUnit4.class)
public final class LuoMailNativeProbeTest {
    @Test
    public void loadsNativeLibraryAndCreatesMlsGroup() {
        assertEquals(1, LuoMailNativeProbe.nativeProbe());
    }

    @Test
    public void androidKeystoreP256SigningProducesVerifiableDerSignature() throws Exception {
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

            byte[] tampered = derSignature.clone();
            tampered[tampered.length - 1] ^= 0x01;
            verifier.initVerify(exportedPublicKey);
            verifier.update(message);
            assertFalse("Modified ECDSA signature must be rejected", verifier.verify(tampered));

            KeyInfo keyInfo = KeyFactory.getInstance("EC", "AndroidKeyStore")
                    .getKeySpec(pair.getPrivate(), KeyInfo.class);
            Log.i("LuoMailNativeProbe",
                    "P-256 Keystore signature verified; insideSecureHardware="
                            + keyInfo.isInsideSecureHardware());
        } finally {
            keyStore.load(null);
            keyStore.deleteEntry(alias);
        }
    }
}
