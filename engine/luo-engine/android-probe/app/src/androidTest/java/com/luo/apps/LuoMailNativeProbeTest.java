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
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.security.MessageDigest;

@RunWith(AndroidJUnit4.class)
public final class LuoMailNativeProbeTest {
    private static byte[] trustSnapshot(byte[] accountId, byte[] activeRootFingerprint)
            throws Exception {
        if (accountId.length != 32 || activeRootFingerprint.length != 32) {
            throw new IllegalArgumentException("Snapshot identifiers must be 32 bytes");
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeByte(0xa9); // map(9), keys are deterministic ascending integers
        out.writeByte(0x01); out.writeByte(0x01); // version = 1
        out.writeByte(0x02); out.writeByte(0x58); out.writeByte(0x20); out.write(accountId);
        out.writeByte(0x03); out.writeByte(0x58); out.writeByte(0x20); out.write(activeRootFingerprint);
        out.writeByte(0x04); out.writeByte(0x00); // rotation sequence
        out.writeByte(0x05); out.writeByte(0x00); // revocation sequence
        out.writeByte(0x06); out.writeByte(0x00); // generation
        out.writeByte(0x07); out.writeByte(0x00); // checkpoint sequence
        out.writeByte(0x08); out.writeByte(0x58); out.writeByte(0x20); out.write(new byte[32]);
        out.writeByte(0x09); out.writeByte(0x80); // empty revoked-device array
        out.flush();
        return bytes.toByteArray();
    }

    private static byte[] trustSnapshotV2(byte[] accountId, byte[] activeRootFingerprint)
            throws Exception {
        if (accountId.length != 32 || activeRootFingerprint.length != 32) {
            throw new IllegalArgumentException("Snapshot identifiers must be 32 bytes");
        }
        byte[] policyHash = new byte[32];
        java.util.Arrays.fill(policyHash, (byte) 0x55);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeByte(0xac); // map(12), deterministic ascending integer keys
        out.writeByte(0x01); out.writeByte(0x02); // version = 2
        out.writeByte(0x02); out.writeByte(0x58); out.writeByte(0x20); out.write(accountId);
        out.writeByte(0x03); out.writeByte(0x58); out.writeByte(0x20); out.write(activeRootFingerprint);
        out.writeByte(0x04); out.writeByte(0x00); // rotation sequence
        out.writeByte(0x05); out.writeByte(0x00); // revocation sequence
        out.writeByte(0x06); out.writeByte(0x01); // generation includes policy epoch
        out.writeByte(0x07); out.writeByte(0x00); // checkpoint sequence
        out.writeByte(0x08); out.writeByte(0x58); out.writeByte(0x20); out.write(new byte[32]);
        out.writeByte(0x09); out.writeByte(0x01); // witness policy epoch
        out.writeByte(0x0a); out.writeByte(0x01); // effective checkpoint sequence
        out.writeByte(0x0b); out.writeByte(0x58); out.writeByte(0x20); out.write(policyHash);
        out.writeByte(0x0c); out.writeByte(0x80); // empty revoked-device array
        out.flush();
        return bytes.toByteArray();
    }

    private static byte[] canonicalTrustSnapshotMessage(byte[] accountId, byte[] snapshot)
            throws Exception {
        StringBuilder hex = new StringBuilder(accountId.length * 2);
        for (byte value : accountId) {
            hex.append(String.format(java.util.Locale.ROOT, "%02x", value & 0xff));
        }
        byte[] domain = "LUO-TRUST-SNAPSHOT-v1".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] account = ("luo-account:v1:" + hex)
                .getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.write(domain);
        out.writeByte(0);
        out.writeInt(account.length);
        out.write(account);
        out.writeInt(snapshot.length);
        out.write(snapshot);
        out.flush();
        return bytes.toByteArray();
    }

    private static byte[] encodeDerInteger(BigInteger value) {
        byte[] encoded = value.toByteArray();
        byte[] result = new byte[2 + encoded.length];
        result[0] = 0x02;
        result[1] = (byte) encoded.length;
        System.arraycopy(encoded, 0, result, 2, encoded.length);
        return result;
    }

    private static byte[] normalizeLowSDer(byte[] der) {
        if (der.length < 8 || der.length > 72 || der[0] != 0x30) {
            throw new IllegalArgumentException("Invalid ECDSA DER sequence");
        }
        int offset = 2;
        if ((der[1] & 0xff) != der.length - 2 || der[offset++] != 0x02) {
            throw new IllegalArgumentException("Invalid ECDSA DER sequence or missing r integer");
        }
        int rLength = der[offset++] & 0xff;
        if (rLength == 0 || offset + rLength + 2 > der.length) {
            throw new IllegalArgumentException("Invalid r integer length");
        }
        BigInteger r = new BigInteger(1, java.util.Arrays.copyOfRange(der, offset, offset + rLength));
        offset += rLength;
        if (der[offset++] != 0x02) throw new IllegalArgumentException("Missing s integer");
        int sLength = der[offset++] & 0xff;
        if (sLength == 0 || offset + sLength != der.length) {
            throw new IllegalArgumentException("Invalid s length");
        }
        BigInteger s = new BigInteger(1, java.util.Arrays.copyOfRange(der, offset, offset + sLength));
        BigInteger order = new BigInteger(
                "FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551", 16);
        if (r.signum() <= 0 || r.compareTo(order) >= 0 || s.signum() <= 0 || s.compareTo(order) >= 0) {
            throw new IllegalArgumentException("ECDSA scalar is outside P-256 order");
        }
        if (s.compareTo(order.shiftRight(1)) > 0) s = order.subtract(s);
        byte[] encodedR = encodeDerInteger(r);
        byte[] encodedS = encodeDerInteger(s);
        int contentLength = encodedR.length + encodedS.length;
        byte[] canonical = new byte[2 + contentLength];
        canonical[0] = 0x30;
        canonical[1] = (byte) contentLength;
        System.arraycopy(encodedR, 0, canonical, 2, encodedR.length);
        System.arraycopy(encodedS, 0, canonical, 2 + encodedR.length, encodedS.length);
        return canonical;
    }

    private static byte[] signTrustSnapshot(java.security.PrivateKey privateKey,
            byte[] accountId, byte[] snapshot) throws Exception {
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(privateKey);
        signer.update(canonicalTrustSnapshotMessage(accountId, snapshot));
        return normalizeLowSDer(signer.sign());
    }


    private static byte[] sha256(byte[] value) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(value);
    }

    private static byte[] accountDigest(byte[] genesisRootSpki) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update("LUO-ACCOUNT-ROOT-v1".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        return digest.digest(genesisRootSpki);
    }

    private static void cborHead(DataOutputStream out, int major, long value) throws Exception {
        if (value < 0) throw new IllegalArgumentException("negative CBOR unsigned value");
        int prefix = major << 5;
        if (value < 24) out.writeByte(prefix | (int) value);
        else if (value <= 0xffL) { out.writeByte(prefix | 24); out.writeByte((int) value); }
        else if (value <= 0xffffL) { out.writeByte(prefix | 25); out.writeShort((int) value); }
        else if (value <= 0xffffffffL) { out.writeByte(prefix | 26); out.writeInt((int) value); }
        else { out.writeByte(prefix | 27); out.writeLong(value); }
    }

    private static void cborUInt(DataOutputStream out, long value) throws Exception {
        cborHead(out, 0, value);
    }

    private static void cborBytes(DataOutputStream out, byte[] value) throws Exception {
        cborHead(out, 2, value.length); out.write(value);
    }

    private static void cborArray(DataOutputStream out, int count) throws Exception {
        cborHead(out, 4, count);
    }

    private static void cborMap(DataOutputStream out, int count) throws Exception {
        cborHead(out, 5, count);
    }

    private static byte[] profileMessage(String domain, byte[] accountId, byte[] payload)
            throws Exception {
        StringBuilder hex = new StringBuilder(accountId.length * 2);
        for (byte value : accountId) hex.append(String.format(java.util.Locale.ROOT, "%02x", value & 0xff));
        byte[] account = ("luo-account:v1:" + hex).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.write(domain.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        out.writeByte(0); out.writeInt(account.length); out.write(account);
        out.writeInt(payload.length); out.write(payload); out.flush();
        return bytes.toByteArray();
    }

    private static byte[] signProfile(java.security.PrivateKey key, String domain,
            byte[] accountId, byte[] payload) throws Exception {
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(key); signer.update(profileMessage(domain, accountId, payload));
        return normalizeLowSDer(signer.sign());
    }

    private static KeyPair softwareP256() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    private static int compareUnsignedBytes(byte[] a, byte[] b) {
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            int left = a[i] & 0xff, right = b[i] & 0xff;
            if (left != right) return Integer.compare(left, right);
        }
        return Integer.compare(a.length, b.length);
    }

    private static byte[] encodeWitnessPolicy(byte[] accountId, byte[] rootFingerprint,
            java.util.List<KeyPair> witnesses, long issuedAt) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        cborMap(out, 8);
        cborUInt(out, 1); cborUInt(out, 1);
        cborUInt(out, 2); cborBytes(out, accountId);
        cborUInt(out, 3); cborUInt(out, 1);
        cborUInt(out, 4); cborUInt(out, 1);
        cborUInt(out, 5); cborUInt(out, issuedAt);
        cborUInt(out, 6); cborUInt(out, 2);
        cborUInt(out, 7); cborArray(out, witnesses.size());
        for (KeyPair witness : witnesses) cborBytes(out, witness.getPublic().getEncoded());
        cborUInt(out, 8); cborBytes(out, rootFingerprint);
        out.flush(); return bytes.toByteArray();
    }

    private static byte[] encodeSnapshotWithWitnessPolicy(byte[] accountId,
            byte[] rootFingerprint, byte[] policyHash) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        cborMap(out, 12);
        cborUInt(out, 1); cborUInt(out, 2);
        cborUInt(out, 2); cborBytes(out, accountId);
        cborUInt(out, 3); cborBytes(out, rootFingerprint);
        cborUInt(out, 4); cborUInt(out, 0);
        cborUInt(out, 5); cborUInt(out, 0);
        cborUInt(out, 6); cborUInt(out, 2);
        cborUInt(out, 7); cborUInt(out, 0);
        cborUInt(out, 8); cborBytes(out, new byte[32]);
        cborUInt(out, 9); cborUInt(out, 1);
        cborUInt(out, 10); cborUInt(out, 1);
        cborUInt(out, 11); cborBytes(out, policyHash);
        cborUInt(out, 12); cborArray(out, 0);
        out.flush(); return bytes.toByteArray();
    }

    private static byte[] encodeSnapshotWitnessReceipt(byte[] accountId, byte[] challenge,
            byte[] snapshotHash, byte[] policyHash, byte[] witnessFingerprint,
            long issuedAt) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        cborMap(out, 12);
        cborUInt(out, 1); cborUInt(out, 1);
        cborUInt(out, 2); cborBytes(out, accountId);
        cborUInt(out, 3); cborBytes(out, challenge);
        cborUInt(out, 4); cborBytes(out, snapshotHash);
        cborUInt(out, 5); cborUInt(out, 2);
        cborUInt(out, 6); cborUInt(out, 0);
        cborUInt(out, 7); cborBytes(out, new byte[32]);
        cborUInt(out, 8); cborUInt(out, 1);
        cborUInt(out, 9); cborBytes(out, policyHash);
        cborUInt(out, 10); cborBytes(out, witnessFingerprint);
        cborUInt(out, 11); cborUInt(out, issuedAt);
        cborUInt(out, 12); cborUInt(out, issuedAt + 300);
        out.flush(); return bytes.toByteArray();
    }

    private static byte[] encodeWitnessBundle(java.util.List<byte[][]> receipts) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        cborArray(out, receipts.size());
        for (byte[][] receipt : receipts) {
            cborArray(out, 3);
            cborBytes(out, receipt[0]); cborBytes(out, receipt[1]); cborBytes(out, receipt[2]);
        }
        out.flush(); return bytes.toByteArray();
    }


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

    private static String genesisAccountId(byte[] canonicalRootSpki) throws Exception {
        byte[] domain = "LUO-ACCOUNT-ROOT-v1".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
        digest.update(domain);
        byte[] hash = digest.digest(canonicalRootSpki);
        StringBuilder hex = new StringBuilder(hash.length * 2);
        for (byte value : hash) {
            hex.append(String.format(java.util.Locale.ROOT, "%02x", value & 0xff));
        }
        return "luo-account:v1:" + hex;
    }

    private static byte[] canonicalAccountRootMessage(String accountId, byte[] statement)
            throws Exception {
        byte[] domain = "LUO-ACCOUNT-ROOT-SIGNATURE-v1"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] account = accountId.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream output = new java.io.DataOutputStream(bytes);
        output.write(domain);
        output.writeByte(0);
        output.writeInt(account.length);
        output.write(account);
        output.writeInt(statement.length);
        output.write(statement);
        output.flush();
        return bytes.toByteArray();
    }

    @Test
    public void rustVerifierAuthenticatesKeystoreSignedSnapshotAndRejectsRollbackAndSubstitution()
            throws Exception {
        String alias = "luo-trust-snapshot-probe-" + UUID.randomUUID();
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(
                    alias, KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setKeySize(256)
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setUserAuthenticationRequired(false)
                    .build());
            KeyPair pair = generator.generateKeyPair();
            byte[] signerSpki = pair.getPublic().getEncoded();
            byte[] accountId = new byte[32];
            byte[] activeRootFingerprint = new byte[32];
            for (int i = 0; i < 32; i++) {
                accountId[i] = (byte) (i + 1);
                activeRootFingerprint[i] = (byte) (0xa0 + i);
            }
            byte[] snapshot = trustSnapshot(accountId, activeRootFingerprint);
            byte[] signerFingerprint = MessageDigest.getInstance("SHA-256").digest(signerSpki);
            byte[] signature = signTrustSnapshot(pair.getPrivate(), accountId, snapshot);

            assertEquals("Rust must return the decoded generation for a valid signed snapshot",
                    0L, LuoMailNativeProbe.nativeVerifyTrustSnapshot(
                            snapshot, signature, signerSpki, signerFingerprint, accountId, 0L));

            byte[] snapshotV2 = trustSnapshotV2(accountId, activeRootFingerprint);
            byte[] signatureV2 = signTrustSnapshot(pair.getPrivate(), accountId, snapshotV2);
            assertEquals("Rust must accept v2 snapshots with a persisted witness-policy floor",
                    1L, LuoMailNativeProbe.nativeVerifyTrustSnapshot(
                            snapshotV2, signatureV2, signerSpki, signerFingerprint, accountId, 1L));
            assertEquals("v2 snapshot generation must still obey the external rollback floor",
                    -1L, LuoMailNativeProbe.nativeVerifyTrustSnapshot(
                            snapshotV2, signatureV2, signerSpki, signerFingerprint, accountId, 2L));

            byte[] tamperedSnapshot = snapshot.clone();
            tamperedSnapshot[tamperedSnapshot.length - 1] ^= 0x01;
            assertEquals("Modified snapshot bytes must fail closed", -1L,
                    LuoMailNativeProbe.nativeVerifyTrustSnapshot(
                            tamperedSnapshot, signature, signerSpki,
                            signerFingerprint, accountId, 0L));

            byte[] wrongFingerprint = signerFingerprint.clone();
            wrongFingerprint[0] ^= 0x01;
            assertEquals("A different pinned signer fingerprint must be rejected", -1L,
                    LuoMailNativeProbe.nativeVerifyTrustSnapshot(
                            snapshot, signature, signerSpki, wrongFingerprint, accountId, 0L));

            byte[] wrongAccount = accountId.clone();
            wrongAccount[0] ^= 0x01;
            assertEquals("A snapshot bound to another account must be rejected", -1L,
                    LuoMailNativeProbe.nativeVerifyTrustSnapshot(
                            snapshot, signature, signerSpki, signerFingerprint, wrongAccount, 0L));

            assertEquals("A valid old snapshot must be rejected below an external generation floor",
                    -1L, LuoMailNativeProbe.nativeVerifyTrustSnapshot(
                            snapshot, signature, signerSpki, signerFingerprint, accountId, 1L));
            assertEquals("Negative generation floors must be rejected", -1L,
                    LuoMailNativeProbe.nativeVerifyTrustSnapshot(
                            snapshot, signature, signerSpki, signerFingerprint, accountId, -1L));
            assertEquals("Truncated signature must fail closed", -1L,
                    LuoMailNativeProbe.nativeVerifyTrustSnapshot(
                            snapshot, new byte[] {0x30, 0x00}, signerSpki,
                            signerFingerprint, accountId, 0L));
        } finally {
            keyStore.load(null);
            keyStore.deleteEntry(alias);
        }
    }


    @Test
    public void standaloneTrustCrateRequiresDeviceAndActiveRootAuthorization() throws Exception {
        String alias = "luo-standalone-trust-" + UUID.randomUUID();
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(
                    alias, KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setKeySize(256)
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setUserAuthenticationRequired(false)
                    .build());
            KeyPair device = generator.generateKeyPair();
            byte[] deviceSpki = device.getPublic().getEncoded();
            byte[] deviceFingerprint = sha256(deviceSpki);

            KeyPair accountRoot = softwareP256();
            byte[] accountRootSpki = accountRoot.getPublic().getEncoded();
            byte[] accountId = accountDigest(accountRootSpki);
            byte[] rootFingerprint = sha256(accountRootSpki);
            byte[] snapshot = trustSnapshotV2(accountId, rootFingerprint);
            byte[] deviceSignature = signTrustSnapshot(device.getPrivate(), accountId, snapshot);
            byte[] rootSignature = signProfile(accountRoot.getPrivate(),
                    "LUO-TRUST-SNAPSHOT-ROOT-AUTH-v1", accountId, snapshot);

            assertEquals("Standalone crate must verify both authorized signatures",
                    1L, LuoMailNativeProbe.nativeVerifyRootAuthorizedTrustSnapshot(
                            snapshot, deviceSignature, rootSignature, deviceSpki,
                            accountRootSpki, deviceFingerprint, accountId, 1L));

            byte[] deviceKeyAsRootSignature = signProfile(device.getPrivate(),
                    "LUO-TRUST-SNAPSHOT-ROOT-AUTH-v1", accountId, snapshot);
            assertEquals("A device key cannot impersonate the account root",
                    -1L, LuoMailNativeProbe.nativeVerifyRootAuthorizedTrustSnapshot(
                            snapshot, deviceSignature, deviceKeyAsRootSignature, deviceSpki,
                            accountRootSpki, deviceFingerprint, accountId, 1L));

            KeyPair differentRoot = softwareP256();
            assertEquals("The snapshot active-root fingerprint must match authenticated root",
                    -1L, LuoMailNativeProbe.nativeVerifyRootAuthorizedTrustSnapshot(
                            snapshot, deviceSignature, rootSignature, deviceSpki,
                            differentRoot.getPublic().getEncoded(), deviceFingerprint, accountId, 1L));

            byte[] changedSnapshot = snapshot.clone();
            changedSnapshot[changedSnapshot.length - 1] ^= 1;
            assertEquals("Changing exact snapshot bytes invalidates both signatures",
                    -1L, LuoMailNativeProbe.nativeVerifyRootAuthorizedTrustSnapshot(
                            changedSnapshot, deviceSignature, rootSignature, deviceSpki,
                            accountRootSpki, deviceFingerprint, accountId, 1L));
        } finally {
            keyStore.load(null);
            keyStore.deleteEntry(alias);
        }
    }

    @Test
    public void rustJniVerifiesRootPolicyAndFreshTwoOfThreeSnapshotWitnesses() throws Exception {
        String alias = "luo-witness-snapshot-probe-" + UUID.randomUUID();
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        try {
            KeyPairGenerator androidGenerator = KeyPairGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            androidGenerator.initialize(new KeyGenParameterSpec.Builder(
                    alias, KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setKeySize(256).setDigests(KeyProperties.DIGEST_SHA256)
                    .setUserAuthenticationRequired(false).build());
            KeyPair device = androidGenerator.generateKeyPair();
            byte[] deviceSpki = device.getPublic().getEncoded();
            byte[] deviceFingerprint = sha256(deviceSpki);

            KeyPair root = softwareP256();
            byte[] rootSpki = root.getPublic().getEncoded();
            byte[] accountId = accountDigest(rootSpki);
            byte[] rootFingerprint = sha256(rootSpki);

            java.util.List<java.util.AbstractMap.SimpleEntry<byte[], KeyPair>> sorted =
                    new java.util.ArrayList<>();
            for (int i = 0; i < 3; i++) {
                KeyPair witness = softwareP256();
                sorted.add(new java.util.AbstractMap.SimpleEntry<>(
                        sha256(witness.getPublic().getEncoded()), witness));
            }
            sorted.sort((a, b) -> compareUnsignedBytes(a.getKey(), b.getKey()));
            java.util.List<KeyPair> witnesses = new java.util.ArrayList<>();
            for (java.util.AbstractMap.SimpleEntry<byte[], KeyPair> item : sorted) {
                witnesses.add(item.getValue());
            }

            long issuedAt = 1_800_000_100L;
            long trustedNow = 1_800_000_150L;
            byte[] policyPayload = encodeWitnessPolicy(accountId, rootFingerprint, witnesses, issuedAt);
            byte[] policySignature = signProfile(root.getPrivate(),
                    "LUO-ACCOUNT-STATE-WITNESS-POLICY-v1", accountId, policyPayload);
            byte[] policyHash = sha256(policyPayload);
            byte[] snapshot = encodeSnapshotWithWitnessPolicy(accountId, rootFingerprint, policyHash);
            byte[] deviceSignature = signTrustSnapshot(device.getPrivate(), accountId, snapshot);
            byte[] accountRootSignature = signProfile(root.getPrivate(),
                    "LUO-TRUST-SNAPSHOT-ROOT-AUTH-v1", accountId, snapshot);
            byte[] challenge = new byte[32];
            new java.security.SecureRandom().nextBytes(challenge);
            byte[] snapshotHash = sha256(snapshot);

            java.util.List<byte[][]> receipts = new java.util.ArrayList<>();
            for (int i = 0; i < 2; i++) {
                KeyPair witness = witnesses.get(i);
                byte[] witnessSpki = witness.getPublic().getEncoded();
                byte[] witnessFingerprint = sha256(witnessSpki);
                byte[] receiptPayload = encodeSnapshotWitnessReceipt(
                        accountId, challenge, snapshotHash, policyHash, witnessFingerprint, issuedAt);
                byte[] receiptSignature = signProfile(witness.getPrivate(),
                        "LUO-TRUST-SNAPSHOT-WITNESS-v1", accountId, receiptPayload);
                receipts.add(new byte[][] {receiptPayload, receiptSignature, witnessSpki});
            }
            byte[] bundle = encodeWitnessBundle(receipts);

            assertEquals("Rust JNI verifies root policy, device snapshot and independent quorum",
                    2L, LuoMailNativeProbe.nativeVerifyTrustSnapshotWithWitnesses(
                            snapshot, deviceSignature, accountRootSignature, deviceSpki,
                            deviceFingerprint, accountId,
                            2L, challenge, trustedNow, rootSpki, rootSpki, 0L, 1L,
                            policyPayload, policySignature, bundle));

            byte[] wrongChallenge = challenge.clone();
            wrongChallenge[0] ^= 1;
            assertEquals("Witness receipts cannot be replayed for a different challenge", -1L,
                    LuoMailNativeProbe.nativeVerifyTrustSnapshotWithWitnesses(
                            snapshot, deviceSignature, accountRootSignature, deviceSpki,
                            deviceFingerprint, accountId,
                            2L, wrongChallenge, trustedNow, rootSpki, rootSpki, 0L, 1L,
                            policyPayload, policySignature, bundle));

            byte[] tamperedPolicy = policyPayload.clone();
            tamperedPolicy[tamperedPolicy.length - 1] ^= 1;
            assertEquals("A modified root-authorized witness policy must fail closed", -1L,
                    LuoMailNativeProbe.nativeVerifyTrustSnapshotWithWitnesses(
                            snapshot, deviceSignature, accountRootSignature, deviceSpki,
                            deviceFingerprint, accountId,
                            2L, challenge, trustedNow, rootSpki, rootSpki, 0L, 1L,
                            tamperedPolicy, policySignature, bundle));
        } finally {
            keyStore.load(null);
            if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias);
        }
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

            // Verify the exact domain-separated and length-delimited message
            // format implemented by LuoAccountRootKeyStore, not just a generic
            // message, using the same Keystore signer and OpenMLS verifier.
            String accountId = genesisAccountId(pair.getPublic().getEncoded());
            byte[] rootStatement = "Luo Mail enrollment certificate v1 test statement"
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] canonicalRootMessage = canonicalAccountRootMessage(accountId, rootStatement);
            Signature rootSigner = Signature.getInstance("SHA256withECDSA");
            rootSigner.initSign(pair.getPrivate());
            rootSigner.update(canonicalRootMessage);
            byte[] rootSignature = rootSigner.sign();
            assertEquals("OpenMLS must verify the exact Account Root signed transcript",
                    1, LuoMailNativeProbe.nativeVerifyKeystoreSignature(
                            canonicalRootMessage, rootSignature, sec1PublicKey));

            String wrongAccountId = accountId.substring(0, accountId.length() - 1)
                    + (accountId.endsWith("0") ? "1" : "0");
            byte[] wrongAccountMessage = canonicalAccountRootMessage(wrongAccountId, rootStatement);
            assertFalse("OpenMLS must reject an Account Root signature under another account ID",
                    LuoMailNativeProbe.nativeVerifyKeystoreSignature(
                            wrongAccountMessage, rootSignature, sec1PublicKey) == 1);
            byte[] changedRootStatement = rootStatement.clone();
            changedRootStatement[0] ^= 0x01;
            byte[] changedRootMessage = canonicalAccountRootMessage(accountId, changedRootStatement);
            assertFalse("OpenMLS must reject a modified Account Root statement",
                    LuoMailNativeProbe.nativeVerifyKeystoreSignature(
                            changedRootMessage, rootSignature, sec1PublicKey) == 1);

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
