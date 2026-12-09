package com.luo.apps;

public final class LuoMailNativeProbe {
    static {
        System.loadLibrary("luo_mail_mls_android_probe");
    }

    private LuoMailNativeProbe() {}

    public static native int nativeProbe();

    public static native int nativeVerifyKeystoreSignature(
            byte[] message, byte[] derSignature, byte[] sec1PublicKey);

    /** Returns Rust-verified snapshot generation, or -1 when verification fails. */
    public static native long nativeVerifyTrustSnapshot(
            byte[] exactSnapshot,
            byte[] signatureDer,
            byte[] signerSpkiDer,
            byte[] expectedSignerFingerprint,
            byte[] expectedAccountId,
            long minimumGeneration);

    /** Verifies both device storage integrity and active account-root authorization. */
    public static native long nativeVerifyRootAuthorizedTrustSnapshot(
            byte[] exactSnapshot,
            byte[] deviceSignatureDer,
            byte[] accountRootSignatureDer,
            byte[] deviceSignerSpkiDer,
            byte[] activeAccountRootSpkiDer,
            byte[] expectedDeviceFingerprint,
            byte[] expectedAccountId,
            long minimumGeneration);

    /** Returns the verified generation, or -1 if any trust binding fails. */
    public static native long nativeVerifyTrustSnapshotWithWitnesses(
            byte[] exactSnapshot, byte[] deviceSignatureDer, byte[] accountRootSignatureDer,
            byte[] deviceSignerSpkiDer, byte[] expectedDeviceFingerprint, byte[] expectedAccountId, long minimumGeneration,
            byte[] challengeNonce, long trustedNowUnixSeconds, byte[] genesisRootSpkiDer,
            byte[] activeRootSpkiDer, long trustedPreviousPolicyEpoch,
            long minimumEffectiveCheckpointSequence, byte[] exactWitnessPolicyPayload,
            byte[] policySignatureDer, byte[] exactWitnessBundle);

    public static native int nativeBuildKeystoreBackedKeyPackage(
            LuoMailKeystoreSigner signer, byte[] sec1PublicKey);
}
