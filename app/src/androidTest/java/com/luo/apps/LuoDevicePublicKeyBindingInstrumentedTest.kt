package com.luo.apps

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.spec.ECGenParameterSpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LuoDevicePublicKeyBindingInstrumentedTest {
    @Test
    fun validatesRealAndroidKeystoreDeviceIdentityCertificate() {
        val identity = LuoDeviceIdentityStore.getOrCreate()
        val spki = Base64.decode(identity.publicKeyBase64, Base64.DEFAULT)
        val expectedDeviceId = identity.identityId.removePrefix("luo1:")
            .chunked(2)
            .map { it.toInt(16).toByte() }
            .toByteArray()

        val validated = LuoDevicePublicKeyBinding.validateDeviceId(expectedDeviceId, spki)

        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(spki), validated.spkiSha256)
        assertEquals("EC", validated.publicKey.algorithm)

        val challenge = "luo-mail-android-keystore-signature-probe".toByteArray()
        val signature = LuoDeviceIdentityStore.signChallenge(challenge)
        assertTrue(LuoDeviceIdentityStore.verifyChallenge(challenge, signature, validated.publicKey))
        assertFalse(
            LuoDeviceIdentityStore.verifyChallenge(
                challenge + byteArrayOf(0x01),
                signature,
                validated.publicKey
            )
        )
    }

    @Test
    fun rejectsOffCurveP256PointOnAndroidProvider() {
        val pair = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        val malformedSpki = pair.public.encoded.copyOf()
        for (index in malformedSpki.size - 64 until malformedSpki.size) {
            malformedSpki[index] = 0
        }

        assertThrows(IllegalArgumentException::class.java) {
            LuoDevicePublicKeyBinding.parseP256Spki(malformedSpki)
        }
    }

    @Test
    fun rejectsAndroidProviderP384PublicKey() {
        val pair = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp384r1"))
        }.generateKeyPair()

        assertThrows(IllegalArgumentException::class.java) {
            LuoDevicePublicKeyBinding.parseP256Spki(pair.public.encoded)
        }
    }
}
