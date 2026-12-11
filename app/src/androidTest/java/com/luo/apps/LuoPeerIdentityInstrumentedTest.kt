package com.luo.apps

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LuoPeerIdentityInstrumentedTest {
    @Test
    fun shareProofUsesTheExistingMailDeviceIdentity() {
        val identity = LuoPeerIdentity.loadOrCreate()
        assertTrue(identity.deviceId.startsWith("luo1:"))
        assertTrue(identity.fingerprintHex.matches(Regex("^[0-9a-f]{64}$")))
        assertNotNull(identity.publicKeySpkiBase64)

        val transcript = "session|sender|receiver|ephemeral-keys|nonce".toByteArray()
        val signature = LuoPeerIdentity.signShareSessionTranscript(transcript)

        assertTrue(
            LuoPeerIdentity.verifyShareSessionTranscript(
                identity.deviceId,
                identity.publicKeySpkiBase64,
                transcript,
                signature
            )
        )
        assertFalse(
            LuoPeerIdentity.verifyShareSessionTranscript(
                identity.deviceId,
                identity.publicKeySpkiBase64,
                "changed-session".toByteArray(),
                signature
            )
        )
        assertFalse(
            LuoPeerIdentity.verifyShareSessionTranscript(
                "luo1:" + "0".repeat(64),
                identity.publicKeySpkiBase64,
                transcript,
                signature
            )
        )
        val alteredSignature = signature.clone().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        assertFalse(
            LuoPeerIdentity.verifyShareSessionTranscript(
                identity.deviceId,
                identity.publicKeySpkiBase64,
                transcript,
                alteredSignature
            )
        )
    }

    @Test
    fun shareProofRejectsOutOfBoundsTranscript() {
        val oversized = ByteArray(4097)
        val error = runCatching { LuoPeerIdentity.signShareSessionTranscript(oversized) }.exceptionOrNull()
        assertNotNull(error)
        assertNotEquals(null, error?.message)
    }
}
