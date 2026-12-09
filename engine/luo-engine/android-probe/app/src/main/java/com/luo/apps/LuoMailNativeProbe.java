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

    public static native int nativeBuildKeystoreBackedKeyPackage(
            LuoMailKeystoreSigner signer, byte[] sec1PublicKey);
}
