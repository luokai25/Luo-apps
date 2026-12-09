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
}
