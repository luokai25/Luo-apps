package com.luo.apps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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

    @Test
    fun acceptsFreshChallengeWithinLifetime() {
        assertTrue(LuoDeviceChallenge.isValidChallenge(sample(), 30_000L))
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
