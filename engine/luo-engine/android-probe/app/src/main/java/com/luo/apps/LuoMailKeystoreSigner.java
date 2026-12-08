package com.luo.apps;

import android.security.keystore.KeyProperties;

import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;

/**
 * Test-only signer callback used by the isolated OpenMLS Android probe.
 * The alias is retained only in Java; private key bytes are never exported.
 */
public final class LuoMailKeystoreSigner {
    private final String alias;
    private byte[] lastPayload;
    private byte[] lastSignature;
    private int invocationCount;

    public LuoMailKeystoreSigner(String alias) {
        if (alias == null || alias.isEmpty()) {
            throw new IllegalArgumentException("A registered Keystore alias is required");
        }
        this.alias = alias;
    }

    /** Fixed SHA256withECDSA profile; Rust cannot choose an algorithm or alias. */
    public synchronized byte[] signForMls(byte[] payload) {
        if (payload == null || payload.length == 0 || payload.length > 64 * 1024) {
            throw new IllegalArgumentException("Signing payload is outside the allowed bounds");
        }
        try {
            KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
            keyStore.load(null);
            KeyStore.Entry entry = keyStore.getEntry(alias, null);
            if (!(entry instanceof KeyStore.PrivateKeyEntry)) {
                throw new IllegalStateException("Registered Keystore signing key is unavailable");
            }
            PrivateKey privateKey = ((KeyStore.PrivateKeyEntry) entry).getPrivateKey();
            if (!KeyProperties.KEY_ALGORITHM_EC.equals(privateKey.getAlgorithm())
                    || privateKey.getEncoded() != null) {
                throw new IllegalStateException("Keystore key profile or exportability check failed");
            }
            Signature signer = Signature.getInstance("SHA256withECDSA");
            signer.initSign(privateKey);
            signer.update(payload);
            byte[] signature = signer.sign();
            if (signature.length < 8 || signature.length > 72 || signature[0] != 0x30) {
                throw new IllegalStateException("Keystore returned an invalid DER signature");
            }
            lastPayload = payload.clone();
            lastSignature = signature.clone();
            invocationCount++;
            return signature;
        } catch (Exception exception) {
            throw new IllegalStateException("Android Keystore signing failed closed", exception);
        }
    }

    public synchronized byte[] getLastPayload() {
        return lastPayload == null ? null : lastPayload.clone();
    }

    public synchronized byte[] getLastSignature() {
        return lastSignature == null ? null : lastSignature.clone();
    }

    public synchronized int getInvocationCount() {
        return invocationCount;
    }
}
