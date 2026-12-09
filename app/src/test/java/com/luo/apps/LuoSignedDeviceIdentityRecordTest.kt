package com.luo.apps

import org.junit.Assert.assertArrayEquals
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

    private fun signedRecord(
        issuedAt: Long = 1_000L,
        expiresAt: Long = 2_000L,
        curveName: String = "secp256r1"
    ): LuoSignedDeviceIdentityRecord.Record {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec(curveName))
        val pair = generator.generateKeyPair()
        val publicBytes = pair.public.encoded
        val identityId = "luo1:" + MessageDigest.getInstance("SHA-256")
            .digest(publicBytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val unsigned = LuoSignedDeviceIdentityRecord.Record(
            version = 1,
            identityId = identityId,
            publicKeyBase64 = Base64.getEncoder().encodeToString(publicBytes),
            issuedAtEpochMs = issuedAt,
            expiresAtEpochMs = expiresAt,
            signatureBase64 = ""
        )
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private)
            update(LuoSignedDeviceIdentityRecord.canonicalBytes(unsigned))
            sign()
        }
        return unsigned.copy(signatureBase64 = Base64.getEncoder().encodeToString(signature))
    }

    @Test
    fun verifiesValidSelfSignedRecordButDoesNotImplyExternalTrust() {
        val record = signedRecord()
        assertTrue(LuoSignedDeviceIdentityRecord.verify(record, 1_500L))
        assertFalse(LuoSignedDeviceIdentityRecord.verify(record, 2_000L))
    }

    @Test
    fun rejectsValidlySignedRecordsUsingAnUnapprovedEcCurve() {
        val nonP256Record = signedRecord(curveName = "secp384r1")
        assertFalse(LuoSignedDeviceIdentityRecord.verify(nonP256Record, 1_500L))
    }

    @Test
    fun rejectsTamperedSignedFieldsAndSignature() {
        val record = signedRecord()
        assertFalse(LuoSignedDeviceIdentityRecord.verify(record.copy(expiresAtEpochMs = 1_999L), 1_500L))
        assertFalse(LuoSignedDeviceIdentityRecord.verify(
            record.copy(identityId = "luo1:" + "0".repeat(64)), 1_500L
        ))
        val alteredSignature = record.signatureBase64.dropLast(2) + "AA"
        assertFalse(LuoSignedDeviceIdentityRecord.verify(record.copy(signatureBase64 = alteredSignature), 1_500L))
    }

    @Test
    fun rejectsCanonicalBase64ContainingMalformedSpki() {
        val record = signedRecord()
        val malformedSpki = Base64.getEncoder().encodeToString(byteArrayOf(0x30, 0x01, 0x00))
        assertFalse(
            LuoSignedDeviceIdentityRecord.verify(
                record.copy(publicKeyBase64 = malformedSpki),
                1_500L
            )
        )
    }

    @Test
    fun rejectsNonCanonicalAndMalformedBase64() {
        val record = signedRecord()
        assertFalse(LuoSignedDeviceIdentityRecord.verify(
            record.copy(publicKeyBase64 = record.publicKeyBase64 + "="), 1_500L
        ))
        assertFalse(LuoSignedDeviceIdentityRecord.verify(
            record.copy(signatureBase64 = "!".repeat(16)), 1_500L
        ))
    }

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
