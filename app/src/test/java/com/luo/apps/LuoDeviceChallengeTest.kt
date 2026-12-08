package com.luo.apps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class LuoDeviceChallengeTest {
    private fun sample(
        issuedAt: Long = 1_000L,
        expiresAt: Long = 61_000L
    ) = LuoDeviceChallenge.Challenge(
        challengeId = "A".repeat(22),
        nonceBase64 = "A".repeat(43),
        requesterIdentityId = "luo1:" + "a".repeat(64),
        expectedResponderIdentityId = "luo1:" + "b".repeat(64),
        issuedAtEpochMs = issuedAt,
        expiresAtEpochMs = expiresAt
    )


    private fun signedIdentityAndResponse(
        challenge: LuoDeviceChallenge.Challenge
    ): Triple<LuoDeviceChallenge.Challenge, LuoSignedDeviceIdentityRecord.Record, LuoDeviceChallenge.Response> {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val pair = generator.generateKeyPair()
        val publicBytes = pair.public.encoded
        val identityId = "luo1:" + MessageDigest.getInstance("SHA-256")
            .digest(publicBytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        // The responder ID in the challenge must identify the key that will sign it.
        val boundChallenge = challenge.copy(expectedResponderIdentityId = identityId)
        val unsignedRecord = LuoSignedDeviceIdentityRecord.Record(
            version = 1,
            identityId = identityId,
            publicKeyBase64 = Base64.getEncoder().encodeToString(publicBytes),
            issuedAtEpochMs = 1_000L,
            expiresAtEpochMs = 100_000L,
            signatureBase64 = ""
        )
        val recordSignature = Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private)
            update(LuoSignedDeviceIdentityRecord.canonicalBytes(unsignedRecord))
            sign()
        }
        val record = unsignedRecord.copy(
            signatureBase64 = Base64.getEncoder().encodeToString(recordSignature)
        )
        val responseSignature = Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private)
            update(LuoDeviceChallenge.canonicalBytes(boundChallenge))
            sign()
        }
        val response = LuoDeviceChallenge.Response(
            challengeId = boundChallenge.challengeId,
            responderIdentityId = identityId,
            signatureBase64 = Base64.getEncoder().encodeToString(responseSignature)
        )
        return Triple(boundChallenge, record, response)
    }

    @Test
    fun acceptsFreshChallengeWithinLifetime() {
        assertTrue(LuoDeviceChallenge.isValidChallenge(sample(), 30_000L))
    }


    @Test
    fun verifiesSignedChallengeResponseAgainstMatchingDeviceRecord() {
        val (challenge, record, response) = signedIdentityAndResponse(sample())
        assertTrue(LuoDeviceChallenge.verify(challenge, response, record, 30_000L))
    }

    @Test
    fun rejectsResponseWhenChallengeOrDeviceIdentityWasChanged() {
        val (challenge, record, response) = signedIdentityAndResponse(sample())
        assertFalse(LuoDeviceChallenge.verify(
            challenge.copy(nonceBase64 = "Q".repeat(43)), response, record, 30_000L
        ))
        assertFalse(LuoDeviceChallenge.verify(
            challenge, response.copy(responderIdentityId = "luo1:" + "c".repeat(64)), record, 30_000L
        ))
        assertFalse(LuoDeviceChallenge.verify(
            challenge, response.copy(signatureBase64 = response.signatureBase64.dropLast(2) + "AA"), record, 30_000L
        ))
        val alternatePadding = if (response.signatureBase64.endsWith("=")) {
            response.signatureBase64.dropLast(1)
        } else {
            response.signatureBase64 + "="
        }
        assertFalse(LuoDeviceChallenge.verify(
            challenge, response.copy(signatureBase64 = alternatePadding), record, 30_000L
        ))
    }

    @Test
    fun rejectsExpiredChallenge() {
        assertFalse(LuoDeviceChallenge.isValidChallenge(sample(), 61_000L))
    }

    @Test
    fun rejectsChallengeWithExcessiveLifetime() {
        assertFalse(LuoDeviceChallenge.isValidChallenge(sample(expiresAt = 200_000L), 30_000L))
    }

    @Test
    fun rejectsExcessiveFutureClockSkew() {
        assertFalse(LuoDeviceChallenge.isValidChallenge(sample(issuedAt = 40_000L, expiresAt = 90_000L), 1_000L))
    }

    @Test
    fun rejectsMalformedIdentityAndNonce() {
        assertFalse(LuoDeviceChallenge.isValidChallenge(
            sample().copy(expectedResponderIdentityId = "not-a-luo-id"), 30_000L
        ))
        assertFalse(LuoDeviceChallenge.isValidChallenge(
            sample().copy(nonceBase64 = "short"), 30_000L
        ))
        assertFalse(LuoDeviceChallenge.isValidChallenge(
            sample().copy(nonceBase64 = "!".repeat(43)), 30_000L
        ))
    }

    @Test
    fun rejectsMalformedChallengeIdentifierEncoding() {
        assertFalse(LuoDeviceChallenge.isValidChallenge(
            sample().copy(challengeId = "!".repeat(22)), 30_000L
        ))
        assertFalse(LuoDeviceChallenge.isValidChallenge(
            sample().copy(challengeId = "A".repeat(21)), 30_000L
        ))
    }

    @Test
    fun rejectsNonCanonicalPaddedBase64Encodings() {
        assertFalse(LuoDeviceChallenge.isValidChallenge(
            sample().copy(challengeId = "A".repeat(22) + "=="), 30_000L
        ))
        assertFalse(LuoDeviceChallenge.isValidChallenge(
            sample().copy(nonceBase64 = "A".repeat(43) + "="), 30_000L
        ))
    }

    @Test
    fun rejectsInvalidTimeOrderingAndNonPositiveClock() {
        assertFalse(LuoDeviceChallenge.isValidChallenge(sample(issuedAt = 5_000L, expiresAt = 4_000L), 5_500L))
        assertFalse(LuoDeviceChallenge.isValidChallenge(sample(), 0L))
    }

    @Test
    fun canonicalBytesBindEveryChallengeField() {
        val original = sample()
        val canonical = LuoDeviceChallenge.canonicalBytes(original)
        assertFalse(canonical.contentEquals(
            LuoDeviceChallenge.canonicalBytes(original.copy(requesterIdentityId = "luo1:" + "c".repeat(64)))
        ))
        assertFalse(canonical.contentEquals(
            LuoDeviceChallenge.canonicalBytes(original.copy(expectedResponderIdentityId = "luo1:" + "c".repeat(64)))
        ))
        assertFalse(canonical.contentEquals(
            LuoDeviceChallenge.canonicalBytes(original.copy(expiresAtEpochMs = 60_999L))
        ))
        assertFalse(canonical.contentEquals(
            LuoDeviceChallenge.canonicalBytes(original.copy(issuedAtEpochMs = 999L))
        ))
        assertFalse(canonical.contentEquals(
            LuoDeviceChallenge.canonicalBytes(original.copy(challengeId = "Q".repeat(22)))
        ))
        assertFalse(canonical.contentEquals(
            LuoDeviceChallenge.canonicalBytes(original.copy(nonceBase64 = "Q".repeat(43)))
        ))
    }
}
