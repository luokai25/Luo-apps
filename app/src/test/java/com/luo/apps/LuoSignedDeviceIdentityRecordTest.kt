package com.luo.apps

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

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

    @Test
    fun encodedFieldsAreBoundedBeforeDecoding() {
        assertTrue(LuoSignedDeviceIdentityRecord.hasBoundedEncodedFields("A".repeat(2048), "B".repeat(512)))
        assertFalse(LuoSignedDeviceIdentityRecord.hasBoundedEncodedFields("A".repeat(2049), "B"))
        assertFalse(LuoSignedDeviceIdentityRecord.hasBoundedEncodedFields("A", "B".repeat(513)))
        assertFalse(LuoSignedDeviceIdentityRecord.hasBoundedEncodedFields("", "B"))
    }

    @Test
    fun timeValidationAcceptsCurrentAndSmallClockSkew() {
        assertTrue(LuoSignedDeviceIdentityRecord.isTimeValid(1_000L, 2_000L, 1_500L))
        assertTrue(LuoSignedDeviceIdentityRecord.isTimeValid(1_300L, 2_000L, 1_000L))
    }

    @Test
    fun timeValidationRejectsExpiredOverlongAndExcessivelyFutureRecords() {
        assertFalse(LuoSignedDeviceIdentityRecord.isTimeValid(1_000L, 2_000L, 2_000L))
        assertFalse(LuoSignedDeviceIdentityRecord.isTimeValid(1_000L, 700_000_000L, 1_500L))
        assertFalse(LuoSignedDeviceIdentityRecord.isTimeValid(1_400_000L, 1_500_000L, 1_000L))
    }

    @Test
    fun timeValidationDoesNotOverflowNearMaximumClockValue() {
        assertFalse(LuoSignedDeviceIdentityRecord.isTimeValid(1L, Long.MAX_VALUE, Long.MAX_VALUE - 1L))
    }

    @Test(expected = IllegalArgumentException::class)
    fun canonicalEncodingRejectsOversizedIdentity() {
        LuoSignedDeviceIdentityRecord.canonicalBytes(sample().copy(identityId = "x".repeat(129)))
    }
}
