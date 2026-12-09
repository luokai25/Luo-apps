package com.luo.apps;

/** Native bridge to the standalone Luo Mail account-trust verifier. */
public final class LuoMailTrustNative {
    static {
        System.loadLibrary("luo_mail_account_trust_android");
    }

    private LuoMailTrustNative() {}

    /** Returns the generation authenticated by both keys, or -1 on any failure. */
    public static native long nativeVerifyRootAuthorizedTrustSnapshot(
            byte[] exactSnapshot,
            byte[] deviceSignatureDer,
            byte[] accountRootSignatureDer,
            byte[] deviceSignerSpkiDer,
            byte[] activeAccountRootSpkiDer,
            byte[] expectedDeviceFingerprint,
            byte[] expectedAccountId,
            long minimumGeneration);

    /**
     * Verifies one old-root-authorized and new-root-proofed transition.
     * Trust inputs must come from authenticated history, not an untrusted
     * local snapshot. Returns the verified issue timestamp or -1 on failure.
     */
    public static native long nativeVerifyRootRotation(
            byte[] genesisRootSpkiDer,
            byte[] activeRootSpkiDer,
            byte[] newRootSpkiDer,
            byte[] exactDeterministicCborPayload,
            byte[] oldRootSignatureDer,
            byte[] newRootSignatureDer,
            long trustedRotationSequence,
            long trustedNowUnixSeconds,
            long previousIssuedAtUnixSeconds);
}
