package com.luo.apps;

public final class LuoMailNativeProbe {
    static {
        System.loadLibrary("luo_mail_mls_android_probe");
    }

    private LuoMailNativeProbe() {}

    public static native int nativeProbe();
}
