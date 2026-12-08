package com.luo.apps

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoSignedDeviceIdentityRecordTest {
    private fun sample() = LuoSignedDeviceIdentityRecord.Record(
        version = 1,
        identityId = "luo1:" + "a".repeat(64),
        publicKeyBase64 = "AQID",
        issuedAtEpochMs = 1_000L,
        expiresAtEpochMs = 2_000L,
        signatureBase64 = ""
    )

    @Test
    fun canonicalEncodingIsDeterministic() {
        val record = sample()
        assertArrayEquals(
            LuoSignedDeviceIdentityRecord.canonicalBytes(record),
            LuoSignedDeviceIdentityRecord.canonicalBytes(record.copy(signatureBase64 = "ignored"))
        )
    }

    @Test
    fun canonicalEncodingBindsEverySignedField() {
        val record = sample()
        val original = LuoSignedDeviceIdentityRecord.canonicalBytes(record)
        assertFalse(original.contentEquals(LuoSignedDeviceIdentityRecord.canonicalBytes(record.copy(version = 2))))
        assertFalse(original.contentEquals(LuoSignedDeviceIdentityRecord.canonicalBytes(record.copy(identityId = "luo1:" + "b".repeat(64)))))
        assertFalse(original.contentEquals(LuoSignedDeviceIdentityRecord.canonicalBytes(record.copy(issuedAtEpochMs = 1_001L))))
        assertFalse(original.contentEquals(LuoSignedDeviceIdentityRecord.canonicalBytes(record.copy(expiresAtEpochMs = 2_001L))))
    }

    @Test(expected = IllegalArgumentException::class)
    fun canonicalEncodingRejectsOversizedIdentity() {
        LuoSignedDeviceIdentityRecord.canonicalBytes(sample().copy(identityId = "x".repeat(129)))
    }
}
