package com.luo.apps

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the production JNI symbol and its fail-closed malformed-input path. */
@RunWith(AndroidJUnit4::class)
class LuoMailRootRotationNativeInstrumentedTest {
    @Test
    fun malformedRotationInputsAreRejectedByNativeVerifier() {
        val result = LuoMailTrustNative.nativeVerifyRootRotation(
            ByteArray(0),
            ByteArray(0),
            ByteArray(0),
            ByteArray(0),
            ByteArray(0),
            ByteArray(0),
            0L,
            1_800_000_000L,
            0L
        )
        assertEquals(-1L, result)
    }

    @Test
    fun negativeTrustedSequenceIsRejectedBeforeParsing() {
        val result = LuoMailTrustNative.nativeVerifyRootRotation(
            ByteArray(0),
            ByteArray(0),
            ByteArray(0),
            ByteArray(0),
            ByteArray(0),
            ByteArray(0),
            -1L,
            1_800_000_000L,
            0L
        )
        assertEquals(-1L, result)
    }
}
